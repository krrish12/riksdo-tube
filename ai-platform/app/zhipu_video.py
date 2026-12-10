"""Zhipu BigModel CogVideoX-Flash asynchronous video API adapter.

Only this explicitly selected model is used; no paid fallback is attempted.
"""
from __future__ import annotations

import os
import re
import httpx
from fastapi import HTTPException

BASE_URL = "https://open.bigmodel.cn/api/paas/v4"
MODEL = os.getenv("RIKSDO_ZHIPU_VIDEO_MODEL", "cogvideox-flash")


def _headers() -> dict[str, str]:
    key = os.getenv("ZHIPU_API_KEY", "").strip()
    if not key:
        raise HTTPException(status_code=503, detail="Zhipu video is not configured. Set ZHIPU_API_KEY in the server environment.")
    return {"Authorization": f"Bearer {key}", "Content-Type": "application/json"}


async def create_video_task(body) -> dict:
    if MODEL != "cogvideox-flash":
        raise ValueError("Zero-cost policy only permits the cogvideox-flash model.")
    prompt = (body.prompt or "").strip()
    if not prompt or len(prompt) > 512:
        raise ValueError("CogVideoX-Flash requires a prompt of 1–512 characters.")
    if body.input_url:
        raise ValueError("This provider integration currently supports text-to-video only.")
    options = body.options or {}
    duration = int(body.duration_seconds or options.get("duration_seconds", options.get("duration", 5)))
    if duration not in (5, 10):
        raise ValueError("CogVideoX-Flash integration supports 5- or 10-second clips.")
    payload = {
        "model": MODEL,
        "prompt": prompt,
        "duration": duration,
        "quality": "quality",
        "with_audio": bool(body.with_audio or options.get("with_audio", False)),
    }
    size = body.size or options.get("size")
    if size in ("1920x1080", "1280x720", "720x1280"):
        payload["size"] = size
    async with httpx.AsyncClient(timeout=60.0) as client:
        response = await client.post(f"{BASE_URL}/videos/generations", json=payload, headers=_headers())
        response.raise_for_status()
        data = response.json()
    task_id = data.get("id")
    if not isinstance(task_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,128}", task_id):
        raise httpx.HTTPError("Zhipu returned an invalid video task identifier")
    return {"job_id": f"zai_{task_id}", "status": "processing", "provider": "zhipu", "model": MODEL}


async def _result(task_id: str) -> dict:
    if not re.fullmatch(r"[A-Za-z0-9_-]{1,128}", task_id):
        raise HTTPException(status_code=400, detail="Invalid provider task ID")
    async with httpx.AsyncClient(timeout=30.0) as client:
        response = await client.get(f"{BASE_URL}/async-result/{task_id}", headers=_headers())
        response.raise_for_status()
        return response.json()


async def get_video_task(task_id: str) -> dict:
    data = await _result(task_id)
    status = str(data.get("task_status", "")).upper()
    if status == "SUCCESS" or data.get("video_result"):
        videos = data.get("video_result") or []
        if not videos or not isinstance(videos[0].get("url"), str):
            raise HTTPException(status_code=502, detail="Provider marked the job successful but returned no video URL.")
        return {"job_id": f"zai_{task_id}", "status": "completed", "video_url": f"/v1/media/text_to_video/provider-outputs/zai_{task_id}"}
    if status == "FAIL" or data.get("error"):
        raise HTTPException(status_code=502, detail="Provider video generation failed.")
    return {"job_id": f"zai_{task_id}", "status": "processing"}


async def fetch_video_result(task_id: str) -> str:
    data = await _result(task_id)
    videos = data.get("video_result") or []
    if str(data.get("task_status", "")).upper() != "SUCCESS" or not videos:
        raise HTTPException(status_code=409, detail="Video generation is not complete.")
    url = videos[0].get("url")
    if not isinstance(url, str) or not url.startswith("https://"):
        raise HTTPException(status_code=502, detail="Provider returned an invalid video URL.")
    return url
