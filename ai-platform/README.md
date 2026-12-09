# RIKSDO AI Platform

RIKSDO AI is the orchestration and inference API for models operated by RIKSDO. It exposes chat and multimodal worker interfaces while keeping model execution behind server-side endpoints.

## Current implementation

- Chat: Qwen3-0.6B through Transformers, loaded by the RIKSDO AI process. These are open pretrained weights; this repository does not claim RIKSDO trained a foundation model from scratch.
- Worker gateway: authenticated POST /v1/media/{modality} forwards work only to the configured RIKSDO-owned worker URL.
- Capabilities: GET /capabilities reports a modality as configured only when its RIKSDO worker URL is present, and reports health separately.
- Text-to-video: a new original RIKSDO Video v0 training and inference prototype is in [video-model](video-model/README.md). It starts from random weights and requires licensed training clips and GPU training before it can generate anything.
- No Hugging Face, external provider, or hosted demo fallback is used.
- FFmpeg renderer: retained for basic editing/assembly only. It is not generative AI footage.

## RIKSDO Video v0

The new prototype is a small text-conditioned 3D diffusion denoiser trained from scratch. It includes a model architecture, training loop, video-to-dataset preparation utility, GPU worker container, inference API, and shape/tokenizer tests. Its first target is only 8 frames at 64x64 pixels. This is a research baseline, not a cinematic production model, and its hashed-token text conditioning is deliberately simple.

No trained checkpoint is included in Git. Until a checkpoint has been trained on a substantial, properly licensed video-caption dataset, the worker returns HTTP 503 rather than pretending a generated clip exists. The worker is synchronous v0 and keeps job state in memory; durable jobs and media storage are still required before production.

See [the model training guide](video-model/README.md) for dataset preparation, training, and worker startup.

## Model ownership and execution

RIKSDO controls the model architecture, training code, checkpoint format, inference service, and API. The initial model is randomly initialized; it is not a renamed Hugging Face model. Building a useful video model requires a suitable dataset, substantial GPU compute, repeated training, evaluation, and maintenance.

The current Android phone and free CPU-only Render service cannot train or run a cinematic video diffusion model. Do not claim real prompt-to-video is available until a trained self-hosted model worker is deployed and a real generation has been verified. This gateway does not route prompts to an external hosted inference provider.

## Render deployment

The Render Blueprint includes a CPU-only RIKSDO gateway and backend. The separate video worker Dockerfile requires a CUDA-capable GPU host and persistent storage. Do not deploy it to the existing CPU-only Render service. Sync the Blueprint in Render after pushing to main; a GitHub commit alone does not prove deployment.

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

## Existing gateway tests

    python -m pip install -r test-requirements.txt
    pytest -q

The gateway tests use a fake chat engine and do not download model weights or require a GPU. The new video-model tests require the video-model dependencies and run with:

    cd ai-platform/video-model
    pip install -r requirements.txt
    pytest -q tests
