import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "compute-worker"))
from worker import compatible_runner_health


def healthy(**overrides):
    payload = {
        "status": "ready",
        "model": "Wan-AI/Wan2.2-TI2V-5B",
        "cuda_available": True,
        "gpu_vram_gib": 24.0,
        "capabilities": ["text_to_video"],
    }
    payload.update(overrides)
    return payload


def test_worker_accepts_exact_wan22_profile():
    assert compatible_runner_health(healthy()) is True


def test_worker_rejects_missing_or_wrong_model():
    assert compatible_runner_health(healthy(model="Wan-AI/Wan2.1-T2V-1.3B")) is False
    assert compatible_runner_health(healthy(model=None)) is False


def test_worker_rejects_insufficient_vram():
    assert compatible_runner_health(healthy(gpu_vram_gib=23.99)) is False
    assert compatible_runner_health(healthy(gpu_vram_gib="not-a-number")) is False


def test_worker_rejects_cpu_or_non_ready_runner():
    assert compatible_runner_health(healthy(cuda_available=False)) is False
    assert compatible_runner_health(healthy(status="unavailable")) is False


def test_worker_rejects_missing_text_to_video_capability():
    assert compatible_runner_health(healthy(capabilities=["image_to_video"])) is False
