# RIKSDO TUBE backend

Spring Boot REST API with an asynchronous CPU-only FFmpeg storyboard renderer and an optional private RIKSDO AI gateway.

## Local run

Requires Java 17+, PostgreSQL, FFmpeg and DejaVu fonts. Configure the existing DB environment variables, then run:

```bash
cd backend
mvn spring-boot:run
```

The Docker image installs FFmpeg and DejaVu fonts automatically. The Python model server is a separate service; it is not included in this backend image.

## Endpoints

- `GET /actuator/health` — health check
- `POST /api/v1/video-jobs` — creates a persisted job (HTTP 202)
- `GET /api/v1/video-jobs/{jobId}` — reads job status and video URL
- `GET /api/v1/video-jobs/{jobId}/video` — streams the completed MP4
- `POST /api/v1/ai/chat` — optional AI chat proxy (disabled by default)

Renderer endpoints require `Authorization: Bearer <RIKSDO_RENDERER_TOKEN>`. Configure the same long random secret in Render and the local agent. They return 503 until configured and 401 for invalid credentials. See [local-renderer setup](../local-renderer/README.md).

## Existing video job request

```json
{"prompt":"A sunrise over a quiet lake","language":"English","sourceType":"TEXT","imageUrl":null}
```

Text jobs render a 15-second, 640x360 H.264 MP4 from three animated storyboard cards and add locally synthesized spoken narration with eSpeak NG. No cloud AI, stock-footage provider, subscription, or API key is required. Scene planning and visual composition are deterministic; this is AI-assisted local video composition, **not original generative-AI footage**. eSpeak NG may fall back to English when a requested language voice is unavailable. Image jobs are not rendered yet; a secure upload/storage path is required first.

## Self-hosted text-to-video endpoint

When `RIKSDO_AI_ENABLED=true` and a healthy self-hosted video worker is configured on the AI platform, the signed-in Android app can submit a real generation job through Spring Boot:

```http
POST /api/v1/ai/media/text_to_video
Authorization: Bearer <RIKSDO account session>
Content-Type: application/json

{
  "prompt": "A cinematic tracking shot through a futuristic city at sunrise",
  "language": "English",
  "options": {
    "duration_seconds": 30,
    "sample_steps": 20
  }
}
```

Poll `GET /api/v1/ai/media/text_to_video/jobs/{jobId}` until `status` is `completed`, then download the `video_url` returned by the job. The low-memory Wan2.1 worker produces native 480p clips and upscales the final 30-second MP4 to 720p dimensions. The higher-memory Wan2.2 worker can generate native 720p clips. These routes require the normal signed-in RIKSDO account session; the AI platform and worker tokens remain server-side.

## Optional RIKSDO AI gateway

The Python AI gateway lives in `../ai-platform`. The Spring Boot proxy is disabled by default. To enable the authenticated Android AI routes, configure:

- `RIKSDO_AI_ENABLED=true`
- `RIKSDO_AI_BASE_URL=https://<your-private-ai-platform-host>`
- `RIKSDO_AI_API_KEY=<same-secret-as-RIKSDO_AI_API_KEY-on-the-AI-platform>`

For cloud video generation, also configure `AGNES_API_KEY` **only on the AI-platform host**. Never put the Agnes key in Android, this repository, or the Spring backend environment. The Spring backend sends its private `RIKSDO_AI_API_KEY` to the AI platform; the AI platform uses its server-side `AGNES_API_KEY` when calling Agnes.

Android submits to the authenticated Spring routes:

```http
POST /api/v1/ai/gpu/video/generate
Content-Type: application/json

{"prompt":"A cinematic aerial shot over a tropical island at sunrise","model":"agnes-video-2.5-flash","seconds":5,"aspect_ratio":"16:9"}
```

Poll the returned `job_id`:

```http
GET /api/v1/ai/gpu/video/jobs/{videoId}?model=agnes-video-2.5-flash
```

The completed response includes a provider-hosted `video_url`; RIKSDO proxies job submission and status but does not store the MP4. Agnes free access is a limited-time promotion/quota, not a permanent unlimited free GPU. The backend does not itself provide GPU hardware. Keep provider credentials server-side and apply account-level quotas/rate limits before opening generation to a large public audience.

## Configuration

- `FFMPEG_PATH` — executable (default `ffmpeg`)
- `VIDEO_OUTPUT_DIR` — output directory (default `/tmp/riksdo-generated`)
- `RIKSDO_RENDERER_TTS_PATH` — eSpeak NG executable (default `espeak-ng`; offline, no API key)
- `RIKSDO_AI_ENABLED` — optional AI gateway toggle (default `false`)
- `RIKSDO_AI_BASE_URL` — private AI service URL (default `http://localhost:8090`)
- `RIKSDO_AI_MODEL` — chat model ID (default `Qwen/Qwen3-0.6B`)
- `RIKSDO_AI_API_KEY` — private bearer secret shared only between Spring Boot and the AI platform

Flyway owns schema changes. Hibernate uses `ddl-auto: validate`; the AI gateway introduces no schema change. Back up the database before future migrations.

Render free services use ephemeral local storage and may sleep or restart. Generated MP4s can disappear on restart. The free CPU instance is not a durable production render queue and cannot host the video-generation model. Never commit credentials or provider keys.
