"""Server-side adapter for asynchronous Agnes Video 2.5 generation.

The provider API key is read only from AGNES_API_KEY and is never returned to clients.
"""
from __future__ import annotations

import logging
import os
from urllib.parse import urlparse

import httpx
from fastapi import HTTPException
from pydantic import BaseModel, ConfigDict, Field, model_validator


logger = logging.getLogger(__name__)

DEFAULT_BASE_URL = "https://apihub.agnes-ai.com"
ALLOWED_MODELS = {"agnes-video-2.5-flash", "agnes-video-2.5"}
ALLOWED_RATIOS = {"16:9", "9:16", "1:1", "4:3", "3:4", "21:9"}


class CloudVideoRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    prompt: str = Field(min_length=3, max_length=2000)
    model: str = "agnes-video-2.5-flash"
    seconds: int = Field(default=5, ge=4, le=12)
    aspect_ratio: str = "16:9"
    image_url: str | None = Field(default=None, max_length=2048)

    @model_validator(mode="after")
    def validate_options(self):
        if self.model not in ALLOWED_MODELS:
            raise ValueError("Unsupported video model")
        if self.aspect_ratio not in ALLOWED_RATIOS:
            raise ValueError("Unsupported aspect_ratio")
        if self.model == "agnes-video-2.5-flash" and self.image_url and not self.image_url.startswith("https://"):
            raise ValueError("image_url must be HTTPS")
        if self.image_url:
            parsed = urlparse(self.image_url)
            if parsed.scheme != "https" or not parsed.hostname or parsed.username or parsed.password:
                raise ValueError("image_url must be a valid HTTPS URL without credentials")
        return self


def provider_config() -> tuple[str, str]:
    token = os.getenv("AGNES_API_KEY", "").strip()
    base_url = (os.getenv("AGNES_BASE_URL") or os.getenv("AGNES_API_BASE") or DEFAULT_BASE_URL).strip().rstrip("/")
    if not token:
        raise HTTPException(status_code=503, detail="Cloud video provider is not configured: set AGNES_API_KEY on the server")
    parsed = urlparse(base_url)
    if parsed.scheme != "https" or not parsed.hostname:
        raise HTTPException(status_code=503, detail="AGNES_BASE_URL must be an HTTPS URL")
    return token, base_url


def normalized_status(payload: dict) -> dict:
    status = str(payload.get("status", "unknown")).lower()
    video_url = payload.get("url") or payload.get("video_url")
    if video_url:
        parsed = urlparse(str(video_url))
        if parsed.scheme != "https" or not parsed.hostname:
            video_url = None
    return {
        "job_id": payload.get("video_id") or payload.get("id"),
        "provider": "agnes",
        "model": payload.get("model"),
        "status": {"in_progress": "processing", "processing": "processing", "queued": "queued", "completed": "completed", "failed": "failed"}.get(status, status),
        "progress": payload.get("progress"),
        "video_url": video_url,
        "error": payload.get("error"),
    }


async def submit_video(body: CloudVideoRequest) -> dict:
    token, base_url = provider_config()
    payload = {
        "model": body.model,
        "prompt": body.prompt,
        "mode": "img2video" if body.image_url else "text",
        "seconds": str(body.seconds),
        "size": "720P" if body.model == "agnes-video-2.5-flash" else "1080P",
        "aspect_ratio": body.aspect_ratio,
        "n": 1,
    }
    if body.image_url:
        payload["first_frame"] = body.image_url
    try:
        async with httpx.AsyncClient(timeout=45.0) as client:
            response = await client.post(
                f"{base_url}/v1/videos",
                json=payload,
                headers={"Authorization": f"Bearer {token}"},
            )
            response.raise_for_status()
            result = response.json()
    except httpx.TimeoutException as exc:
        raise HTTPException(status_code=504, detail="Cloud video provider submission timed out") from exc
    except httpx.HTTPStatusError as exc:
        status = exc.response.status_code
        # Provider error bodies are useful for diagnosing quota/account/queue failures.
        # Keep them short and never log request headers or credentials.
        provider_body = (exc.response.text or "").strip().replace("\\n", " ")[:600]
        logger.warning("Agnes video submission failed: upstream_status=%s body=%s", status, provider_body or "<empty>")
        detail = f"Agnes video provider returned HTTP {status}"
        if status in (401, 403):
            detail += "; verify the provider API key and account permissions"
        elif status == 429:
            detail += "; provider rate limit or quota may have been reached"
        elif status == 503:
            detail += "; provider service or generation queue is unavailable"
        if provider_body:
            detail += f"; provider_detail: {provider_body}"
        mapped_status = 503 if status == 503 else (429 if status == 429 else 502)
        raise HTTPException(status_code=mapped_status, detail=detail) from exc
    except (httpx.HTTPError, ValueError) as exc:
        raise HTTPException(status_code=502, detail="Cloud video provider is unreachable or returned invalid JSON") from exc

    job_id = result.get("video_id") or result.get("id")
    if not job_id:
        raise HTTPException(status_code=502, detail="Cloud video provider response did not include a video_id")
    normalized = normalized_status(result)
    normalized["job_id"] = str(job_id)
    normalized["model"] = result.get("model") or body.model
    return normalized


async def get_video_job(video_id: str, model: str = "agnes-video-2.5-flash") -> dict:
    if not video_id or len(video_id) > 200 or not all(c.isalnum() or c in "_-" for c in video_id):
        raise HTTPException(status_code=400, detail="Invalid provider video ID")
    if model not in ALLOWED_MODELS:
        raise HTTPException(status_code=400, detail="Unsupported video model")
    token, base_url = provider_config()
    try:
        async with httpx.AsyncClient(timeout=30.0) as client:
            response = await client.get(
                f"{base_url}/agnesapi",
                params={"video_id": video_id, "model_name": model},
                headers={"Authorization": f"Bearer {token}"},
            )
            response.raise_for_status()
            result = response.json()
    except httpx.TimeoutException as exc:
        raise HTTPException(status_code=504, detail="Cloud video provider status request timed out") from exc
    except httpx.HTTPStatusError as exc:
        if exc.response.status_code == 404:
            raise HTTPException(status_code=404, detail="Cloud video job not found") from exc
        raise HTTPException(status_code=502, detail="Cloud video provider could not return job status") from exc
    except (httpx.HTTPError, ValueError) as exc:
        raise HTTPException(status_code=502, detail="Cloud video provider is unreachable or returned invalid JSON") from exc
    normalized = normalized_status(result)
    normalized["job_id"] = video_id
    normalized["model"] = result.get("model") or model
    return normalized
