# RIKSDO TUBE backend

Spring Boot REST API scaffold for asynchronous video-generation jobs.

## Local run
Requires Java 17+ and PostgreSQL. Create a database named `riksdo`, then run:

```bash
cd backend
mvn spring-boot:run
```

Set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD` for your database. Never commit provider API keys or database credentials.

## Endpoints
- `GET /actuator/health` — health check
- `POST /api/v1/video-jobs` — creates a persisted QUEUED job (HTTP 202)
- `GET /api/v1/video-jobs/{jobId}` — reads job status

Example request:

```json
{"prompt":"A sunrise over a quiet lake","language":"English","sourceType":"TEXT","imageUrl":null}
```

For image jobs use `"sourceType":"IMAGE"` and provide an image URL. This scaffold stores requests only; no external AI provider is called and no video is generated yet. Add authentication, upload handling, rate limits, and provider workers before public production use.
