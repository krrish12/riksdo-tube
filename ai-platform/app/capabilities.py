"""Central capability registry for independently deployable RIKSDO model workers."""
from __future__ import annotations

import os

from .hf_zero_gpu import enabled as hf_video_enabled

WORKERS = {
    "vision": {"env": "RIKSDO_VISION_WORKER_URL", "candidate": "Qwen/Qwen3-VL-2B-Instruct", "description": "Image understanding and visual question answering."},
    "speech_to_text": {"env": "RIKSDO_STT_WORKER_URL", "candidate": "Whisper", "description": "Speech recognition and transcription."},
    "text_to_speech": {"env": "RIKSDO_TTS_WORKER_URL", "candidate": "Kokoro or another locally hosted TTS model", "description": "Natural voice generation from text."},
    "text_to_video": {"env": "RIKSDO_VIDEO_WORKER_URL", "candidate": "Lightricks/LTX-2.3 Distilled on Hugging Face ZeroGPU", "description": "Generate short video footage from a text prompt using a hosted diffusion model."},
    "image_to_video": {"env": "RIKSDO_IMAGE_VIDEO_WORKER_URL", "candidate": "A compatible open-weight image-to-video model", "description": "Animate an input image into video footage."},
}


def worker_url(modality: str) -> str:
    config = WORKERS.get(modality)
    return os.getenv(config["env"], "").strip() if config else ""


def capability_status(modality: str) -> dict:
    config = WORKERS[modality]
    url = worker_url(modality)
    builtin_video = modality == "text_to_video" and not url and hf_video_enabled()
    configured = bool(url) or builtin_video
    return {
        "status": "configured" if configured else "unavailable",
        "candidate": config["candidate"],
        "description": config["description"],
        "worker_configured": configured,
        "required_env": config["env"] if not builtin_video else "RIKSDO_HF_VIDEO_ENABLED",
        "api": f"/v1/media/{modality}",
        "note": (
            "Using the public LTX-2.3 ZeroGPU demo. It has a shared, limited free quota, may queue or sleep, and is not a dedicated production service."
            if builtin_video else
            "Worker URL is configured; successful generation still depends on the worker and model being healthy."
            if url else
            "No model worker is connected. This capability is not currently executable."
        ),
    }


def all_capabilities(chat_enabled: bool) -> dict:
    result = {"chat": {"status": "configured" if chat_enabled else "disabled", "model": os.getenv("RIKSDO_MODEL_ID", "Qwen/Qwen3-0.6B"), "api": "/v1/chat/completions"}}
    result.update({name: capability_status(name) for name in WORKERS})
    return result
