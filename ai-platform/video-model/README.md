# RIKSDO Video Generation

RIKSDO separates its experimental native research model from its cinematic generation backend.

## Cinematic backend: Wan2.2 TI2V-5B

The optional `wan22_worker.py` adapter runs the official pretrained Wan2.2 TI2V-5B model locally on a self-hosted CUDA machine. It does not call an inference provider or send prompts to a hosted generation API.

Wan2.2 TI2V-5B supports text-to-video and image-to-video at 720p and 24 FPS. The official single-GPU 720p instructions specify at least 24 GB of GPU VRAM. The official model card lists Apache-2.0 licensing for the model. See the [official Wan2.2 repository](https://github.com/Wan-Video/Wan2.2), [official model card](https://huggingface.co/Wan-AI/Wan2.2-TI2V-5B), and [ModelScope model](https://modelscope.cn/models/Wan-AI/Wan2.2-TI2V-5B).

### Docker GPU worker setup

The repository now contains a dedicated Docker image and Compose definition for the **Wan2.2 adapter**. This is separate from the Render CPU web service.

1. Use a Linux host with an NVIDIA CUDA GPU and at least **24 GiB VRAM** (the official single-GPU 720p requirement), NVIDIA drivers, Docker Engine, Docker Compose v2, and NVIDIA Container Toolkit. Confirm `nvidia-smi` works on the host.
2. Clone this repository on that host. From the repository root, copy `ai-platform/video-model/.env.gpu.example` to `ai-platform/video-model/.env`.
3. Generate a private token on that host (for example, `openssl rand -hex 32`) and replace the example value of `RIKSDO_VIDEO_WORKER_TOKEN` in the private `.env` file. Do not commit or share this value in chat.
4. Download the official `Wan2.2-TI2V-5B` checkpoint to `ai-platform/video-model/models/Wan2.2-TI2V-5B` (or set `WAN22_MODEL_DIR` to another local folder). Keep model weights outside Git; they are several gigabytes and are not included in the Docker image.
5. Build and start the worker from the repository root:

       docker compose --env-file ai-platform/video-model/.env -f ai-platform/video-model/docker-compose.gpu.yml up -d --build

6. Check the worker:

       curl http://127.0.0.1:8091/health
       docker compose --env-file ai-platform/video-model/.env -f ai-platform/video-model/docker-compose.gpu.yml logs -f

   Health must report `status: ready`, a detected CUDA GPU, at least 24 GiB VRAM, and `checkpoint_ready: true`. A healthy container alone is not proof that a video has been generated.
7. The Compose file binds the API to localhost only. **Do not expose port 8091 directly to the public internet.** To connect Render's remote gateway, configure a TLS-protected private tunnel/reverse proxy with bearer-token protection, then set the gateway's `RIKSDO_VIDEO_WORKER_URL` and `RIKSDO_VIDEO_WORKER_URL_TOKEN` to the reachable worker URL and the same secret. Also set `RIKSDO_IMAGE_VIDEO_WORKER_URL` and `RIKSDO_IMAGE_VIDEO_WORKER_URL_TOKEN` if image-to-video is enabled.

The image installs the official Wan2.2 source and its requirements, then starts `wan22_worker:app`. It does **not** start the experimental `worker.py` research prototype. The worker uses local pretrained weights and makes no hosted generation API calls.

### API

- `GET /health` reports whether source code, model weights and a CUDA GPU with at least 24 GiB VRAM are available.
- `POST /v1/generate` accepts the existing RIKSDO worker payload and returns a queued job. Set `modality` to `text_to_video` for text-only generation, or `image_to_video` with an `input_url` for image animation.
- `GET /v1/jobs/{job_id}` returns the job status.
- `GET /outputs/{job_id}.mp4` serves the generated video.

Image-to-video input URLs must use HTTPS and their exact hostname must be listed in `WAN22_ALLOWED_IMAGE_HOSTS`. The worker does not follow redirects and enforces an input-size limit to reduce server-side request forgery and oversized-download risks.

Set both gateway variables `RIKSDO_VIDEO_WORKER_URL` and `RIKSDO_IMAGE_VIDEO_WORKER_URL` to the same worker base URL. Set `RIKSDO_VIDEO_WORKER_URL_TOKEN` and `RIKSDO_IMAGE_VIDEO_WORKER_URL_TOKEN` to the same value as `RIKSDO_VIDEO_WORKER_TOKEN` on the worker.

Supported options:

- `size`: `1280*704` (landscape) or `704*1280` (portrait).
- `seed`: `-1` for random or a non-negative 32-bit integer.
- `sample_steps`: optional integer from 1 to 100.

Prompt extension is intentionally disabled by default so generation remains local and does not require a separate prompt API.

## Hardware and cost boundary

The model weights are free to download under their published license, but GPU inference is not free compute. The official 720p setup requires a CUDA GPU with at least 24 GiB VRAM. A phone, CPU-only Render instance, or GitHub Actions runner cannot run this 5B video model at the required performance. Do not point the production gateway at a CPU-only service and expect cinematic output.

The worker checks GPU availability and VRAM before accepting jobs. It returns an explicit not-ready error rather than producing a storyboard or fake AI output. Model weights are not committed to Git.

## Experimental native model

`model.py` and `train.py` remain an independent RIKSDO research prototype. Its tiny 64x64, 8-frame architecture is not a cinematic generator and should not be selected as the production video backend.
