# RIKSDO TUBE — Multi-provider text-to-video roadmap

## Goal

Add real text-to-video generation to the existing Android app without replacing the current storyboard renderer, account system, job history, or backend. Keep every provider credential on the Spring Boot server.

## Current baseline

- Android client: Kotlin + Jetpack Compose.
- Backend: Spring Boot 3.5 / Java 17 and PostgreSQL.
- Existing video jobs: database-backed QUEUED / PROCESSING / COMPLETED / FAILED lifecycle.
- Existing local FFmpeg renderer: deterministic storyboard video, not generative AI footage.
- Existing API: POST /api/v1/video-jobs and GET /api/v1/video-jobs/{jobId}.
- Existing authentication and account-scoped AI endpoints are present; confirm video-job ownership is enforced before enabling public generation.

## Provider strategy

Use a provider-neutral backend contract. The Android app sends a provider identifier and generation settings to RIKSDO; it never calls a provider directly.

Initial provider order:
1. Runway Dev API — first real integration, because its API supports text-to-video and its model catalogue includes Runway and third-party model families. Select the model on the server using an allowlist.
2. Alternative provider adapter — add a direct external provider only after verifying its official API, India availability, pricing, terms, and current access requirements. Keep it independently configurable.
3. Local storyboard mode — remain available as the zero-provider-cost preview/demo mode. Label it clearly; do not describe FFmpeg storyboard rendering as generative AI video.

A single Runway Dev integration can expose multiple model families, including Runway, Kling, Wan, Seedance and Gemini video models where available to the connected project. This gives the product model choice without embedding multiple vendor credentials in Android. A second direct provider can be added behind the same interface later.

## Milestones

### M1 — Provider foundation and secure configuration
- Define provider-neutral request/result/status types.
- Add provider selection and model allowlists on the backend.
- Add server-only configuration for provider API keys.
- Keep mock/local mode as the default; never trigger paid generation in development by accident.
- Add cost estimation and a user confirmation boundary before submitting billable work.
- Add tests for provider routing, validation, secret redaction, and unsupported models.

Acceptance: Android contains no provider key; a mock job can complete; unknown provider/model is rejected safely.

### M2 — Runway Dev text-to-video
- Implement authenticated POST /v1/text_to_video with the required API version header.
- Store provider task IDs, poll task status asynchronously, and persist terminal outcomes.
- Map provider failures into safe user-facing job errors without leaking raw credentials or internal request headers.
- Support prompt, duration, aspect ratio, and model settings only when allowed by the chosen model.
- Make the estimated credit cost visible before submission.

Acceptance: one real test generation succeeds using a key supplied privately through the deployment environment; task status survives backend restarts.

### M3 — Additional providers
- Add one direct alternative provider adapter after API and cost verification.
- Reuse the same normalized job lifecycle and output storage.
- Add provider health/capability metadata and a server-side model allowlist.
- Do not silently switch providers or models when the chosen provider is unavailable.

Acceptance: the user can select a supported provider/model; routing and failures are tested independently.

### M4 — Android UX and media delivery
- Add provider/model selection, prompt settings, aspect ratio, duration, cost estimate, and explicit submit confirmation.
- Add progress, retry, history, preview, and download states.
- Keep API calls on the RIKSDO backend; persist the user's session token using Android secure storage.
- Move completed media to durable object storage before public release; avoid relying on Render's ephemeral filesystem.

Acceptance: Android can submit, track, preview, and retrieve a generated clip end-to-end.

### M5 — Usage controls and release hardening
- Add per-account quotas, idempotency, provider cost ledger, concurrency limits, and abuse protection.
- Add cancellation where the provider supports it.
- Add privacy/retention controls and delete workflows.
- Run Android and backend CI; produce a signed release build only after tests pass.

Acceptance: usage is attributable to an account, costs are bounded, and production secrets never enter the client or repository.

## Configuration (server only)

Expected environment variables are placeholders until the adapter is implemented:
- RUNWAY_API_KEY
- RIKSDO_VIDEO_PROVIDER=mock|runway|alternative
- RIKSDO_VIDEO_DEFAULT_MODEL
- RIKSDO_VIDEO_ALLOWED_MODELS
- RIKSDO_VIDEO_MAX_DURATION_SECONDS

Never commit real values. Configure them in Render's environment settings. Never expose provider keys in Android BuildConfig, remote config, logs, crash reports, API responses, or repository files.

## Cost and free-tier policy

- Mock/local storyboard mode is the development path for zero provider spend.
- Hosted generative video is not assumed to be free. Runway Dev is usage-priced; its API credit balance is separate from the Runway consumer app's free-plan credits.
- The UI must show a cost estimate when available and require confirmation before a billable generation.
- Do not advertise a recurring free generation allowance unless a provider's current written terms explicitly provide one.
- Keep provider selection disabled when the server lacks credentials or the model is not allowlisted.

## Security checklist

- HTTPS for all client/backend and backend/provider traffic.
- Authenticate every video-job request and enforce job ownership on read, download, retry, and cancel.
- Keep provider secrets in deployment environment variables or a managed secret store.
- Redact Authorization headers and provider response secrets from logs.
- Validate prompt length, duration, aspect ratio, model ID, and request size server-side.
- Use idempotency keys and provider request IDs to prevent duplicate charges.
- Do not return raw provider error bodies to the Android client.
