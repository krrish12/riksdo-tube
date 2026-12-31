# RIKSDO Video Generation

## Free-GPU profile: Wan2.1 T2V-1.3B (recommended first test)

For a lower-memory temporary GPU, RIKSDO now includes `wan21_worker.py`. It uses the official open-weight Wan2.1 T2V-1.3B model and keeps its pipeline loaded in the worker process, reusing it across the six five-second segments needed for a 30-second video.

- Conservative worker gate: 12 GiB CUDA VRAM. Free Colab may offer a T4-class GPU around 15 GiB, but availability is not guaranteed.
- Native model generation: 832×480 (480p). The final 30-second MP4 is upscaled to 1280×720 (720p dimensions); this is **not native 720p detail**.
- Speed profile: 20 diffusion sampling steps. Increase to 30–40 for better detail at higher latency.
- Six sequential segments are composed into one MP4. The model is loaded once per worker process rather than once per segment.
- Model weights and generated output stay on the temporary GPU runtime; they are not sent to a paid generation API.

A Colab notebook is included: [RIKSDO_Wan21_Colab_GPU_Worker.ipynb](./RIKSDO_Wan21_Colab_GPU_Worker.ipynb). Open it in Google Colab, request a GPU, run the cells, and upload [wan21_worker.py](./wan21_worker.py) when prompted. The notebook prints a temporary Cloudflare URL and worker token. Add these privately to the Render `riksdo-ai-platform` environment as `RIKSDO_VIDEO_WORKER_URL` and `RIKSDO_VIDEO_WORKER_URL_TOKEN`. Keep the Colab session open until generation completes. After a runtime reset, repeat the setup because the URL and process are temporary.

