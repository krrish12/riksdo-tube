import importlib.util
import sys
from pathlib import Path

MODULE_PATH = Path(__file__).resolve().parents[1] / "wan21_worker.py"
SPEC = importlib.util.spec_from_file_location("wan21_worker_test", MODULE_PATH)
wan21 = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = wan21
SPEC.loader.exec_module(wan21)


def test_default_profile_is_30_seconds_720p_export_from_480p():
    assert wan21.DEFAULT_DURATION_SECONDS == 30
    assert wan21.DEFAULT_SAMPLE_STEPS == 20
    assert wan21.MIN_VRAM_GIB == 12


def test_duration_validation():
    assert [wan21.validate_duration_seconds(x) for x in (5, 10, 15, 30)] == [5, 10, 15, 30]
    for value in (0, 4, 7, 35, 60, True, 5.5):
        try:
            wan21.validate_duration_seconds(value)
        except ValueError:
            pass
        else:
            raise AssertionError(f"invalid duration {value!r} was accepted")


def test_worker_requires_configured_token(monkeypatch):
    monkeypatch.setattr(wan21, "API_KEY", "")
    try:
        wan21.authorize(None)
    except wan21.HTTPException as exc:
        assert exc.status_code == 503
    else:
        raise AssertionError("missing token must be rejected")


def test_worker_rejects_wrong_token(monkeypatch):
    monkeypatch.setattr(wan21, "API_KEY", "secret")
    try:
        wan21.authorize("Bearer wrong")
    except wan21.HTTPException as exc:
        assert exc.status_code == 401
    else:
        raise AssertionError("wrong token must be rejected")


def test_health_reports_low_memory_model_profile(monkeypatch):
    monkeypatch.setattr(wan21, "source_ready", lambda: True)
    monkeypatch.setattr(wan21, "checkpoint_weights_ready", lambda: True)
    monkeypatch.setattr(wan21, "gpu_status", lambda: {"available": True, "name": "Test GPU", "vram_gib": 15.0})
    payload = wan21.health()
    assert payload["status"] == "ready"
    assert payload["model"] == "Wan-AI/Wan2.1-T2V-1.3B"
    assert payload["native_generation_resolution"] == "832x480"
    assert payload["output_resolution"] == "1280x720"


def test_docker_profile_uses_official_wan21_source_and_localhost_binding():
    root = Path(__file__).resolve().parents[1]
    dockerfile = (root / "Dockerfile.wan21").read_text(encoding="utf-8")
    compose = (root / "docker-compose.wan21.gpu.yml").read_text(encoding="utf-8")
    assert "Wan-Video/Wan2.1.git" in dockerfile
    assert "wan21_worker:app" in dockerfile
    assert "gpus: all" in compose
    assert "127.0.0.1:" in compose
