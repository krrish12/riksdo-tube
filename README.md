# RIKSDO TUBE

**Create. Imagine. Animate.**

RIKSDO TUBE is an Android-first video creation app with a Kotlin/Jetpack Compose client and a Spring Boot backend. The repository is being extended into the RIKSDO AI platform: a modular, self-hosted AI stack built on open-weight foundations.

> The product name is provisional pending trademark, company-name, and domain checks.

## Current implementation status

- Android app submits text video jobs to the backend and reads job status.
- Backend persists jobs in PostgreSQL and tracks `QUEUED`, `PROCESSING`, `COMPLETED`, and `FAILED` states.
- The local renderer uses FFmpeg to create a 15-second, 640x360 H.264 MP4 from animated storyboard cards and adds offline eSpeak NG narration.
- A separate ComfyUI agent integration exists for users who have a compatible GPU computer.
- **RIKSDO AI foundation (this branch):** separate Python/FastAPI model-serving service for local Qwen3-0.6B chat inference, OpenAI-compatible API, health/model/capability endpoints, tests, and an optional Spring Boot gateway.
- The Qwen weights are not committed; they are downloaded from the upstream model repository at runtime and cached locally.

**Important:** The existing FFmpeg renderer creates deterministic storyboard compositions, not original generative-AI footage. The Android app labels this as a basic storyboard mode. A separate real text-to-video path now calls Lightricks LTX-2.3 Distilled on Hugging Face ZeroGPU; it generates short diffusion-model footage, not storyboard cards. This is a shared public demo with a very small free quota, possible queue/sleep failures, temporary output hosting, and no production SLA. Prompts are sent to Hugging Face. Vision, speech recognition and natural speech generation remain unavailable. The capability API reports their status separately.

## Architecture

- `android-app/` — Android application (Kotlin, Jetpack Compose)
- `backend/` — Spring Boot API, PostgreSQL persistence, Flyway migrations, FFmpeg renderer, optional AI gateway
- `ai-platform/` — FastAPI model gateway, real LTX-2.3 ZeroGPU adapter, API tests, full GPU image and lightweight CPU proxy image
- `local-renderer/` — optional external ComfyUI agent for a separately hosted GPU computer
- `.github/workflows/` — Android, backend and AI platform CI workflows

## RIKSDO AI foundation

The first chat model is `Qwen/Qwen3-0.6B`, listed under Apache 2.0. The service exposes:

- `GET /health`
- `GET /v1/models`
- `GET /capabilities`
- `POST /v1/chat/completions` (OpenAI-compatible, non-streaming)

Read [the AI platform guide](ai-platform/README.md) for local tests, model caching, GPU Docker instructions, limits and the roadmap.

The Render Blueprint now defines a lightweight CPU-only FastAPI gateway named `riksdo-ai-platform` and connects the Spring Boot backend to its HTTPS URL with bearer-token authentication. Render Free web services cannot receive private-network traffic, so this free-tier connection uses the public TLS endpoint. The gateway does not load a local diffusion model: it submits real video prompts to the hosted LTX-2.3 ZeroGPU Space. Its chat endpoint is intentionally disabled in this small proxy deployment; the existing Qwen chat server remains a separate GPU-oriented deployment. Render generates the private service-to-service key and shares it with the backend; it is never placed in Android or source control.

After pushing changes to `main`, sync the Blueprint in the Render Dashboard to create/update the AI gateway and wire the backend environment. Then verify `GET /api/v1/ai/capabilities` while signed in; text-to-video should report the LTX-2.3 provider and a live health result. Use `POST /api/v1/ai/media/text_to_video` to submit a prompt and poll the returned job ID. The public Hugging Face Space may queue, sleep, hit its free quota, or fail a generation; this is a trial integration, not a guaranteed production service.

## Default zero-cost CPU video mode

Set the backend environment variable:

```text
RIKSDO_RENDERER_MODE=local
```

