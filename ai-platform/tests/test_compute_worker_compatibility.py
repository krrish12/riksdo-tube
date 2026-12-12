import asyncio
import sys

import httpx
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "compute-worker"))
import worker
from worker import compatible_runner_health, capabilities_for_runner, build_generation_request, process_claimed_job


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


def test_generation_request_forces_supported_modality():
    request = build_generation_request({
        "modality": "text_to_video",
        "payload": {"prompt": "A cinematic mountain sunrise", "modality": "image_to_video"},
    })
    assert request["modality"] == "text_to_video"
    assert request["prompt"] == "A cinematic mountain sunrise"


def test_generation_request_rejects_unsupported_modality():
    try:
        build_generation_request({"modality": "image_to_video", "payload": {"prompt": "A scene"}})
    except ValueError as exc:
        assert "text_to_video" in str(exc)
    else:
        raise AssertionError("Unsupported modality should be rejected")


def test_generation_request_rejects_non_object_payload():
    try:
        build_generation_request({"modality": "text_to_video", "payload": ["not", "an", "object"]})
    except ValueError as exc:
        assert "JSON object" in str(exc)
    else:
        raise AssertionError("Non-object payload should be rejected")


def test_worker_advertises_capabilities_only_for_verified_runner():
    assert capabilities_for_runner(["text_to_video"], healthy()) == ["text_to_video"]
    assert capabilities_for_runner(["text_to_video"], healthy(cuda_available=False)) == []


def test_worker_does_not_advertise_unimplemented_capabilities():
    assert capabilities_for_runner(["text_to_video", "image_to_video"], healthy()) == ["text_to_video"]
    assert capabilities_for_runner(["image_to_video"], healthy()) == []



def test_process_claimed_job_generates_uploads_and_completes(monkeypatch):
    video_bytes = bytes([0, 0, 0, 24]) + b"ftypisom" + (b"x" * 256)
    requests = []
    completions = []

    async def fake_manager_post(path, payload):
        completions.append((path, payload))
        return {"status": "completed"}

    monkeypatch.setattr(worker, "MODEL_RUNNER_URL", "http://runner")
    monkeypatch.setattr(worker, "MANAGER_URL", "http://manager")
    monkeypatch.setattr(worker, "WORKER_ID", "worker-test")
    monkeypatch.setattr(worker, "WORKER_TOKEN", "test-token")
    monkeypatch.setattr(worker, "manager_post", fake_manager_post)

    def handler(request):
        requests.append(request)
        if request.method == "POST" and request.url.path == "/v1/generate":
            return httpx.Response(200, json={
                "video_url": "/v1/videos/job-123",
                "file_name": "generated.mp4",
                "duration_seconds": 5,
            })
        if request.method == "GET" and request.url.path == "/v1/videos/job-123":
            return httpx.Response(200, content=video_bytes)
        if request.method == "POST" and request.url.path.endswith("/artifact"):
            assert request.headers["authorization"] == "Bearer test-token"
            assert b"generated.mp4" in request.content
            assert video_bytes in request.content
            return httpx.Response(200, json={"artifact_url": "/videos/job-123.mp4", "size_bytes": len(video_bytes)})
        return httpx.Response(404)

    async def scenario():
        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as http:
            return await process_claimed_job({
                "job_id": "job-123",
                "modality": "text_to_video",
                "payload": {"prompt": "A test scene"},
            }, http)

    result = asyncio.run(scenario())
    assert result["artifact_url"] == "/videos/job-123.mp4"
    assert len(completions) == 1
    assert completions[0][0].endswith("/jobs/job-123/complete")
    assert completions[0][1]["result"]["size_bytes"] == len(video_bytes)
    assert [request.method for request in requests] == ["POST", "GET", "POST"]


def test_process_claimed_job_rejects_invalid_video_route(monkeypatch):
    monkeypatch.setattr(worker, "MODEL_RUNNER_URL", "http://runner")

    def handler(request):
        return httpx.Response(200, json={"video_url": "https://untrusted.example/video.mp4"})

    async def scenario():
        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as http:
            try:
                await process_claimed_job({
                    "job_id": "job-456",
                    "modality": "text_to_video",
                    "payload": {"prompt": "A test scene"},
                }, http)
            except RuntimeError as exc:
                assert "invalid video URL" in str(exc)
            else:
                raise AssertionError("An external video URL must be rejected")

    asyncio.run(scenario())


def test_process_claimed_job_rejects_tiny_artifact(monkeypatch):
    monkeypatch.setattr(worker, "MODEL_RUNNER_URL", "http://runner")

    def handler(request):
        if request.method == "POST":
            return httpx.Response(200, json={"video_url": "/v1/videos/job-789"})
        return httpx.Response(200, content=b"too-small")

    async def scenario():
        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as http:
            try:
                await process_claimed_job({
                    "job_id": "job-789",
                    "modality": "text_to_video",
                    "payload": {"prompt": "A test scene"},
                }, http)
            except RuntimeError as exc:
                assert "empty or invalid MP4" in str(exc)
            else:
                raise AssertionError("A tiny artifact must not be uploaded")

    asyncio.run(scenario())



def test_process_claimed_job_rejects_non_mp4_container(monkeypatch):
    monkeypatch.setattr(worker, "MODEL_RUNNER_URL", "http://runner")

    def handler(request):
        if request.method == "POST":
            return httpx.Response(200, json={"video_url": "/v1/videos/job-bad"})
        return httpx.Response(200, content=b"not-an-mp4" + (b"x" * 256))

    async def scenario():
        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as http:
            try:
                await process_claimed_job({
                    "job_id": "job-bad",
                    "modality": "text_to_video",
                    "payload": {"prompt": "A test scene"},
                }, http)
            except RuntimeError as exc:
                assert "not a valid MP4 container" in str(exc)
            else:
                raise AssertionError("A non-MP4 artifact must not be uploaded")

    asyncio.run(scenario())


def test_process_claimed_job_rejects_unsafe_local_video_routes(monkeypatch):
    monkeypatch.setattr(worker, "MODEL_RUNNER_URL", "http://runner")
    unsafe_routes = [
        "/v1/videos/../secret",
        "/v1/videos/job-123?redirect=https://evil.example",
        "/v1/videos/%2e%2e%2fsecret",
        "/v1/videos/job-123/extra",
    ]

    for route in unsafe_routes:
        def handler(request, route=route):
            return httpx.Response(200, json={"video_url": route})

        async def scenario():
            async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as http:
                try:
                    await process_claimed_job({
                        "job_id": "job-safe",
                        "modality": "text_to_video",
                        "payload": {"prompt": "A test scene"},
                    }, http)
                except RuntimeError as exc:
                    assert "invalid video URL" in str(exc)
                else:
                    raise AssertionError(f"Unsafe runner route was accepted: {route}")

        asyncio.run(scenario())
