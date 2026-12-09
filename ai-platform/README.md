# RIKSDO AI Platform

RIKSDO AI is the model-orchestration layer for the RIKSDO product. Chat, vision, speech recognition, speech synthesis, text-to-video and image-to-video are separate capabilities with independently deployable model workers. The platform does not claim a capability is running unless its worker endpoint is configured.

## Current implementation

- Chat gateway: Qwen3-0.6B through Transformers at POST /v1/chat/completions. Model weights download at runtime; this repository does not contain a newly pretrained RIKSDO foundation model.
- Multimodal capability registry: GET /capabilities reports each worker as available only when its worker URL is configured.
- Worker gateway: authenticated POST /v1/media/{modality} forwards tasks to the configured worker's POST /v1/generate endpoint.
- Text-to-video fallback: when RIKSDO_VIDEO_WORKER_URL is unset, the platform can submit real prompt-to-video jobs to Lightricks LTX-2.3 Distilled on its public Hugging Face ZeroGPU Space. This is a shared demo service with limited free quota, queue/sleep risk, temporary hosted outputs, and no production SLA. Prompts are sent to Hugging Face. Set RIKSDO_HF_VIDEO_ENABLED=false to disable it; a configured RIKSDO_VIDEO_WORKER_URL takes precedence.
- Video: the existing FFmpeg renderer remains a basic storyboard renderer. It is not used as a substitute for a missing text-to-video model.

## Render deployment

The repository's `render.yaml` adds a free CPU-only web service named `riksdo-ai-platform` using `Dockerfile.proxy` and `requirements-proxy.txt`. This image only hosts the authenticated gateway and job-status API; it does not install PyTorch or run video diffusion locally. It disables local Qwen chat inference. Actual video inference is performed by the public LTX-2.3 ZeroGPU Space.

The Blueprint generates `RIKSDO_AI_API_KEY` on the gateway and references the same value from the Spring Boot backend. It enables the backend AI routes and wires the gateway's Render HTTPS URL. Sync the Blueprint in Render after pushing to `main`; a GitHub commit alone does not prove the Render services have deployed. Render Free web services sleep after 15 minutes idle and share a limited monthly instance-hour allowance. Their ephemeral process memory means queued job state can be lost on restart.

## Worker configuration

Configure a private worker URL per modality:

| Modality | Environment variable |
|---|---|
| Image understanding | RIKSDO_VISION_WORKER_URL |
| Speech recognition | RIKSDO_STT_WORKER_URL |
| Natural text-to-speech | RIKSDO_TTS_WORKER_URL |
| Text-to-video | RIKSDO_VIDEO_WORKER_URL |
| Built-in LTX-2.3 fallback | RIKSDO_HF_VIDEO_ENABLED (defaults to true; set false to disable) |
| Hugging Face Space URL override | RIKSDO_HF_VIDEO_SPACE_URL (defaults to https://ltx-2-3.hf.space) |
| Gradio API name override | RIKSDO_HF_VIDEO_API_NAME (defaults to /generate_video) |
| Image-to-video | RIKSDO_IMAGE_VIDEO_WORKER_URL |

Each worker must expose GET /health (2xx when ready) and accept POST /v1/generate with JSON containing modality, prompt, language, input_url and options. For long-running generation, return a JSON job descriptor containing a stable `job_id`; the worker must then expose GET /v1/jobs/{job_id} and return JSON status (for example `queued`, `processing`, `succeeded`, or `failed`), optional progress, output URL and error details. Short tasks may return their completed result directly. The platform probes worker health when GET /capabilities is called; Android displays configured versus healthy separately. Optional worker authentication is forwarded from the matching URL variable suffixed with _TOKEN (for example, RIKSDO_VIDEO_WORKER_URL_TOKEN). Worker URLs and tokens are server-side configuration only; never put them in Android or source control.

Example platform request:

    POST /v1/media/text_to_video
    Authorization: Bearer <RIKSDO_AI_API_KEY>
    Content-Type: application/json

    {
      "prompt": "A cinematic aerial shot over a misty mountain valley at sunrise",
      "language": "English",
      "options": {"duration_seconds": 5, "aspect_ratio": "16:9"}
    }

The gateway forwards the task to the configured worker. It does not synthesize fake output. When a worker returns a job ID, clients can poll GET /v1/media/{modality}/jobs/{job_id}; the Spring Boot API exposes this as GET /api/v1/ai/media/{modality}/jobs/{jobId}, and the Android Retrofit client includes the same polling call. Job IDs are restricted to letters, digits, underscores and hyphens. Without a configured worker, it returns HTTP 503 and names the missing environment variable. A configured URL means a worker is wired, not that its model is healthy. The capabilities response includes a separate health field (healthy, unhealthy, unreachable, or not_configured); the worker's generation response determines task success.

## Security and operations

- All inference and media task routes require the private RIKSDO_AI_API_KEY bearer token.
- Optional worker-specific tokens are forwarded server-to-server.
- Worker URLs are operator-controlled environment variables, never user-supplied URLs.
- Worker requests use modality-specific timeouts so diffusion jobs are not cut off by the short chat default. Defaults: vision 120s, speech recognition 300s, text-to-speech 180s, text-to-video 900s, and image-to-video 900s.
- Override any modality with RIKSDO_{MODALITY}_WORKER_TIMEOUT_SECONDS (for example, RIKSDO_TEXT_TO_VIDEO_WORKER_TIMEOUT_SECONDS=1200). RIKSDO_WORKER_TIMEOUT_SECONDS remains the fallback for unknown/future modalities; values are clamped to at least one second.
- The built-in LTX-2.3 adapter runs generation as a background task and exposes status through GET /v1/media/text_to_video/jobs/{job_id}. Job state is held in process memory: a restart or multi-instance routing can lose status, so this adapter is a demo integration rather than a durable production queue. The public Space owns temporary output hosting; copy important results to durable storage before relying on them.
- Do not expose the model service publicly without TLS, secret management, quotas, and request-size controls.
- Store generated media in durable object storage or a persistent volume; do not assume a free ephemeral host preserves generated files.

## Run tests without downloading model weights

    python -m pip install -r test-requirements.txt
    pytest -q

Tests use a fake chat engine and do not download model weights or require a GPU.

## Run locally

Install a PyTorch build suitable for the machine, then:

    python -m pip install -r requirements.txt
    uvicorn app.main:app --host 0.0.0.0 --port 8090

The first real chat request downloads the configured model. Practical video diffusion generally needs substantial GPU memory and compute. Open-weight models remove per-request API fees, not the need for compute hardware.

## Zero-cost boundary

The source code and open-weight checkpoints may be used without a paid inference API, subject to their licenses. Compute, electricity, bandwidth and storage still have costs. The current Android phone and free CPU-only Render service are not a dependable environment for cinematic diffusion video generation. Do not mark video or natural speech as available until a real compatible worker is connected and tested.