The backend's local worker starts rendering text jobs after the job database transaction commits. The backend container installs FFmpeg and DejaVu fonts. See [backend setup and API details](backend/README.md).

## Optional ComfyUI mode

Only use this when a compatible GPU computer is available:

```text
RIKSDO_RENDERER_MODE=external
RIKSDO_RENDERER_TOKEN=<long-random-secret>
```

Configure the same secret in the local agent's private `local-renderer/.env` file. Follow [the ComfyUI agent setup guide](local-renderer/README.md). Never commit real secrets or expose the ComfyUI API directly to the internet.

## Existing video API

- `GET /actuator/health` — backend health check
- `POST /api/v1/video-jobs` — create a video job (HTTP 202)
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

- PostgreSQL schema changes are managed by Flyway; Hibernate is configured with `ddl-auto: validate`. This AI foundation adds no database migration and does not alter existing video-job records.
- Back up the database before deploying any future migrations.
- Render free web services have ephemeral local filesystems and may sleep or restart. Videos saved to the local output directory can be lost after a restart or redeploy.
- LTX-2.3 inference runs on Hugging Face ZeroGPU, not on the Android phone or the CPU-only Render gateway. Hugging Face documents a very limited free allowance for public ZeroGPU calls; availability and queue time are not guaranteed.
- The AI gateway stores active job state in process memory. A restart can lose job status, and the public Space's generated file is temporary. Download important outputs promptly; durable media storage is future work.
- Model weights, compute, electricity, bandwidth and storage still have costs even when no paid API is used. Do not describe free GitHub Actions or CPU hosting as free GPU inference capacity.
- Persistent object storage, authenticated per-user video access, image uploads, public AI authentication and quotas remain future work.

## Build and test

Backend:

```bash
cd backend
mvn test
```

AI API tests (no model weights or GPU download):

```bash
cd ai-platform
python -m pip install -r requirements.txt
pytest -q
```

The FFmpeg renderer test requires FFmpeg on the test machine's PATH.


## RIKSDO account authentication

The backend provides self-hosted email/password accounts:

- `POST /api/v1/auth/register` and `POST /api/v1/auth/login` accept `{"email":"you@example.com","password":"at-least-10-characters"}`.
- Successful responses return a random bearer session token that expires after 30 days.
- `POST /api/v1/auth/logout` revokes the bearer token supplied in the Authorization header.
- Passwords are stored as BCrypt hashes. Session tokens are stored as SHA-256 hashes; raw tokens are returned only at sign-in/registration.
- Send `Authorization: Bearer <token>` with every `/api/v1/ai/**` request. AI conversation reads, retries, and deletes are scoped to the authenticated account.
- Flyway migration V4 creates `app_users` and `auth_sessions`, and adds nullable `owner_id` to existing AI conversations. Existing conversations without an owner are intentionally inaccessible to newly registered accounts rather than being assigned to an arbitrary user.

This is a first-party account/session implementation and does not require a paid identity provider. Email ownership verification, password reset, abuse protection/rate limits, account deletion, and a published privacy/retention policy still need to be implemented before opening registration broadly. The Render Blueprint enables the video gateway when synced. The lightweight gateway disables local chat inference; do not assume Qwen chat is available from it. Keep the private service-to-service key server-side and never place it in the Android app. Use HTTPS for public traffic.


### Login abuse protection

The account login endpoint applies a PostgreSQL-backed throttle shared across backend instances. Failed attempts are tracked using a SHA-256 hash of the normalized email address, not the raw email in the throttle table. Ten failed attempts within a 15-minute window temporarily block further sign-in attempts for 15 minutes; a successful sign-in clears that email's counter. Stale throttle rows older than one day are pruned during login requests. This is an email-keyed safeguard, not a complete IP/device abuse system, and can be abused to temporarily lock a target email; add edge-level/IP controls and monitoring before broad public launch.
