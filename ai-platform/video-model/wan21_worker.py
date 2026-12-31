"""RIKSDO low-memory Wan2.1 text-to-video worker.

Loads the 1.3B pipeline once per worker process, generates six 5-second
480p segments, then upscales/joins them into a 30-second 720p MP4.
No hosted inference API is called. 720p is an upscale, not native 720p detail.
"""
from __future__ import annotations

import os
import shutil
import subprocess
import threading
import uuid
from pathlib import Path
from typing import Any

from fastapi import BackgroundTasks, FastAPI, Header, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

app = FastAPI(title="RIKSDO Wan2.1 Low-Memory Video Worker", version="1.0.0")

WAN21_REPO_DIR = Path(os.getenv("WAN21_REPO_DIR", "/opt/Wan2.1"))
WAN21_CHECKPOINT_DIR = Path(os.getenv("WAN21_CHECKPOINT_DIR", "/models/Wan2.1-T2V-1.3B"))
OUTPUT_DIR = Path(os.getenv("RIKSDO_VIDEO_OUTPUT_DIR", "/data/riksdo-video"))
API_KEY = os.getenv("RIKSDO_VIDEO_WORKER_TOKEN", "")
MIN_VRAM_GIB = float(os.getenv("WAN21_MIN_VRAM_GIB", "12"))
DEFAULT_DURATION_SECONDS = int(os.getenv("WAN21_DEFAULT_DURATION_SECONDS", "30"))
DEFAULT_SAMPLE_STEPS = int(os.getenv("WAN21_DEFAULT_SAMPLE_STEPS", "20"))
GENERATION_TIMEOUT_SECONDS = int(os.getenv("WAN21_GENERATION_TIMEOUT_SECONDS", "3600"))

jobs: dict[str, dict[str, Any]] = {}
jobs_lock = threading.Lock()
generation_lock = threading.Lock()
pipeline_lock = threading.Lock()
pipeline = None
pipeline_config = None


class GenerateRequest(BaseModel):
    modality: str = "text_to_video"
    prompt: str = Field(min_length=3, max_length=2000)
    language: str = "en"
    input_url: str | None = None
    options: dict[str, Any] = Field(default_factory=dict)


def authorize(authorization: str | None) -> None:
    if not API_KEY:
        raise HTTPException(status_code=503, detail="Worker authentication is disabled until RIKSDO_VIDEO_WORKER_TOKEN is configured")
    if authorization != f"Bearer {API_KEY}":
        raise HTTPException(status_code=401, detail="Invalid worker token")


def checkpoint_weights_ready() -> bool:
    if not WAN21_CHECKPOINT_DIR.is_dir():
        return False
    suffixes = {".safetensors", ".pth", ".pt", ".bin"}
    return any(p.is_file() and p.suffix.lower() in suffixes for p in WAN21_CHECKPOINT_DIR.rglob("*"))


def source_ready() -> bool:
    return (WAN21_REPO_DIR / "generate.py").is_file() and (WAN21_REPO_DIR / "wan").is_dir()


def gpu_status() -> dict[str, Any]:
    try:
        import torch
        if not torch.cuda.is_available():
            return {"available": False, "name": None, "vram_gib": 0.0}
        props = torch.cuda.get_device_properties(0)
        return {
            "available": True,
            "name": props.name,
            "vram_gib": round(props.total_memory / (1024 ** 3), 2),
        }
    except Exception as exc:
        return {"available": False, "name": None, "vram_gib": 0.0, "error": str(exc)[:160]}


def validate_duration_seconds(value: Any) -> int:
    if isinstance(value, bool):
        raise ValueError("duration_seconds must be 5 to 30 in five-second increments")
    if isinstance(value, float) and not value.is_integer():
        raise ValueError("duration_seconds must be a whole number")
    if isinstance(value, str) and not value.strip().isdigit():
        raise ValueError("duration_seconds must be a whole number")
    try:
        duration = int(value)
    except (TypeError, ValueError) as exc:
        raise ValueError("duration_seconds must be 5 to 30 in five-second increments") from exc
    if duration < 5 or duration > 30 or duration % 5:
        raise ValueError("duration_seconds must be 5 to 30 in five-second increments")
    return duration


