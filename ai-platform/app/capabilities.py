"""Central capability registry for independently deployable RIKSDO model workers."""
from __future__ import annotations

import os


WORKERS = {
    "vision": {"env": "RIKSDO_VISION_WORKER_URL", "candidate": "Qwen/Qwen3-VL-2B-Instruct", "description": "Image understanding and visual question answering."},
    "speech_to_text": {"env": "RIKSDO_STT_WORKER_URL", "candidate": "Whisper", "description": "Speech recognition and transcription."},
    "text_to_speech": {"env": "RIKSDO_TTS_WORKER_URL", "candidate": "Kokoro or another locally hosted TTS model", "description": "Natural voice generation from text."},
    "text_to_video": {"env": "RIKSDO_VIDEO_WORKER_URL", "candidate": "Wan2.2 TI2V-5B (self-hosted open-weight foundation)", "description": "Generate cinematic video from text prompts using the self-hosted Wan2.2 TI2V-5B worker."},
    "image_to_video": {"env": "RIKSDO_IMAGE_VIDEO_WORKER_URL", "candidate": "Wan2.2 TI2V-5B (self-hosted open-weight foundation)", "description": "Animate a trusted input image into video footage using the same self-hosted Wan2.2 worker."},
}


def worker_url(modality: str) -> str:
    config = WORKERS.get(modality)
    return os.getenv(config["env"], "").strip() if config else ""


def capability_status(modality: str) -> dict:
    config = WORKERS[modality]
    url = worker_url(modality)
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
