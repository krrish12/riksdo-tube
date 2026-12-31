import importlib.util
import sys
from pathlib import Path

MODULE_PATH = Path(__file__).resolve().parents[1] / "wan22_worker.py"
SPEC = importlib.util.spec_from_file_location("wan22_worker_test", MODULE_PATH)
wan22 = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = wan22
SPEC.loader.exec_module(wan22)


def test_command_uses_official_wan22_ti2v_task_and_local_weights(tmp_path):
    command = wan22.build_generation_command(
        "A cinematic tracking shot through a rain-soaked neon street",
        tmp_path / "scene.mp4",
        size="1280*704",
        seed=42,
        sample_steps=30,
    )
    assert "--task" in command
    assert command[command.index("--task") + 1] == "ti2v-5B"
    assert command[command.index("--ckpt_dir") + 1] == str(wan22.WAN22_CHECKPOINT_DIR)
    assert command[command.index("--save_file") + 1] == str(tmp_path / "scene.mp4")
    assert "--offload_model" in command
    assert "--t5_cpu" in command
    assert command[command.index("--base_seed") + 1] == "42"


def test_command_rejects_unsupported_resolution(tmp_path):
    try:
        wan22.build_generation_command("A cinematic shot", tmp_path / "scene.mp4", size="1920*1080")
    except ValueError as exc:
        assert "size" in str(exc)
    else:
        raise AssertionError("unsupported size must be rejected")


def test_command_rejects_invalid_step_count(tmp_path):
    try:
        wan22.build_generation_command(
            "A cinematic shot", tmp_path / "scene.mp4", sample_steps=0
        )
    except ValueError as exc:
        assert "sample_steps" in str(exc)
    else:
        raise AssertionError("invalid step count must be rejected")


def test_checkpoint_readiness_requires_weight_file(tmp_path, monkeypatch):
    monkeypatch.setattr(wan22, "WAN22_CHECKPOINT_DIR", tmp_path)
    (tmp_path / "config.json").write_text("{}", encoding="utf-8")
    assert not wan22.checkpoint_weights_ready()
    (tmp_path / "diffusion_model.safetensors").write_bytes(b"weights")
    assert wan22.checkpoint_weights_ready()


def test_image_to_video_command_includes_local_image(tmp_path):
    image = tmp_path / "input.jpg"
    command = wan22.build_generation_command(
        "Animate the scene with a slow cinematic camera push",
        tmp_path / "scene.mp4",
        image_file=image,
    )
    assert "--image" in command
    assert command[command.index("--image") + 1] == str(image)


def test_image_download_rejects_untrusted_host(tmp_path, monkeypatch):
    monkeypatch.setattr(wan22, "ALLOWED_IMAGE_HOSTS", {"trusted.example"})
    try:
        wan22.download_input_image("https://attacker.example/image.jpg", tmp_path / "input.jpg")
    except ValueError as exc:
        assert "not allowlisted" in str(exc)
    else:
        raise AssertionError("untrusted image host must be rejected")


def test_image_download_requires_https(tmp_path, monkeypatch):
    monkeypatch.setattr(wan22, "ALLOWED_IMAGE_HOSTS", {"trusted.example"})
    try:
        wan22.download_input_image("http://trusted.example/image.jpg", tmp_path / "input.jpg")
    except ValueError as exc:
        assert "HTTPS" in str(exc)
    else:
        raise AssertionError("non-HTTPS image URL must be rejected")


def test_worker_generation_requires_configured_bearer_token(monkeypatch):
    monkeypatch.setattr(wan22, "API_KEY", "")
    try:
        wan22.authorize(None)
    except wan22.HTTPException as exc:
        assert exc.status_code == 503
        assert "TOKEN" in exc.detail
    else:
        raise AssertionError("missing worker token must be rejected")


