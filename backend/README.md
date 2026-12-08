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

## Optional RIKSDO AI gateway

The Python model service lives in `../ai-platform` and exposes an OpenAI-compatible chat endpoint. The Spring Boot proxy is disabled by default. Enable it only when the AI service is running on a private network:

- `RIKSDO_AI_ENABLED=true`
- `RIKSDO_AI_BASE_URL=http://<private-ai-host>:8090`
- `RIKSDO_AI_MODEL=Qwen/Qwen3-0.6B`

Then call:

```http
POST /api/v1/ai/chat
Content-Type: application/json

{"message":"Explain Spring Boot dependency injection."}
```

The gateway does not expose the model-server port or any model credentials to Android. The first version has no end-user authentication, rate limiting or quota enforcement. Keep it disabled on a public deployment until those controls are added.

## Configuration

- `FFMPEG_PATH` — executable (default `ffmpeg`)
- `VIDEO_OUTPUT_DIR` — output directory (default `/tmp/riksdo-generated`)
- `RIKSDO_RENDERER_TTS_PATH` — eSpeak NG executable (default `espeak-ng`; offline, no API key)
- `RIKSDO_AI_ENABLED` — optional AI gateway toggle (default `false`)
- `RIKSDO_AI_BASE_URL` — private AI service URL (default `http://localhost:8090`)
- `RIKSDO_AI_MODEL` — chat model ID (default `Qwen/Qwen3-0.6B`)

Flyway owns schema changes. Hibernate uses `ddl-auto: validate`; the AI gateway introduces no schema change. Back up the database before future migrations.

Render free services use ephemeral local storage and may sleep or restart. Generated MP4s can disappear on restart. The free CPU instance is not a durable production render queue and cannot host the video-generation model. Never commit credentials or provider keys.
