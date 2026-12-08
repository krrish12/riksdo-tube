# RIKSDO TUBE backend

Spring Boot REST API with an asynchronous CPU-only FFmpeg storyboard renderer.

## Local run
Requires Java 17+, PostgreSQL, FFmpeg and DejaVu fonts. Configure the existing DB environment variables, then run:

```bash
cd backend
mvn spring-boot:run
```

The Docker image installs FFmpeg and DejaVu fonts automatically.

## Endpoints
- `GET /actuator/health` — health check
- `POST /api/v1/video-jobs` — creates a persisted job (HTTP 202)
- `GET /api/v1/video-jobs/{jobId}` — reads job status and video URL
- `GET /api/v1/video-jobs/{jobId}/video` — streams the completed MP4

Renderer endpoints require `Authorization: Bearer <RIKSDO_RENDERER_TOKEN>`. Configure the same long random secret in Render and the local agent. They return 503 until configured and 401 for invalid credentials. See [local-renderer setup](../local-renderer/README.md).

```json
{"prompt":"A sunrise over a quiet lake","language":"English","sourceType":"TEXT","imageUrl":null}
```

Text jobs render a 15-second, 640x360 H.264 MP4 from three animated storyboard cards and add locally synthesized spoken narration with eSpeak NG. No cloud AI, stock-footage provider, subscription, or API key is required. Scene planning and visual composition are deterministic; this is AI-assisted local video composition, **not original generative-AI footage**. eSpeak NG may fall back to English when a requested language voice is unavailable. Image jobs are not rendered yet; a secure upload/storage path is required first.

## Configuration
- `FFMPEG_PATH` — executable (default `ffmpeg`)
- `VIDEO_OUTPUT_DIR` — output directory (default `/tmp/riksdo-generated`)
- `RIKSDO_RENDERER_TTS_PATH` — eSpeak NG executable (default `espeak-ng`; offline, no API key)

Flyway owns schema changes. Hibernate uses `ddl-auto: validate`; the initial migration creates the job table and adds the two renderer columns without dropping existing job rows. Back up the database before deployment.

Render free services use ephemeral local storage and may sleep or restart. Generated MP4s can disappear on restart. The free CPU instance is not a durable production render queue; add persistent object storage and a dedicated worker before public launch. Never commit credentials or provider keys.