The worker uses the official Wan2.1 inference API and 480p checkpoint. See the [official Wan2.1 repository](https://github.com/Wan-Video/Wan2.1) and [Wan2.1 T2V-1.3B model card](https://huggingface.co/Wan-AI/Wan2.1-T2V-1.3B). The model documentation recommends 480p for this 1.3B model; RIKSDO upscales only for a 720p output file.

### Local Docker deployment for Wan2.1

On a Linux NVIDIA GPU host with at least 12 GiB VRAM, copy `.env.wan21.example` to `.env.wan21`, set a long random worker token, and download the checkpoint into `ai-platform/video-model/models/Wan2.1-T2V-1.3B`. Start it from the repository root:

    docker compose --env-file ai-platform/video-model/.env.wan21 -f ai-platform/video-model/docker-compose.wan21.gpu.yml up -d --build

The worker binds to localhost port 8092. Do not expose it directly to the public internet; use a TLS-authenticated tunnel/reverse proxy.

## Cinematic backend: Wan2.2 TI2V-5B


RIKSDO separates its experimental native research model from its cinematic generation backend.

## Cinematic backend: Wan2.2 TI2V-5B

The optional `wan22_worker.py` adapter runs the official pretrained Wan2.2 TI2V-5B model locally on a self-hosted CUDA machine. It does not call an inference provider or send prompts to a hosted generation API.

Wan2.2 TI2V-5B supports text-to-video and image-to-video at 720p and 24 FPS. The official single-GPU 720p instructions specify at least 24 GB of GPU VRAM. The official model card lists Apache-2.0 licensing for the model. See the [official Wan2.2 repository](https://github.com/Wan-Video/Wan2.2), [official model card](https://huggingface.co/Wan-AI/Wan2.2-TI2V-5B), and [ModelScope model](https://modelscope.cn/models/Wan-AI/Wan2.2-TI2V-5B).

### Temporary Google Colab GPU worker (best-effort free option)

A ready-to-run notebook is included: [RIKSDO_Wan22_Colab_GPU_Worker.ipynb](./RIKSDO_Wan22_Colab_GPU_Worker.ipynb). Open it in Google Colab, select **Runtime → Change runtime type → GPU** if a GPU is offered, then run every cell from top to bottom.

The notebook:
- checks CUDA and actual VRAM before installing/downloading the model;
- stops if no GPU is assigned or the GPU has less than 24 GiB VRAM;
- installs the official Wan2.2 source and downloads the pretrained TI2V-5B checkpoint from ModelScope;
- starts this repository's authenticated FastAPI worker;
- creates a temporary HTTPS Cloudflare quick tunnel so the Render gateway can reach the worker.

**Free Colab is best-effort, not guaranteed:** GPU availability, runtime duration and disconnections are controlled by Google. A commonly assigned smaller GPU will fail the 24 GiB check. The notebook cannot upgrade that GPU or bypass Colab's limits. Keep the runtime active during generation. Model weights, generated videos and the temporary tunnel are lost or change when the runtime resets. After a session starts, copy its temporary URL and configure the gateway's worker URL and token privately; never commit the token. A successful health check is not proof of generation—submit a real job and confirm the resulting MP4.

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

- `seed`: `-1` for random or a non-negative 32-bit integer.
- `duration_seconds`: 5 to 60 seconds in five-second increments; RIKSDO defaults to 30 seconds.
- `size`: `1280*704` (landscape) or `704*1280` (portrait); RIKSDO defaults to 720p landscape.
- `sample_steps`: optional integer from 1 to 100; RIKSDO defaults to 20 steps as a speed-oriented quality/speed compromise (raise to 30–50 for more detail at higher latency).

Example authenticated gateway request for the default profile:

    POST /v1/media/text_to_video
    {
      "prompt": "A cinematic aerial shot over a futuristic city at sunrise",
      "language": "English",
      "options": {
        "duration_seconds": 30,
        "size": "1280*704",
        "sample_steps": 20
      }
    }

A 30-second request is composed from six sequential five-second Wan2.2 generations. Each segment continues from the previous segment's final frame, then FFmpeg joins the segments into one MP4. This is not a single 30-second diffusion pass. Generation time depends heavily on GPU and memory bandwidth; the upstream project reports a five-second 720p clip can take under nine minutes on a consumer GPU, so six segments can still take a long time. The 24 GiB GPU requirement remains. Free Colab does not guarantee such a GPU.

Prompt extension is intentionally disabled by default so generation remains local and does not require a separate prompt API.

## Hardware and cost boundary

The model weights are free to download under their published license, but GPU inference is not free compute. RIKSDO's default generation profile is 30 seconds at 1280×704 (720p-class) using 20 sampling steps. This reduces steps relative to higher-quality settings, but does not remove the need for a compatible GPU. The official 720p setup requires a CUDA GPU with at least 24 GiB VRAM. A phone, CPU-only Render instance, or GitHub Actions runner cannot run this 5B video model at the required performance. Do not point the production gateway at a CPU-only service and expect cinematic output.

The worker checks GPU availability and VRAM before accepting jobs. It returns an explicit not-ready error rather than producing a storyboard or fake AI output. Model weights are not committed to Git.

## Experimental native model

`model.py` and `train.py` remain an independent RIKSDO research prototype. Its tiny 64x64, 8-frame architecture is not a cinematic generator and should not be selected as the production video backend.


## Zero-worker provider option: Zhipu CogVideoX-Flash

RIKSDO also supports an optional direct API route for **CogVideoX-Flash**. This does not require AWS, Colab, a GPU worker, or a local model process. It is a provider-hosted generative video model, not a slideshow renderer. The BigModel API documents asynchronous video creation at `POST /api/paas/v4/videos/generations`, followed by `GET /api/paas/v4/async-result/{id}`; the free model listing identifies `cogvideox-flash` as the free tier. See [video API docs](https://docs.bigmodel.cn/api-reference/模型-api/视频生成异步), [async result docs](https://docs.bigmodel.cn/api-reference/模型-api/查询异步结果), and [CogVideoX-Flash model page](https://docs.bigmodel.cn/cn/guide/models/free/cogvideox-flash).

### Enable it

Set these environment variables on the RIKSDO AI platform service (Render):
- `RIKSDO_VIDEO_PROVIDER=zhipu`
- `RIKSDO_ZHIPU_VIDEO_MODEL=cogvideox-flash`
- `ZHIPU_API_KEY=<your private BigModel API key>`

Keep the API key in Render Environment, never in GitHub or the Android app. No paid model fallback is implemented. The adapter only permits `cogvideox-flash` and accepts 5- or 10-second text prompts (512 characters maximum). It returns an asynchronous job ID; poll the existing media job endpoint until complete, then stream the MP4 through the authenticated RIKSDO gateway.

**Free-tier caveat:** public model listings identify CogVideoX-Flash as free, but account eligibility, geographic restrictions, concurrency/rate limits and quota are controlled by BigModel and must be checked in the account console. A configured API key is not proof of successful generation. Do not add payment details or switch to paid models. The integration is not considered production-verified until an actual MP4 has been generated and downloaded successfully.
