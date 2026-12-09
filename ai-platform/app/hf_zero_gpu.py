"""Adapter for the public Lightricks LTX-2.3 Gradio ZeroGPU Space.

This uses the Space's real diffusion pipeline. It is a best-effort free demo
integration, not a dedicated or guaranteed production inference service.
"""
from __future__ import annotations

import json
import os
import uuid
from urllib.parse import urljoin, urlparse

import httpx

DEFAULT_SPACE_URL = "https://ltx-2-3.hf.space"
DEFAULT_API_NAME = "/generate_video"


def space_url() -> str:
    return os.getenv("RIKSDO_HF_VIDEO_SPACE_URL", DEFAULT_SPACE_URL).strip().rstrip("/")


def enabled() -> bool:
    return os.getenv("RIKSDO_HF_VIDEO_ENABLED", "true").strip().lower() in {"1", "true", "yes", "on"}


def _public_video_url(value: object, base_url: str) -> str:
    """Extract only a public URL served by the configured Hugging Face Space."""
    candidate = None
    if isinstance(value, dict):
        candidate = value.get("url")
        if not candidate and isinstance(value.get("path"), str) and value["path"].startswith("/gradio_api/file="):
            candidate = value["path"]
    elif isinstance(value, str) and value.startswith("/gradio_api/file="):
        candidate = value

    if not isinstance(candidate, str) or not candidate:
        raise RuntimeError("LTX-2.3 returned no downloadable video URL")
    absolute = urljoin(base_url + "/", candidate)
    parsed = urlparse(absolute)
    expected = urlparse(base_url)
    if parsed.scheme != "https" or parsed.hostname != expected.hostname or not parsed.path.startswith("/gradio_api/file="):
        raise RuntimeError("LTX-2.3 returned an unexpected video URL")
    return absolute


async def check_space(timeout: float = 8.0) -> bool:
    """Check the live Gradio app config, not just its Hugging Face landing page."""
    try:
        async with httpx.AsyncClient(timeout=timeout) as client:
            response = await client.get(f"{space_url()}/config")
            return response.is_success
    except httpx.HTTPError:
        return False


async def generate_video(prompt: str, timeout: float = 900.0) -> str:
    """Submit a text-only LTX-2.3 job to Gradio's queue and return its hosted MP4 URL."""
    base = space_url()
    api_name = os.getenv("RIKSDO_HF_VIDEO_API_NAME", DEFAULT_API_NAME).strip()
    if not api_name.startswith("/"):
        api_name = "/" + api_name
    payload = {
        "data": [
            None,                 # optional image input
            prompt,
            3.0,                  # short clip to fit the public ZeroGPU lease
            False,                # prompt enhancement
            42,                   # seed (randomize_seed is enabled below)
            True,
            512,                  # low-resolution preset
            768,
        ]
    }
    limits = httpx.Timeout(timeout, connect=20.0)
    async with httpx.AsyncClient(timeout=limits) as client:
        submitted = await client.post(f"{base}/gradio_api/call{api_name}", json=payload)
        submitted.raise_for_status()
        event_id = submitted.json().get("event_id")
        if not isinstance(event_id, str) or not event_id:
            raise RuntimeError("LTX-2.3 did not return a Gradio event ID")

        event_name = None
        data_lines: list[str] = []
        async with client.stream("GET", f"{base}/gradio_api/call{api_name}/{event_id}", headers={"Accept": "text/event-stream"}) as stream:
            stream.raise_for_status()
            async for line in stream.aiter_lines():
                if line.startswith("event:"):
                    event_name = line[6:].strip()
                elif line.startswith("data:"):
                    data_lines.append(line[5:].strip())
                elif not line.strip() and event_name:
                    raw_data = "\n".join(data_lines)
                    if event_name == "complete":
                        try:
                            outputs = json.loads(raw_data)
                        except json.JSONDecodeError as exc:
                            raise RuntimeError("LTX-2.3 returned invalid completion data") from exc
                        if not isinstance(outputs, list) or not outputs:
                            raise RuntimeError("LTX-2.3 returned an empty result")
                        return _public_video_url(outputs[0], base)
                    if event_name == "error":
                        raise RuntimeError(f"LTX-2.3 inference failed: {raw_data[:500]}")
                    event_name = None
                    data_lines = []
    raise RuntimeError("LTX-2.3 queue closed before returning a completed video")
