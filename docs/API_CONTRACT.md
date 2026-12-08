# RIKSDO video job API

## Create a job
`POST /api/v1/video-jobs`

```json
{"prompt":"A peaceful sunrise over a coastal village","language":"English","sourceType":"TEXT","imageUrl":null}
```

The response is HTTP 202 and includes `jobId`, `status`, prompt metadata, and nullable `outputUrl` and `errorMessage`.

## Read a job
`GET /api/v1/video-jobs/{jobId}`

Statuses: `QUEUED`, `PROCESSING`, `COMPLETED`, `FAILED`. A completed job includes `outputUrl`; a failed job may include `errorMessage`.

## Local renderer protocol

All renderer routes require `Authorization: Bearer <RIKSDO_RENDERER_TOKEN>`. Never send this token to Android.

- `GET /api/v1/renderer/jobs/next`: atomically claims the oldest queued TEXT job and changes it to PROCESSING; returns 204 if none exists.
- `PUT /api/v1/renderer/jobs/{jobId}/complete`: JSON body `{"outputUrl":"https://.../job.mp4"}`; HTTPS required.
- `PUT /api/v1/renderer/jobs/{jobId}/fail`: JSON body `{"message":"..."}`.

The local agent polls the backend outbound, invokes ComfyUI on localhost, and serves generated files through a separately configured HTTPS tunnel. Do not expose the ComfyUI port publicly. The initial agent supports TEXT jobs only.

## Security and operational limits

- Keep the renderer token in Render environment variables and local untracked `.env`; never commit it or put it in the Android app.
- The output URL is public to anyone who has the URL in this first version; private media authorization is not implemented.
- The local GPU computer and agent must remain online during rendering.
- A job claimed before an abrupt worker shutdown can remain PROCESSING; lease expiry/retry is a future hardening task.
- Image upload, user authentication, quotas, and provider-independent media storage remain future work.
