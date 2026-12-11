# RIKSDO Wan2.2 Model Runner

This service loads a locally staged Wan2.2 TI2V 5B Diffusers-format checkpoint and exposes an inference API. It does not download weights or call a hosted inference service.

## Hardware and limitations
- Requires an NVIDIA CUDA GPU with approximately 24 GiB VRAM or more for this 720p profile.
- The service refuses to report ready on CPU-only hosts or GPUs below 23 GiB.
- Free Colab T4 (typically 15 GiB) and L4 (typically 22 GiB) do not satisfy this configured profile; free GPU availability is not guaranteed.
- Set `RIKSDO_WAN_MODEL_PATH` to a local Diffusers-format checkpoint directory (default `/models/wan22-ti2v-5b`). It must contain `model_index.json` and all required weight/config files.
- The runner uses `local_files_only=True`; no Hugging Face, ModelScope, or other remote model download is attempted at runtime. Operators must stage legally obtained weights before starting the worker.
- This is software, not hosted GPU capacity. A compatible GPU machine must be attached and kept running.
- This initial profile generates up to 81 frames (about 5 seconds at 16 fps). It does not claim to generate 10–60 second videos. Longer coherent clips need a separately implemented and tested continuation/stitching strategy. Image-to-video is not advertised.

## Start
```bash
docker build -t riksdo-wan22-runner .
docker run --rm --gpus all -p 8092:8092 -v /path/to/staged/wan22-ti2v-5b:/models/wan22-ti2v-5b:ro -v riksdo-videos:/outputs riksdo-wan22-runner
```

Mount the pre-staged checkpoint at `/models/wan22-ti2v-5b` or set `RIKSDO_WAN_MODEL_PATH`. Startup stays unavailable if the checkpoint is missing. Keep the model runner private to the worker; do not expose it publicly.

## API
- GET /health: ready only after the model is loaded and CUDA/VRAM checks pass.
- POST /v1/generate: text_to_video with prompt, negative_prompt, width, height, num_frames, num_inference_steps, guidance_scale, and seed.
- GET /v1/videos/{job_id}: streams the MP4.

Set the worker's RIKSDO_MODEL_RUNNER_URL to the runner's private URL, such as http://127.0.0.1:8092.
## MP4 delivery

The worker downloads the generated MP4 from the private model runner and uploads it to the backend. The backend stores it temporarily under `RIKSDO_VIDEO_STORAGE_DIR` (default `/tmp/riksdo-videos`) and exposes an authenticated download URL through the job-status response. No S3/R2 bucket or storage credentials are required.

The default Render filesystem is ephemeral: files can disappear after a restart or redeploy. Use a persistent disk or external object storage only when durable video retention is needed.
