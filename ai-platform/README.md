# RIKSDO AI Platform — foundation

This is a separately deployable, self-hosted AI service in the RIKSDO monorepo. It is not bundled into the Spring Boot/FFmpeg image, and it does not call a paid inference provider.

## First model

- Chat: `Qwen/Qwen3-0.6B`
- Model card: https://huggingface.co/Qwen/Qwen3-0.6B
- Model license: Apache 2.0 (verify and retain upstream notices when redistributing weights).
- Runtime: PyTorch + Transformers; weights are downloaded from Hugging Face on first inference and cached in `HF_HOME`.
- API: OpenAI-compatible non-streaming `POST /v1/chat/completions`.

The repository contains serving code, not model weights or a newly pretrained foundation model. RIKSDO's own model identity, API boundary, capability registry and future fine-tuning datasets/pipelines are maintained here.

## Run tests without downloading weights

From this directory:

```bash
python -m pip install -r requirements.txt
pytest -q
```

Tests inject a fake engine; they do not download model weights or require a GPU.

## Run locally

Install a PyTorch build suitable for your hardware first. For a CPU-only development machine, install the CPU wheel from the official PyTorch index. Then:

```bash
python -m pip install -r requirements.txt
uvicorn app.main:app --host 0.0.0.0 --port 8090
```

The first real chat request downloads the model. For useful interactive inference, use a machine with enough RAM/VRAM. This service can fall back to CPU through Transformers, but CPU inference may be very slow.

## GPU container

Build from the repository root:

```bash
docker build -f ai-platform/Dockerfile -t riksdo-ai .
docker run --gpus all -p 8090:8090 -v riksdo-model-cache:/models riksdo-ai
```

The Docker image is CUDA-enabled. It is intended for a compatible NVIDIA GPU host. It is not suitable for the user's Android phone or the existing free CPU-only Render service. Model weights are downloaded at runtime into the mounted cache; they are not committed to Git.

## API

- `GET /health` — process health and whether weights are loaded (does not trigger model download).
- `GET /v1/models` — configured chat model.
- `GET /capabilities` — live and planned model capabilities.
- `POST /v1/chat/completions` — OpenAI-compatible chat request.

Example:

```json
{
  "model": "riksdo-chat",
  "messages": [{"role": "user", "content": "Explain Spring Boot simply."}],
  "max_tokens": 256,
  "temperature": 0.7
}
```

The inference endpoint requires a private bearer token configured as `RIKSDO_AI_API_KEY`. The Spring Boot gateway sends the same value from its `RIKSDO_AI_API_KEY` environment variable (`riksdo.ai.api-key`). Keep this value only in server-side environment secrets; never put it in the Android APK or source control. If the key is missing, inference fails closed with HTTP 503; missing or incorrect bearer tokens receive HTTP 401. Health, model-list and capability metadata endpoints remain unauthenticated and reveal no secrets. This is service-to-service authentication only: it does **not** authenticate end users or provide per-user conversation ownership, quotas, or rate limits. Do not expose the Spring Boot AI routes publicly until user authentication and conversation ownership are implemented. The Spring Boot gateway remains disabled by default.

## Hybrid roadmap

1. **Chat foundation (this PR):** Qwen3-0.6B local inference and compatible API.
2. **Spring Boot gateway (this PR):** optional `/api/v1/ai/chat` proxy, disabled unless explicitly configured.
3. **Vision:** evaluate Qwen3-VL-2B as a separately loaded vision model.
4. **Speech:** add speech-to-text and speech output as independent workers.
5. **Video:** evaluate Wan2.1 T2V-1.3B for a dedicated GPU worker. The upstream project documents text-to-video at 480P; its 1.3B checkpoint still requires substantial GPU memory. This is planned only and is not part of this service's live inference yet.
6. **RIKSDO model work:** curate licensed instruction data, build evaluation sets, then fine-tune adapters. Do not claim a RIKSDO-pretrained foundation model until weights have actually been trained and evaluated.

## Zero-cost boundaries

The source code and open-weight checkpoints have no per-request API fee, but compute, electricity, bandwidth, storage and hardware are not free. GitHub Actions and free hosting are not dependable GPU inference capacity. A compatible GPU computer is required for practical local video generation.
