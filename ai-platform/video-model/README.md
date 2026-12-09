# RIKSDO Video Generation

RIKSDO separates its experimental native research model from its cinematic generation backend.

## Cinematic backend: Wan2.2 TI2V-5B

The optional `wan22_worker.py` adapter runs the official pretrained Wan2.2 TI2V-5B model locally on a self-hosted CUDA machine. It does not call an inference provider or send prompts to a hosted generation API.

Wan2.2 TI2V-5B supports text-to-video and image-to-video at 720p and 24 FPS. The official single-GPU 720p instructions specify at least 24 GB of GPU VRAM. The official model card lists Apache-2.0 licensing for the model. See the [official Wan2.2 repository](https://github.com/Wan-Video/Wan2.2), [official model card](https://huggingface.co/Wan-AI/Wan2.2-TI2V-5B), and [ModelScope model](https://modelscope.cn/models/Wan-AI/Wan2.2-TI2V-5B).

### Worker setup

1. Install the official Wan2.2 source code from [Wan-Video/Wan2.2](https://github.com/Wan-Video/Wan2.2) on a CUDA-capable Linux host and install its documented dependencies.
2. Download the official `Wan2.2-TI2V-5B` model weights from the official ModelScope model repository. Store them outside this Git repository on persistent disk.
3. Install the worker API dependencies with `pip install -r worker-requirements.txt` in the same Python environment as Wan2.2.
4. Set these environment variables:

   - `WAN22_REPO_DIR`: local directory containing Wan2.2's `generate.py`.
   - `WAN22_CHECKPOINT_DIR`: local directory containing the TI2V-5B pretrained weights.
   - `RIKSDO_VIDEO_OUTPUT_DIR`: persistent directory for generated MP4 files.
   - `RIKSDO_VIDEO_WORKER_TOKEN`: required, strong bearer token shared with the RIKSDO gateway.
   - `WAN22_GENERATION_TIMEOUT_SECONDS`: optional timeout; defaults to 2700 seconds.
   - `WAN22_ALLOWED_IMAGE_HOSTS`: comma-separated exact HTTPS hostnames allowed for image-to-video input downloads (for example, your own object-storage hostname). Redirects are rejected; JPEG and PNG files up to 20 MiB are accepted.

5. Start the adapter:

       uvicorn wan22_worker:app --host 0.0.0.0 --port 8091

6. Set the RIKSDO gateway's `RIKSDO_VIDEO_WORKER_URL` to this worker URL and its worker token to the same secret.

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
