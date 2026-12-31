"""Text-only video orchestration using public Hugging Face Gradio Spaces.

The gateway has no GPU. FLUX creates a still image, then Wan animates it.
All inference runs on the remote Spaces; HF_TOKEN stays server-side.
"""
from __future__ import annotations

import os
import shutil
import threading
import uuid
from pathlib import Path
from typing import Any

from gradio_client import Client, handle_file

FLUX_SPACE = os.getenv("RIKSDO_FLUX_SPACE", "black-forest-labs/FLUX.1-schnell")
WAN_SPACE = os.getenv("RIKSDO_WAN_SPACE", "ysharma/wan2-1-fast")
OUTPUT_DIR = Path(os.getenv("RIKSDO_HF_VIDEO_OUTPUT_DIR", "/tmp/riksdo-hf-videos"))
HF_TOKEN_ENV = "HF_TOKEN"

_jobs: dict[str, dict[str, Any]] = {}
_jobs_lock = threading.Lock()
_generation_lock = threading.Lock()


def is_configured() -> bool:
    return bool(os.getenv(HF_TOKEN_ENV, "").strip())


def _update(job_id: str, **values: Any) -> None:
    with _jobs_lock:
        if job_id in _jobs:
            _jobs[job_id].update(values)


def submit_text_to_video(prompt: str, background_tasks: Any, options: dict[str, Any] | None = None) -> dict[str, Any]:
    if not is_configured():
        raise RuntimeError("HF_TOKEN is not configured on the RIKSDO Render service.")
    if not prompt or not prompt.strip():
        raise ValueError("A text prompt is required.")
    job_id = uuid.uuid4().hex
    with _jobs_lock:
        _jobs[job_id] = {
            "job_id": job_id,
            "status": "queued",
            "progress": 0,
            "stage": "Waiting for Hugging Face GPU queue",
            "model": "FLUX.1-schnell + Wan2.1 Fast",
        }
    background_tasks.add_task(_run_job, job_id, prompt.strip(), options or {})
    return dict(_jobs[job_id])


def _result_file(result: Any) -> str:
    value = result[0] if isinstance(result, (tuple, list)) and result else result
    if isinstance(value, dict):
        value = value.get("path") or value.get("url") or value.get("name")
    if not isinstance(value, str) or not value:
        raise RuntimeError("Hugging Face Space returned no output file.")
    return value


def _run_job(job_id: str, prompt: str, options: dict[str, Any]) -> None:
    token = os.getenv(HF_TOKEN_ENV, "").strip()
    work_dir = OUTPUT_DIR / f"{job_id}-work"
    final_file = OUTPUT_DIR / f"{job_id}.mp4"
    try:
        if not token:
            raise RuntimeError("HF_TOKEN is missing from the Render service environment.")
        with _generation_lock:
            _update(job_id, status="processing", progress=5, stage="Connecting to FLUX image generator")
            work_dir.mkdir(parents=True, exist_ok=True)
            flux_download_dir = work_dir / "flux-downloads"
            wan_download_dir = work_dir / "wan-downloads"
            flux_download_dir.mkdir(parents=True, exist_ok=True)
            wan_download_dir.mkdir(parents=True, exist_ok=True)
            flux_client = Client(
                FLUX_SPACE,
                hf_token=token,
                verbose=False,
                download_files=str(flux_download_dir),
            )
            _update(job_id, progress=15, stage="Generating an image from your prompt")
            image_result = flux_client.predict(
                prompt,
                0,
                True,
                1024,
                576,
                4,
                api_name="/infer",
            )
            image_path = _result_file(image_result)
            if not Path(image_path).is_file():
                raise RuntimeError("FLUX completed but its generated image could not be downloaded.")
            _update(job_id, progress=45, stage="Image created; submitting it to Wan2.1")
            wan_client = Client(
                WAN_SPACE,
                hf_token=token,
                verbose=False,
                download_files=str(wan_download_dir),
            )
            video_result = wan_client.predict(
                handle_file(image_path),
                prompt,
                384,
                672,
                "blurry, distorted, low quality, flicker, watermark, text",
                2,
                1,
                4,
                42,
                True,
                api_name="/generate-video",
            )
            video_path = _result_file(video_result)
            source = Path(video_path)
            if not source.is_file() or source.stat().st_size == 0:
                raise RuntimeError("Wan2.1 did not return a downloadable MP4.")
            OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(source, final_file)
            _update(
                job_id,
                status="completed",
                progress=100,
                stage="Video ready",
                video_url=f"/outputs/{job_id}.mp4",
                output_filename=f"{job_id}.mp4",
                duration_seconds=3,
                duration_note="This public Wan Space currently generates a short clip of about 3 seconds.",
            )
    except Exception as exc:
        message = str(exc).strip() or exc.__class__.__name__
        _update(job_id, status="failed", progress=100, stage="Generation failed", error=message[:1200])
    finally:
        shutil.rmtree(work_dir, ignore_errors=True)


def get_job(job_id: str) -> dict[str, Any] | None:
    with _jobs_lock:
        item = _jobs.get(job_id)
        return dict(item) if item else None


def get_output(filename: str) -> Path | None:
    if not filename.endswith(".mp4") or "/" in filename or "\\\\" in filename:
        return None
    path = OUTPUT_DIR / filename
    return path if path.is_file() else None
