import asyncio

import pytest

from app.schemas import MediaTaskRequest
from app import zhipu_video


def test_zhipu_headers_require_server_side_key(monkeypatch):
    monkeypatch.delenv("ZHIPU_API_KEY", raising=False)
    with pytest.raises(Exception) as exc:
        zhipu_video._headers()
    assert "ZHIPU_API_KEY" in str(exc.value)


def test_zhipu_only_allows_free_flash_model(monkeypatch):
    monkeypatch.setenv("ZHIPU_API_KEY", "test-secret")
    monkeypatch.setattr(zhipu_video, "MODEL", "cogvideox-3")
    body = MediaTaskRequest(prompt="A natural cinematic waterfall")
    with pytest.raises(ValueError, match="Zero-cost policy"):
        asyncio.run(zhipu_video.create_video_task(body))


def test_zhipu_rejects_longer_unverified_durations(monkeypatch):
    monkeypatch.setenv("ZHIPU_API_KEY", "test-secret")
    monkeypatch.setattr(zhipu_video, "MODEL", "cogvideox-flash")
    body = MediaTaskRequest(prompt="A natural cinematic waterfall", options={"duration_seconds": 15})
    with pytest.raises(ValueError, match="5- or 10-second"):
        asyncio.run(zhipu_video.create_video_task(body))


def test_zhipu_rejects_image_to_video_until_supported(monkeypatch):
    monkeypatch.setenv("ZHIPU_API_KEY", "test-secret")
    monkeypatch.setattr(zhipu_video, "MODEL", "cogvideox-flash")
    body = MediaTaskRequest(prompt="Animate this", input_url="https://example.com/image.png")
    with pytest.raises(ValueError, match="text-to-video only"):
        asyncio.run(zhipu_video.create_video_task(body))
