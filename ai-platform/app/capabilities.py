"""Central capability registry for independently deployable RIKSDO model workers."""
from __future__ import annotations

import os


WORKERS = {
    "vision": {"env": "RIKSDO_VISION_WORKER_URL", "candidate": "Qwen/Qwen3-VL-2B-Instruct", "description": "Image understanding and visual question answering."},
    "speech_to_text": {"env": "RIKSDO_STT_WORKER_URL", "candidate": "Whisper", "description": "Speech recognition and transcription."},
    "text_to_speech": {"env": "RIKSDO_TTS_WORKER_URL", "candidate": "Kokoro or another locally hosted TTS model", "description": "Natural voice generation from text."},
    "text_to_video": {"env": "RIKSDO_VIDEO_WORKER_URL", "candidate": "Wan2.1 T2V 1.3B (12 GiB low-memory) or Wan2.2 TI2V-5B (24 GiB native 720p)", "description": "Generate video from text prompts using a self-hosted open-weight Wan worker; the lower-memory profile upscales native 480p to a 720p export."},
    "image_to_video": {"env": "RIKSDO_IMAGE_VIDEO_WORKER_URL", "candidate": "Wan2.2 TI2V-5B (self-hosted open-weight foundation)", "description": "Animate a trusted input image into video footage using the same self-hosted Wan2.2 worker."},
}


def worker_url(modality: str) -> str:
    config = WORKERS.get(modality)
    return os.getenv(config["env"], "").strip() if config else ""


def capability_status(modality: str) -> dict:
    config = WORKERS[modality]
    url = worker_url(modality)
    provider = os.getenv("RIKSDO_VIDEO_PROVIDER", "").strip().lower()
    if modality == "text_to_video" and (provider == "hf_spaces" or (not provider and os.getenv("HF_TOKEN", "").strip())):
        configured = bool(os.getenv("HF_TOKEN", "").strip())
        return {
            "status": "configured" if configured else "unavailable",
            "candidate": "FLUX.1-schnell + Wan2.1 Fast (Hugging Face Spaces)",
            "description": "Generate a still image from text with FLUX, then animate it with Wan2.1 on remote Hugging Face GPU Spaces.",
            "worker_configured": configured,
            "provider": "hf_spaces",
            "required_env": "HF_TOKEN",
            "api": f"/v1/media/{modality}",
            "note": "Hugging Face token is configured; generation depends on Space availability and account GPU quota." if configured else "Set HF_TOKEN privately on the Render service. No paid provider fallback is enabled.",
        }
    if modality == "text_to_video" and os.getenv("RIKSDO_VIDEO_PROVIDER", "").strip().lower() == "zhipu":
        configured = bool(os.getenv("ZHIPU_API_KEY", "").strip())
        return {
            "status": "configured" if configured else "unavailable",
            "candidate": "Zhipu CogVideoX-Flash (free model tier)",
            "description": "Natural text-to-video generation through the provider's asynchronous video API.",
            "worker_configured": configured,
            "provider": "zhipu",
            "model": os.getenv("RIKSDO_ZHIPU_VIDEO_MODEL", "cogvideox-flash"),
            "required_env": "ZHIPU_API_KEY",
            "api": f"/v1/media/{modality}",
            "note": "API key is configured; account eligibility, free quota and successful generation still require a real test." if configured else "Set ZHIPU_API_KEY privately. No paid model fallback is enabled.",
        }
    configured = bool(url)
    return {
        "status": "configured" if configured else "unavailable",
        "candidate": config["candidate"],
        "description": config["description"],
        "worker_configured": configured,
        "required_env": config["env"],
        "api": f"/v1/media/{modality}",
        "note": "Self-hosted model worker URL is configured; generation depends on the worker health." if url else "No self-hosted model worker is connected. This capability is unavailable; no external hosted model is used.",
    }


def all_capabilities(chat_enabled: bool) -> dict:
    result = {"chat": {"status": "configured" if chat_enabled else "disabled", "model": os.getenv("RIKSDO_MODEL_ID", "Qwen/Qwen3-0.6B"), "api": "/v1/chat/completions"}}
    result.update({name: capability_status(name) for name in WORKERS})
    return result
