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
