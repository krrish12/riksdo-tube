"""Registry and compatibility checks for locally hosted open-weight video models.

This module never downloads weights or calls a hosted inference provider. Selection is
metadata-only; validation requires the configured RIKSDO worker to report a loaded model.
"""
from __future__ import annotations

from typing import Any

CATALOG: tuple[dict[str, Any], ...] = (
    {
        "id": "wan21-t2v-1.3b",
        "name": "Wan 2.1 T2V 1.3B (low-memory)",
        "model_id": "Wan-AI/Wan2.1-T2V-1.3B",
        "modality": "text_to_video",
        "weights_source": "Hugging Face or ModelScope download; local checkpoint only",
        "license": "Apache-2.0",
        "license_url": "https://github.com/Wan-Video/Wan2.1",
        "minimum_vram_gib": 12.0,
        "recommended_vram_gib": 12.0,
        "max_duration_seconds": 30,
        "resolution": "720p-upscaled-from-480p",
        "runtime": "official_wan21_local",
        "notes": "Lower-memory option for a 12 GiB-class GPU. Generates native 832x480 segments and upscales the final 30-second MP4 to 1280x720; output is 720p dimensions, not native 720p detail.",
    },
    {
        "id": "wan22-ti2v-5b",
        "name": "Wan 2.2 TI2V 5B",
        "model_id": "Wan-AI/Wan2.2-TI2V-5B",
        "modality": "text_to_video",
        "weights_source": "ModelScope download or operator-staged local checkpoint",
        "license": "Apache-2.0",
        "license_url": "https://github.com/Wan-Video/Wan2.2",
        "minimum_vram_gib": 24.0,
        "recommended_vram_gib": 24.0,
        "max_duration_seconds": 30,
        "resolution": "720p",
        "runtime": "official_wan_local",
        "notes": "Self-hosted official Wan2.2 worker composes six sequential five-second clips for a 30-second output. Requires a CUDA GPU with at least 24 GiB VRAM for the 720p profile; 20 sampling steps are the speed-oriented default.",
    },
)


def list_models(modality: str = "text_to_video") -> list[dict[str, Any]]:
    return [dict(model) for model in CATALOG if model["modality"] == modality]


def select_model(available_vram_gib: float, modality: str = "text_to_video",
                 preferred_model: str | None = None) -> dict[str, Any]:
    if available_vram_gib < 0:
        raise ValueError("available_vram_gib cannot be negative")
    candidates = list_models(modality)
    if preferred_model:
        candidates = [model for model in candidates if model["id"] == preferred_model]
        if not candidates:
            raise ValueError("Unknown model or unsupported modality")
    compatible = [model for model in candidates
                  if available_vram_gib >= model["minimum_vram_gib"]]
    if not compatible:
        return {
            "selected": None,
            "available_vram_gib": round(available_vram_gib, 2),
            "compatible_models": [],
            "status": "no_compatible_model",
            "reason": "No catalog model meets the minimum GPU memory requirement.",
        }
    # Prefer the highest-capability model that fits, unless explicitly requested.
    selected = max(compatible, key=lambda model: model["minimum_vram_gib"])
    return {
        "selected": dict(selected),
        "available_vram_gib": round(available_vram_gib, 2),
        "compatible_models": [model["id"] for model in compatible],
        "status": "selected",
        "reason": "Selection is based on declared minimum VRAM; a live worker validation is still required.",
    }


def validate_worker(model_id: str, health: dict[str, Any]) -> dict[str, Any]:
    model = next((item for item in CATALOG if item["id"] == model_id or item["model_id"] == model_id), None)
    if model is None:
        return {"valid": False, "status": "rejected", "reason": "Model is not in the approved open-weight catalog."}
    reported_model = health.get("model")
    gpu_vram = health.get("gpu_vram_gib", 0)
    capabilities = health.get("capabilities") or []
    checks = {
        "worker_ready": health.get("status") == "ready",
        "model_loaded": reported_model == model["model_id"],
        "cuda_available": health.get("cuda_available") is True,
        "minimum_vram_met": isinstance(gpu_vram, (int, float)) and gpu_vram >= model["minimum_vram_gib"],
        "modality_supported": model["modality"] in capabilities,
    }
    valid = all(checks.values())
    return {
        "valid": valid,
        "status": "validated" if valid else "rejected",
        "model": model["id"],
        "model_id": model["model_id"],
        "license": model["license"],
        "checks": checks,
        "reported_worker_model": reported_model,
        "reported_gpu_vram_gib": gpu_vram,
        "reason": "Worker reports the selected model loaded and hardware-compatible." if valid else "Worker health does not satisfy every model/hardware check; generation must remain disabled.",
    }
