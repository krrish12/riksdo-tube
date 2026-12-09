# RIKSDO AI Platform

RIKSDO AI is the orchestration and inference API for models operated by RIKSDO. It exposes chat and multimodal worker interfaces while keeping model execution behind server-side endpoints.

## Current implementation

- Chat: Qwen3-0.6B through Transformers, loaded by the RIKSDO AI process. These are open pretrained weights; this repository does not claim RIKSDO trained a foundation model from scratch.
- Worker gateway: authenticated POST /v1/media/{modality} forwards work only to the configured RIKSDO-owned worker URL.
- Capabilities: GET /capabilities reports a modality as configured only when its RIKSDO worker URL is present, and reports health separately.
- Text-to-video: no Hugging Face, external provider, or hosted demo fallback is used. It remains unavailable until a RIKSDO-controlled video model worker is deployed at RIKSDO_VIDEO_WORKER_URL.
- FFmpeg renderer: retained for basic editing/assembly only. It is not generative AI footage.

## Model ownership and execution

RIKSDO must control the inference service, model configuration, job API, and output storage. Open-weight model checkpoints can be self-hosted under their licenses; using them does not mean RIKSDO trained a foundation model from scratch. Training a new foundation model requires a suitable dataset, GPU compute, evaluation and ongoing maintenance.

The current Android phone and free CPU-only Render service cannot run a cinematic video diffusion model. Do not claim real prompt-to-video is available until a self-hosted model worker is deployed and a real generation has been verified. This gateway can connect to that worker without routing prompts to an external hosted inference provider.

## Render deployment

The Render Blueprint includes a CPU-only RIKSDO gateway and backend. The gateway does not install video diffusion weights or pretend CPU rendering is AI generation. Sync the Blueprint in Render after pushing to main; a GitHub commit alone does not prove deployment.

## RIKSDO worker contract

Configure a RIKSDO-controlled worker URL per modality:

| Modality | Environment variable |
|---|---|
| Image understanding | RIKSDO_VISION_WORKER_URL |
| Speech recognition | RIKSDO_STT_WORKER_URL |
| Natural text-to-speech | RIKSDO_TTS_WORKER_URL |
| Text-to-video | RIKSDO_VIDEO_WORKER_URL |
| Image-to-video | RIKSDO_IMAGE_VIDEO_WORKER_URL |

Each worker must expose GET /health and POST /v1/generate. For long-running generation, return a stable job_id and expose GET /v1/jobs/{job_id}. The gateway forwards an optional worker token from the matching URL variable suffixed with _TOKEN. Keep worker URLs and tokens server-side.

Without a configured worker, the API returns HTTP 503 rather than generating a fake video. Job state is owned by the worker and queried through the gateway. Use durable storage for generated media.

## Tests

    python -m pip install -r test-requirements.txt
    pytest -q

Tests use a fake chat engine and do not download model weights or require a GPU.