def test_worker_rejects_invalid_bearer_token(monkeypatch):
    monkeypatch.setattr(wan22, "API_KEY", "worker-secret")
    try:
        wan22.authorize("Bearer wrong")
    except wan22.HTTPException as exc:
        assert exc.status_code == 401
    else:
        raise AssertionError("invalid worker token must be rejected")


def test_worker_image_to_video_requires_input_url(monkeypatch):
    monkeypatch.setattr(wan22, "API_KEY", "worker-secret")
    body = wan22.GenerateRequest(
        modality="image_to_video",
        prompt="Animate this cinematic scene",
    )
    try:
        wan22.generate(body, wan22.BackgroundTasks(), "Bearer worker-secret")
    except wan22.HTTPException as exc:
        assert exc.status_code == 422
        assert "input_url" in exc.detail
    else:
        raise AssertionError("image-to-video without an image URL must be rejected")



def test_duration_validation_accepts_supported_lengths():
    assert [wan22.validate_duration_seconds(value) for value in (5, 10, 15, 30, 60)] == [5, 10, 15, 30, 60]


def test_duration_validation_rejects_out_of_range_and_non_five_second_lengths():
    for value in (0, 4, 7, 65, 120):
        try:
            wan22.validate_duration_seconds(value)
        except ValueError as exc:
            assert "duration_seconds" in str(exc)
        else:
            raise AssertionError(f"invalid duration {value} must be rejected")


def test_duration_validation_rejects_fractional_and_boolean_values():
    for value in (5.5, True, "5.5", "15.0"):
        try:
            wan22.validate_duration_seconds(value)
        except ValueError:
            pass
        else:
            raise AssertionError(f"invalid duration {value!r} must be rejected")


def test_video_output_requires_worker_token(tmp_path, monkeypatch):
    monkeypatch.setattr(wan22, "API_KEY", "worker-secret")
    monkeypatch.setattr(wan22, "OUTPUT_DIR", tmp_path)
    (tmp_path / "sample.mp4").write_bytes(b"fake-mp4")
    try:
        wan22.output_file("sample.mp4")
    except wan22.HTTPException as exc:
        assert exc.status_code == 401
    else:
        raise AssertionError("video output must require authentication")
    response = wan22.output_file("sample.mp4", "Bearer worker-secret")
    assert Path(response.path) == tmp_path / "sample.mp4"

def test_gpu_container_starts_wan22_adapter_and_requires_gpu_auth():
    root = Path(__file__).resolve().parents[1]
    dockerfile = (root / "Dockerfile").read_text(encoding="utf-8")
    compose = (root / "docker-compose.gpu.yml").read_text(encoding="utf-8")
    assert 'CMD ["uvicorn", "wan22_worker:app"' in dockerfile
    assert "Wan-Video/Wan2.2.git" in dockerfile
    assert "gpus: all" in compose
    assert "RIKSDO_VIDEO_WORKER_TOKEN" in compose
    assert '127.0.0.1:' in compose



def test_default_generation_profile_is_30_seconds_720p_fast_steps():
    assert wan22.DEFAULT_DURATION_SECONDS == 30
    assert wan22.DEFAULT_SIZE == "1280*704"
    assert wan22.DEFAULT_SAMPLE_STEPS == 20


def test_default_duration_is_used_when_request_omits_options(monkeypatch, tmp_path):
    monkeypatch.setattr(wan22, "API_KEY", "worker-secret")
    monkeypatch.setattr(wan22, "wan22_paths_ready", lambda: True)
    monkeypatch.setattr(wan22, "gpu_status", lambda: {"available": True, "vram_gb": 24.0})
    monkeypatch.setattr(wan22, "OUTPUT_DIR", tmp_path)
    monkeypatch.setattr(wan22, "build_generation_command", lambda *args, **kwargs: ["python", "generate.py"])
    body = wan22.GenerateRequest(prompt="A cinematic city at sunrise")
    response = wan22.generate(body, wan22.BackgroundTasks(), "Bearer worker-secret")
    assert response["duration_seconds"] == 30
    assert response["segments_total"] == 6
