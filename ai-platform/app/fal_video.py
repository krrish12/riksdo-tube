"""fal.ai async video adapter. Provider credentials stay server-side."""
from __future__ import annotations

import logging
import os
import re
from urllib.parse import urlparse

import httpx
from fastapi import HTTPException
from pydantic import BaseModel, ConfigDict, Field\nfrom typing import Literal

logger = logging.getLogger(__name__)
MODEL_ID = "fal-ai/wan/v2.7/text-to-video"
BASE_URL = "https://queue.fal.run"
PRICING_URL = "https://api.fal.ai/v1/models/pricing"


class FalVideoRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    prompt: str = Field(min_length=3, max_length=5000)
    duration: int = Field(default=5, ge=2, le=15)
    resolution: str = "720p"
    aspect_ratio: str = "16:9"
    cost_acknowledged: bool = False

    def validate_options(self):
        if self.resolution not in {"720p", "1080p"}:
            raise ValueError("resolution must be 720p or 1080p")
        if self.aspect_ratio not in {"16:9", "9:16", "1:1", "4:3", "3:4"}:
            raise ValueError("Unsupported aspect ratio")


def fal_key() -> str:
    key = os.getenv("FAL_KEY", "").strip()
    if not key:
        raise HTTPException(status_code=503, detail="fal.ai is not configured: add FAL_KEY to the RIKSDO AI service environment")
    return key


async def get_price() -> dict:
    key = fal_key()
    try:
        async with httpx.AsyncClient(timeout=15.0) as client:
            response = await client.get(PRICING_URL, params={"endpoint_id": MODEL_ID},
                                        headers={"Authorization": f"Key {key}"})
            response.raise_for_status()
            data = response.json()
    except httpx.HTTPStatusError as exc:
        logger.warning("fal pricing lookup failed: HTTP %s", exc.response.status_code)
        raise HTTPException(status_code=502, detail="fal.ai pricing could not be verified; generation is disabled until the price is available") from exc
    except (httpx.HTTPError, ValueError) as exc:
        raise HTTPException(status_code=503, detail="fal.ai pricing service is unreachable; generation is disabled") from exc
    prices = data.get("prices") or []
    match = next((p for p in prices if p.get("endpoint_id") == MODEL_ID), None)
    if not match or not isinstance(match.get("unit_price"), (int, float)) or match.get("unit") not in {"second", "video_second"}:
        raise HTTPException(status_code=503, detail="fal.ai returned no supported per-second price; generation is disabled")
    return {"model": MODEL_ID, "unit_price": float(match["unit_price"]), "unit": match["unit"],
            "currency": match.get("currency", "USD"), "duration_max": 15}


async def provider_status() -> dict:
    if not os.getenv("FAL_KEY", "").strip():
        return {"provider": "fal.ai", "configured": False, "ready": False,
                "message": "Add FAL_KEY to the RIKSDO AI service. No generation request has been sent."}
    price = await get_price()
    return {"provider": "fal.ai", "configured": True, "ready": True, "pricing_verified": True,
            "pricing": price, "queue_capacity": "not_checked",
            "message": "Credentials and pricing endpoint verified. Queue capacity is only known after submission."}


async def submit_video(body: FalVideoRequest) -> dict:
    if not body.cost_acknowledged:
        raise HTTPException(status_code=400, detail="Explicit cost acknowledgement is required. Call GET /v1/gpu/video/provider-status and review the price first.")
    price = await get_price()
    estimated = round(price["unit_price"] * body.duration, 6)
    key = fal_key()
    payload = {"prompt": body.prompt, "duration": body.duration, "resolution": body.resolution,
               "aspect_ratio": body.aspect_ratio, "enable_prompt_expansion": True,
               "enable_safety_checker": True}
    try:
        async with httpx.AsyncClient(timeout=45.0) as client:
            response = await client.post(f"{BASE_URL}/{MODEL_ID}", json=payload,
                                         headers={"Authorization": f"Key {key}"})
            response.raise_for_status()
            data = response.json()
    except httpx.HTTPStatusError as exc:
        status = exc.response.status_code
        safe_body = (exc.response.text or "").strip()[:400]
        logger.warning("fal video submission failed: HTTP %s body=%s", status, safe_body)
        raise HTTPException(status_code=503 if status == 429 else 502,
                            detail=f"fal.ai rejected the video request (HTTP {status}). {safe_body}") from exc
    except httpx.TimeoutException as exc:
        raise HTTPException(status_code=504, detail="fal.ai submission timed out; check provider status before retrying") from exc
    except (httpx.HTTPError, ValueError) as exc:
        raise HTTPException(status_code=502, detail="fal.ai is unreachable or returned invalid JSON") from exc
    request_id = data.get("request_id")
    if not request_id or not re.fullmatch(r"[A-Za-z0-9_-]{1,128}", str(request_id)):
        raise HTTPException(status_code=502, detail="fal.ai response did not include a valid request_id")
    return {"job_id": str(request_id), "provider": "fal.ai", "model": MODEL_ID,
            "status": "queued" if data.get("status") == "IN_QUEUE" else "processing",
            "queue_position": data.get("queue_position"), "estimated_cost_usd": estimated,
            "currency": price["currency"], "status_url": data.get("status_url"),
            "result_url": data.get("response_url")}


async def get_video_job(video_id: str) -> dict:
    if not re.fullmatch(r"[A-Za-z0-9_-]{1,128}", video_id or ""):
        raise HTTPException(status_code=400, detail="Invalid fal.ai request ID")
    key = fal_key()
    base = f"{BASE_URL}/fal-ai/wan/v2.7/requests/{video_id}"
    try:
        async with httpx.AsyncClient(timeout=25.0) as client:
            status_response = await client.get(f"{base}/status", headers={"Authorization": f"Key {key}"})
            status_response.raise_for_status()
            status_data = status_response.json()
            state = status_data.get("status", "UNKNOWN")
            if state != "COMPLETED":
                return {"job_id": video_id, "provider": "fal.ai",
                        "status": {"IN_QUEUE": "queued", "IN_PROGRESS": "processing"}.get(state, "unknown"),
                        "queue_position": status_data.get("queue_position")}
            result_response = await client.get(base, headers={"Authorization": f"Key {key}"})
            result_response.raise_for_status()
            result = result_response.json()
    except httpx.HTTPStatusError as exc:
        if exc.response.status_code == 404:
            raise HTTPException(status_code=404, detail="fal.ai video job not found") from exc
        raise HTTPException(status_code=502, detail="fal.ai could not return job status or result") from exc
    except httpx.TimeoutException as exc:
        raise HTTPException(status_code=504, detail="fal.ai status request timed out") from exc
    except (httpx.HTTPError, ValueError) as exc:
        raise HTTPException(status_code=502, detail="fal.ai is unreachable or returned invalid JSON") from exc
    video = result.get("video") or {}
    url = video.get("url")
    parsed = urlparse(str(url or ""))
    if not url or parsed.scheme != "https" or not parsed.hostname:
        raise HTTPException(status_code=502, detail="fal.ai completed without a valid HTTPS video URL")
    return {"job_id": video_id, "provider": "fal.ai", "model": MODEL_ID, "status": "completed",
            "video_url": url, "actual_prompt": result.get("actual_prompt"),
            "video": {k: video.get(k) for k in ("content_type", "file_name", "file_size", "width", "height", "fps", "duration") if video.get(k) is not None}}
