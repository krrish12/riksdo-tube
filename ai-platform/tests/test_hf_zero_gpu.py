import pytest

from app.hf_zero_gpu import _public_video_url


def test_ltx_video_url_accepts_space_hosted_gradio_file():
    assert _public_video_url(
        {"url": "/gradio_api/file=tmp/generated.mp4"},
        "https://ltx-2-3.hf.space",
    ) == "https://ltx-2-3.hf.space/gradio_api/file=tmp/generated.mp4"


def test_ltx_video_url_rejects_external_hosts():
    with pytest.raises(RuntimeError, match="unexpected video URL"):
        _public_video_url(
            {"url": "https://attacker.example/video.mp4"},
            "https://ltx-2-3.hf.space",
        )


def test_ltx_video_url_rejects_missing_output():
    with pytest.raises(RuntimeError, match="no downloadable video URL"):
        _public_video_url({"path": "/tmp/private/video.mp4"}, "https://ltx-2-3.hf.space")


def test_ltx_adapter_submits_prompt_and_reads_gradio_queue(monkeypatch):
    import asyncio
    import json
    import app.hf_zero_gpu as adapter

    observed = {}

    class FakeResponse:
        def raise_for_status(self):
            return None
        def json(self):
            return {"event_id": "evt_123"}

    class FakeStream:
        async def __aenter__(self):
            return self
        async def __aexit__(self, *args):
            return False
        def raise_for_status(self):
            return None
        async def aiter_lines(self):
            yield "event: complete"
            yield "data: " + json.dumps([
                {"url": "/gradio_api/file=tmp/generated.mp4"},
                123,
            ])
            yield ""

    class FakeClient:
        def __init__(self, timeout):
            observed["timeout"] = timeout
        async def __aenter__(self):
            return self
        async def __aexit__(self, *args):
            return False
        async def post(self, url, json):
            observed["post_url"] = url
            observed["payload"] = json
            return FakeResponse()
        def stream(self, method, url, headers):
            observed["stream_url"] = url
            observed["accept"] = headers["Accept"]
            return FakeStream()

    monkeypatch.setattr(adapter.httpx, "AsyncClient", FakeClient)
    result = asyncio.run(adapter.generate_video("A red fox running through snow"))

    assert result == "https://ltx-2-3.hf.space/gradio_api/file=tmp/generated.mp4"
    assert observed["post_url"] == "https://ltx-2-3.hf.space/gradio_api/call/generate_video"
    assert observed["stream_url"].endswith("/evt_123")
    assert observed["accept"] == "text/event-stream"
    assert observed["payload"]["data"][0] is None
    assert observed["payload"]["data"][1] == "A red fox running through snow"
    assert observed["payload"]["data"][2] == 3.0
