# Initial Generation API Contract

This is a proposed contract for the Android/backend boundary. It is not yet connected to a live provider.

## Create a generation job

`POST /api/v1/video-jobs`

Example request:

```json
{
  "mode": "TEXT_TO_VIDEO",
  "prompt": "A peaceful sunrise over a coastal village",
  "language": "en",
  "aspectRatio": "9:16",
  "durationSeconds": 8
}
```

For `IMAGE_TO_VIDEO`, the request will include an uploaded asset reference rather than a provider credential or a public provider URL.

## Job response

```json
{
  "jobId": "job_example",
  "status": "QUEUED"
}
```

## Job status

`GET /api/v1/video-jobs/{jobId}`

Possible statuses:

- `QUEUED`
- `PROCESSING`
- `COMPLETED`
- `FAILED`

A completed response may include an app-accessible output URL. Provider request IDs and credentials must not be exposed to the client.

## Security requirements

- Authenticate users on the backend.
- Authorize every job lookup against the owning user.
- Validate uploaded media and enforce size limits.
- Keep provider API keys in backend environment variables or a secret manager.
- Apply rate limits, usage limits, and idempotency protection.