def get_pipeline():
    """Load Wan2.1 weights once and reuse the pipeline across all segments."""
    global pipeline, pipeline_config
    with pipeline_lock:
        if pipeline is not None:
            return pipeline, pipeline_config
        if not source_ready() or not checkpoint_weights_ready():
            raise RuntimeError("Wan2.1 source or pretrained checkpoint is missing")
        gpu = gpu_status()
        if not gpu["available"] or gpu["vram_gib"] < MIN_VRAM_GIB:
            raise RuntimeError(
                f"Wan2.1-T2V-1.3B requires at least {MIN_VRAM_GIB:g} GiB CUDA VRAM for this profile; "
                f"detected {gpu['vram_gib']} GiB."
            )
        import sys
        sys.path.insert(0, str(WAN21_REPO_DIR))
        import wan
        from wan.configs import WAN_CONFIGS
        cfg = WAN_CONFIGS["t2v-1.3B"]
        active = wan.WanT2V(
            config=cfg,
            checkpoint_dir=str(WAN21_CHECKPOINT_DIR),
            device_id=0,
            rank=0,
            t5_fsdp=False,
            dit_fsdp=False,
            use_usp=False,
            t5_cpu=True,
        )
        pipeline = active
        pipeline_config = cfg
        return pipeline, pipeline_config


def generate_segment(active, cfg, prompt: str, output_file: Path, seed: int, steps: int) -> None:
    import torch
    from wan.configs import SIZE_CONFIGS
    from wan.utils.utils import cache_video

    video = active.generate(
        prompt,
        size=SIZE_CONFIGS["832*480"],
        frame_num=81,
        shift=8,
        sample_solver="unipc",
        sampling_steps=steps,
        guide_scale=6,
        seed=seed,
        offload_model=True,
    )
    cache_video(
        tensor=video[None],
        save_file=str(output_file),
        fps=cfg.sample_fps,
        nrow=1,
        normalize=True,
        value_range=(-1, 1),
    )
    del video
    if torch.cuda.is_available():
        torch.cuda.empty_cache()


def _run_job(job_id: str, prompt: str, options: dict[str, Any]) -> None:
    work_dir = OUTPUT_DIR / f"{job_id}-work"
    output_file = OUTPUT_DIR / f"{job_id}.mp4"
    try:
        with generation_lock:
            with jobs_lock:
                jobs[job_id]["status"] = "processing"
            active, cfg = get_pipeline()
            duration = validate_duration_seconds(options.get("duration_seconds", DEFAULT_DURATION_SECONDS))
            steps = int(options.get("sample_steps", DEFAULT_SAMPLE_STEPS))
            if not 8 <= steps <= 50:
                raise ValueError("sample_steps must be between 8 and 50")
            seed = int(options.get("seed", -1))
            if seed < -1 or seed > 2_147_483_647:
                raise ValueError("seed must be -1 or a non-negative 32-bit integer")
            OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
            work_dir.mkdir(parents=True, exist_ok=True)
            segment_files = []
            total_segments = duration // 5
            for index in range(total_segments):
                segment = work_dir / f"segment-{index:02d}.mp4"
                segment_prompt = prompt if index == 0 else (
                    "A continuation shot in the same overall scene and visual style. "
                    "Keep the same main subject and setting, with a natural next action. " + prompt
                )
                segment_seed = -1 if seed < 0 else min(seed + index, 2_147_483_647)
                generate_segment(active, cfg, segment_prompt, segment, segment_seed, steps)
                if not segment.is_file() or segment.stat().st_size == 0:
                    raise RuntimeError(f"Wan2.1 segment {index + 1} produced no MP4")
                segment_files.append(segment)
                with jobs_lock:
                    jobs[job_id].update({
                        "progress": round((index + 1) / total_segments * 90),
                        "segments_completed": index + 1,
                        "segments_total": total_segments,
                    })

            manifest = work_dir / "concat.txt"
            manifest.write_text("".join(f"file '{p.as_posix()}'\n" for p in segment_files), encoding="utf-8")
            ffmpeg = __import__("imageio_ffmpeg").get_ffmpeg_exe()
            completed = subprocess.run(
                [
                    ffmpeg, "-y", "-f", "concat", "-safe", "0", "-i", str(manifest),
                    "-t", str(duration),
                    "-vf", "scale=1280:720:force_original_aspect_ratio=increase,crop=1280:720,fps=24",
                    "-c:v", "libx264", "-preset", "veryfast", "-crf", "22",
                    "-pix_fmt", "yuv420p", "-movflags", "+faststart", str(output_file),
                ],
                capture_output=True, text=True, timeout=600, check=False,
            )
            if completed.returncode != 0 or not output_file.is_file() or output_file.stat().st_size == 0:
                raise RuntimeError("FFmpeg failed to upscale and compose the final MP4: " + (completed.stderr or "")[-800:])
        with jobs_lock:
            jobs[job_id].update({
                "status": "completed",
                "progress": 100,
                "video_url": f"/outputs/{job_id}.mp4",
                "model": "Wan-AI/Wan2.1-T2V-1.3B",
                "source_resolution": "832x480",
                "output_resolution": "1280x720",
                "resolution_note": "720p export upscaled from native 480p generation",
                "duration_seconds": duration,
                "segments_total": duration // 5,
                "sample_steps": steps,
            })
    except Exception as exc:
        with jobs_lock:
            jobs[job_id].update({"status": "failed", "error": str(exc)[:1200]})
    finally:
        if work_dir.exists():
            shutil.rmtree(work_dir, ignore_errors=True)


