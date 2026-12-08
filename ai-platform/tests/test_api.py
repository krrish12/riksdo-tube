from fastapi.testclient import TestClient

from app.main import create_app


class FakeEngine:
    model_id = "Qwen/Qwen3-0.6B"
    loaded = True

    def generate(self, messages, max_tokens, temperature):
        assert messages[-1]["role"] == "user"
        assert max_tokens > 0
        return "Hello from the RIKSDO test engine."


API_KEY = "test-riksdo-secret"
client = TestClient(create_app(FakeEngine(), api_key=API_KEY))
AUTH = {"Authorization": f"Bearer {API_KEY}"}


def test_health_does_not_require_model_download():
    response = client.get("/health")
    assert response.status_code == 200
    assert response.json()["service"] == "riksdo-ai"
    assert response.json()["model_loaded"] is True


def test_models_lists_only_configured_chat_model():
    response = client.get("/v1/models")
    assert response.status_code == 200
    assert response.json()["data"][0]["id"] == "Qwen/Qwen3-0.6B"


def test_chat_completion_openai_compatible_shape():
    response = client.post("/v1/chat/completions", headers=AUTH, json={
        "model": "riksdo-chat",
        "messages": [{"role": "user", "content": "Hello"}],
        "max_tokens": 32,
    })
    assert response.status_code == 200
    payload = response.json()
    assert payload["object"] == "chat.completion"
    assert payload["choices"][0]["message"]["content"].startswith("Hello from the RIKSDO")


def test_unknown_model_is_rejected():
    response = client.post("/v1/chat/completions", headers=AUTH, json={
        "model": "unknown-model",
        "messages": [{"role": "user", "content": "Hello"}],
    })
    assert response.status_code == 400


def test_empty_messages_are_rejected():
    response = client.post("/v1/chat/completions", headers=AUTH, json={"messages": []})
    assert response.status_code == 422


def test_streaming_is_explicitly_rejected():
    response = client.post("/v1/chat/completions", headers=AUTH, json={
        "messages": [{"role": "user", "content": "Hello"}],
        "stream": True,
    })
    assert response.status_code == 422


def test_capabilities_do_not_claim_video_generation_is_available_without_worker():
    payload = client.get("/capabilities").json()
    assert payload["chat"]["status"] == "available"
    assert payload["text_to_video"]["status"] == "unavailable"
    assert payload["text_to_video"]["required_worker"] == "compatible GPU worker"
    assert "not AI-generated footage" in payload["text_to_video"]["note"]


def test_chat_rejects_missing_bearer_token():
    response = client.post("/v1/chat/completions", json={
        "messages": [{"role": "user", "content": "Hello"}],
    })
    assert response.status_code == 401


def test_chat_requires_server_key_configuration():
    unconfigured = TestClient(create_app(FakeEngine(), api_key=""))
    response = unconfigured.post("/v1/chat/completions", json={
        "messages": [{"role": "user", "content": "Hello"}],
    })
    assert response.status_code == 503


def test_capabilities_report_chat_disabled_without_service_key():
    unconfigured = TestClient(create_app(FakeEngine(), api_key=""))
    payload = unconfigured.get("/capabilities").json()
    assert payload["chat"]["status"] == "disabled"


def test_chat_rejects_incorrect_bearer_token():
    response = client.post(
        "/v1/chat/completions",
        headers={"Authorization": "Bearer definitely-wrong"},
        json={"messages": [{"role": "user", "content": "Hello"}]},
    )
    assert response.status_code == 401
