# RIKSDO TUBE backend

Spring Boot API for asynchronous video jobs and a separately hosted local GPU renderer.

## Local run
Requires Java 17+ and PostgreSQL. Configure `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, and `DB_PASSWORD`, then run:

```bash
cd backend
mvn spring-boot:run
```

Never commit database credentials or `RIKSDO_RENDERER_TOKEN`.

## Endpoints
- `GET /actuator/health` — health check
- `POST /api/v1/video-jobs` — creates a persisted QUEUED job (HTTP 202)
- `GET /api/v1/video-jobs/{jobId}` — reads job status and optional outputUrl/errorMessage
- `GET /api/v1/renderer/jobs/next` — authenticated local worker claim (204 when no TEXT job is waiting)
- `PUT /api/v1/renderer/jobs/{jobId}/complete` — authenticated HTTPS output URL callback
- `PUT /api/v1/renderer/jobs/{jobId}/fail` — authenticated failure callback

Renderer endpoints require `Authorization: Bearer <RIKSDO_RENDERER_TOKEN>`. Configure the same long random secret in Render and the local agent. They return 503 until configured and 401 for invalid credentials. See [local-renderer setup](../local-renderer/README.md).

The API stores requests and coordinates work; video rendering runs on a computer with a compatible GPU and local ComfyUI. If the local agent is offline, jobs remain QUEUED. The first runner supports TEXT jobs only. Image upload, per-user authorization, private media delivery, and recovery of jobs interrupted mid-render remain future work.