@app.get("/health")
def health():
    gpu = gpu_status()
    ready = source_ready() and checkpoint_weights_ready() and gpu["available"] and gpu["vram_gib"] >= MIN_VRAM_GIB
    return {
        "status": "ready" if ready else "not_ready",
        "model": "Wan-AI/Wan2.1-T2V-1.3B",
        "source_ready": source_ready(),
        "checkpoint_ready": checkpoint_weights_ready(),
        "cuda_available": gpu["available"],
        "gpu": gpu,
        "gpu_vram_gib": gpu["vram_gib"],
        "minimum_vram_gib": MIN_VRAM_GIB,
        "capabilities": ["text_to_video"],
        "output_resolution": "1280x720",
        "native_generation_resolution": "832x480",
        "default_duration_seconds": DEFAULT_DURATION_SECONDS,
        "default_sample_steps": DEFAULT_SAMPLE_STEPS,
        "pipeline_loaded": pipeline is not None,
        "local_inference_only": True,
    }


@app.post("/v1/generate", status_code=202)
def generate(body: GenerateRequest, background_tasks: BackgroundTasks, authorization: str | None = Header(default=None)):
    authorize(authorization)
    if body.modality != "text_to_video" or body.input_url:
        raise HTTPException(status_code=400, detail="Wan2.1 low-memory worker supports text_to_video only")
    if not source_ready() or not checkpoint_weights_ready():
        raise HTTPException(status_code=503, detail="Wan2.1 source and pretrained weights are not installed")
    gpu = gpu_status()
    if not gpu["available"] or gpu["vram_gib"] < MIN_VRAM_GIB:
        raise HTTPException(status_code=503, detail=f"Wan2.1 worker needs {MIN_VRAM_GIB:g} GiB CUDA VRAM; detected {gpu['vram_gib']} GiB")
    options = dict(body.options)
    try:
        duration = validate_duration_seconds(options.get("duration_seconds", DEFAULT_DURATION_SECONDS))
        steps = int(options.get("sample_steps", DEFAULT_SAMPLE_STEPS))
        if not 8 <= steps <= 50:
            raise ValueError("sample_steps must be between 8 and 50")
        seed = int(options.get("seed", -1))
        if seed < -1 or seed > 2_147_483_647:
            raise ValueError("seed must be -1 or a non-negative 32-bit integer")
    except (TypeError, ValueError) as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    job_id = uuid.uuid4().hex
    with jobs_lock:
        jobs[job_id] = {
            "job_id": job_id, "status": "queued", "progress": 0,
            "model": "Wan-AI/Wan2.1-T2V-1.3B",
            "duration_seconds": duration, "segments_total": duration // 5,
        }
    background_tasks.add_task(_run_job, job_id, body.prompt, options)
    return dict(jobs[job_id])


@app.get("/v1/jobs/{job_id}")
def job_status(job_id: str, authorization: str | None = Header(default=None)):
    authorize(authorization)
    with jobs_lock:
        result = jobs.get(job_id)
        if result is None:
            raise HTTPException(status_code=404, detail="Job not found")
        return dict(result)


@app.get("/outputs/{filename}")
def output_file(filename: str, authorization: str | None = Header(default=None)):
    authorize(authorization)
    if not filename.endswith(".mp4") or Path(filename).name != filename:
        raise HTTPException(status_code=400, detail="Invalid output name")
    path = OUTPUT_DIR / filename
    if not path.is_file():
        raise HTTPException(status_code=404, detail="Video not found")
    return FileResponse(path, media_type="video/mp4", filename=filename)
