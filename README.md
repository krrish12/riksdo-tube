# RIKSDO TUBE

**Create. Imagine. Animate.**

RIKSDO TUBE is an Android-first video creation app with a Kotlin/Jetpack Compose client and a Spring Boot backend.

> The product name is provisional pending trademark, company-name, and domain checks.

## Current implementation status

- Android app submits text video jobs to the backend and reads job status.
- Backend persists jobs in PostgreSQL and tracks `QUEUED`, `PROCESSING`, `COMPLETED`, and `FAILED` states.
- The local renderer uses FFmpeg to create a 15-second, 1280x720 H.264 MP4 from three animated storyboard cards.
- Completed local-renderer videos can be streamed from the backend.
- A separate ComfyUI agent integration exists for users who have a compatible GPU computer, but it is not required for the default CPU renderer.

**Important:** FFmpeg mode creates a text-led storyboard video. It does not generate original AI images or AI video scenes. The first implementation supports TEXT jobs only. IMAGE jobs need a secure upload and storage workflow before they can be rendered.

## Architecture

- `android-app/` — Android application (Kotlin, Jetpack Compose)
- `backend/` — Spring Boot API, PostgreSQL persistence, Flyway migrations, FFmpeg renderer
- `local-renderer/` — optional external ComfyUI agent for a separately hosted GPU computer
- `.github/workflows/` — CI workflows

## Default zero-cost CPU mode

Set the backend environment variable:

```text
RIKSDO_RENDERER_MODE=local
```

Do not configure the external renderer token when you are not using the ComfyUI agent. The backend's local worker starts rendering text jobs after the job database transaction commits.

The backend container installs FFmpeg and DejaVu fonts. See [backend setup and API details](backend/README.md).

## Optional ComfyUI mode

Only use this when a compatible GPU computer is available:

```text
RIKSDO_RENDERER_MODE=external
RIKSDO_RENDERER_TOKEN=<long-random-secret>
```

Configure the same secret in the local agent's private `local-renderer/.env` file. Follow [the ComfyUI agent setup guide](local-renderer/README.md). Never commit real secrets or expose the ComfyUI API directly to the internet.

## API

- `GET /actuator/health` — health check
- `POST /api/v1/video-jobs` — create a job (HTTP 202)
- `GET /api/v1/video-jobs/{jobId}` — read job status
- `GET /api/v1/video-jobs/{jobId}/video` — stream a completed MP4

Example request:

```json
{
  "prompt": "A sunrise over a quiet lake",
  "language": "English",
  "sourceType": "TEXT",
  "imageUrl": null
}
```

## Deployment and data safety

- PostgreSQL schema changes are managed by Flyway; Hibernate is configured with `ddl-auto: validate`.
- Back up the database before deploying migrations, especially if the database already contains application data.
- Render free web services have ephemeral local filesystems and may sleep or restart. Videos saved to the local output directory can be lost after a restart or redeploy.
- Persistent object storage, authenticated per-user video access, image uploads, audio narration, music, subtitles, and automatic recovery of interrupted render jobs are not implemented yet. Do not treat the current free-tier setup as production-ready for public multi-user workloads.

## Build and test

Open `android-app/` in Android Studio to build the Android client.

Build the backend from the repository root:

```bash
cd backend
mvn test
```

The FFmpeg renderer test requires FFmpeg to be installed and available on the test machine's PATH.
