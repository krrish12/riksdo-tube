from fastapi.testclient import TestClient

from app.main import create_app


class FakeEngine:
    model_id = "Qwen/Qwen3-0.6B"
    loaded = True
    def generate(self, messages, max_tokens, temperature):
        return "ok"


API_KEY = "test-open-weights-key"
client = TestClient(create_app(FakeEngine(), api_key=API_KEY))
AUTH = {"Authorization": f"Bearer {API_KEY}"}


def test_catalog_lists_only_open_weight_video_candidates():
    response = client.get("/v1/open-weights/models", headers=AUTH)
    assert response.status_code == 200
    payload = response.json()
    assert payload["inference"] == "self_hosted_only"
    assert {item["id"] for item in payload["data"]} == {
        "wan21-t2v-1.3b", "wan22-ti2v-5b"
    }
    assert all(item["license"] == "Apache-2.0" for item in payload["data"])


def test_catalog_requires_authentication():
    assert client.get("/v1/open-weights/models").status_code == 401


def test_selector_picks_lightest_model_that_fits_t4_class_memory():
    response = client.post(
        "/v1/open-weights/select", headers=AUTH,
        json={"available_vram_gib": 15.0},
    )
    assert response.status_code == 200
    payload = response.json()
    assert payload["status"] == "selected"
    assert payload["selected"]["id"] == "wan21-t2v-1.3b"
    assert payload["validation_required"] is True


def test_selector_does_not_claim_a_model_fits_when_vram_is_too_low():
    response = client.post(
        "/v1/open-weights/select", headers=AUTH,
        json={"available_vram_gib": 4.0},
    )
    assert response.status_code == 200
    assert response.json()["selected"] is None
    assert response.json()["status"] == "no_compatible_model"


def test_selector_rejects_unknown_model():
    response = client.post(
        "/v1/open-weights/select", headers=AUTH,
        json={"available_vram_gib": 16, "preferred_model": "made-up-model"},
    )
    assert response.status_code == 422


def test_validation_does_not_claim_ready_without_worker(monkeypatch):
    monkeypatch.delenv("RIKSDO_VIDEO_WORKER_URL", raising=False)
    response = client.post(
        "/v1/open-weights/validate", headers=AUTH,
        json={"model_id": "wan21-t2v-1.3b"},
    )
    assert response.status_code == 200
    assert response.json()["valid"] is False
    assert response.json()["status"] == "worker_not_configured"


def test_validation_requires_exact_model_gpu_and_capability(monkeypatch):
    class HealthyResponse:
        is_success = True
        status_code = 200
        def json(self):
            return {
                "status": "ready",
                "model": "Wan-AI/Wan2.1-T2V-1.3B-Diffusers",
                "cuda_available": True,
                "gpu_vram_gib": 15.0,
                "capabilities": ["text_to_video"],
            }

    class FakeAsyncClient:
        def __init__(self, *args, **kwargs):
            pass
        async def __aenter__(self):
            return self
        async def __aexit__(self, *args):
            return False
        async def get(self, *args, **kwargs):
            assert args[0] == "http://local-video-worker/health"
            return HealthyResponse()

    monkeypatch.setenv("RIKSDO_VIDEO_WORKER_URL", "http://local-video-worker")
    monkeypatch.setattr("app.main.httpx.AsyncClient", FakeAsyncClient)
    response = client.post(
        "/v1/open-weights/validate", headers=AUTH,
        json={"model_id": "wan21-t2v-1.3b"},
    )
    assert response.status_code == 200
    assert response.json()["valid"] is True
    assert response.json()["status"] == "validated"


def test_validation_rejects_wrong_loaded_model(monkeypatch):
    from app.open_weights import validate_worker

    result = validate_worker("wan21-t2v-1.3b", {
        "status": "ready",
        "model": "Wan-AI/Wan2.2-TI2V-5B-Diffusers",
        "cuda_available": True,
        "gpu_vram_gib": 24,
        "capabilities": ["text_to_video"],
    })
    assert result["valid"] is False
    assert result["checks"]["model_loaded"] is False
