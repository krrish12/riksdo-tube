"""RIKSDO adapter for the official Wan2.2 TI2V-5B pretrained model.

This is local self-hosted inference: no hosted generation API is called.
The upstream Wan2.2 source and model weights must be mounted on a CUDA host.
"""
from __future__ import annotations

import os
import subprocess
import urllib.error
import urllib.request
import threading
import uuid
from pathlib import Path
from typing import Any

from fastapi import BackgroundTasks, FastAPI, Header, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

app = FastAPI(title="RIKSDO Wan2.2 Video Worker", version="1.0.0")

WAN22_REPO_DIR = Path(os.getenv("WAN22_REPO_DIR", "/opt/Wan2.2"))
WAN22_CHECKPOINT_DIR = Path(os.getenv("WAN22_CHECKPOINT_DIR", "/models/Wan2.2-TI2V-5B"))
OUTPUT_DIR = Path(os.getenv("RIKSDO_VIDEO_OUTPUT_DIR", "/data/riksdo-video"))
API_KEY = os.getenv("RIKSDO_VIDEO_WORKER_TOKEN", "")
GENERATION_TIMEOUT_SECONDS = int(os.getenv("WAN22_GENERATION_TIMEOUT_SECONDS", "2700"))
# Wan2.2 TI2V-5B emits roughly five-second clips. RIKSDO composes six
# contiguous clips for the requested 30-second output.
DEFAULT_DURATION_SECONDS = int(os.getenv("WAN22_DEFAULT_DURATION_SECONDS", "30"))
DEFAULT_SIZE = os.getenv("WAN22_DEFAULT_SIZE", "1280*704")
# Lower steps trade some detail for faster iteration. Set to 30-50 for quality.
DEFAULT_SAMPLE_STEPS = int(os.getenv("WAN22_DEFAULT_SAMPLE_STEPS", "20"))
MAX_INPUT_IMAGE_BYTES = 20 * 1024 * 1024
ALLOWED_IMAGE_HOSTS = {host.strip().lower() for host in os.getenv("WAN22_ALLOWED_IMAGE_HOSTS", "").split(",") if host.strip()}

jobs: dict[str, dict[str, Any]] = {}
jobs_lock = threading.Lock()
generation_lock = threading.Lock()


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
    if not WAN22_CHECKPOINT_DIR.is_dir():
        return False
    weight_suffixes = {".safetensors", ".pth", ".pt", ".bin"}
    return any(item.is_file() and item.suffix.lower() in weight_suffixes
               for item in WAN22_CHECKPOINT_DIR.rglob("*"))


def wan22_paths_ready() -> bool:
    return (WAN22_REPO_DIR / "generate.py").is_file() and checkpoint_weights_ready()


def gpu_status() -> dict[str, Any]:
    try:
        import torch
        if not torch.cuda.is_available():
            return {"available": False, "name": None, "vram_gb": 0.0}
        props = torch.cuda.get_device_properties(0)
        return {
            "available": True,
            "name": props.name,
            "vram_gb": round(props.total_memory / (1024 ** 3), 2),
        }
    except Exception as exc:
        return {"available": False, "name": None, "vram_gb": 0.0, "error": str(exc)[:160]}


def build_generation_command(
    prompt: str,
    output_file: Path,
    size: str = "1280*704",
    seed: int = -1,
    sample_steps: int | None = None,
    image_file: Path | None = None,
) -> list[str]:
    if size not in {"1280*704", "704*1280"}:
        raise ValueError("size must be 1280*704 or 704*1280")
    if seed < -1 or seed > 2_147_483_647:
        raise ValueError("seed must be -1 or a non-negative 32-bit integer")
    command = [
        os.getenv("PYTHON", "python"),
        str(WAN22_REPO_DIR / "generate.py"),
        "--task", "ti2v-5B",
        "--size", size,
        "--ckpt_dir", str(WAN22_CHECKPOINT_DIR),
        "--offload_model", "True",
        "--convert_model_dtype",
        "--t5_cpu",
        "--prompt", prompt,
        "--save_file", str(output_file),
        "--base_seed", str(seed),
    ]
    if image_file is not None:
        command.extend(["--image", str(image_file)])
    if sample_steps is not None:
        if not 1 <= sample_steps <= 100:
            raise ValueError("sample_steps must be between 1 and 100")
        command.extend(["--sample_steps", str(sample_steps)])
    return command


def download_input_image(image_url: str, destination: Path) -> Path:
    from urllib.parse import urlparse

    parsed = urlparse(image_url)
    host = (parsed.hostname or "").lower()
    if parsed.scheme != "https" or not host or parsed.username or parsed.password:
        raise ValueError("Image input must be an HTTPS URL without embedded credentials")
    if not ALLOWED_IMAGE_HOSTS or host not in ALLOWED_IMAGE_HOSTS:
        raise ValueError("Image host is not allowlisted. Configure WAN22_ALLOWED_IMAGE_HOSTS with trusted storage hostnames.")

    class NoRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self, req, fp, code, msg, headers, newurl):
            return None

    request = urllib.request.Request(image_url, headers={"User-Agent": "RIKSDO-Wan22-Worker/1.0"})
    opener = urllib.request.build_opener(NoRedirect)
    try:
        with opener.open(request, timeout=20) as response:
            content_type = response.headers.get_content_type().lower()
            if content_type not in {"image/jpeg", "image/png"}:
                raise ValueError("Image input must be JPEG or PNG")
            data = response.read(MAX_INPUT_IMAGE_BYTES + 1)
    except urllib.error.HTTPError as exc:
        raise ValueError(f"Image download failed with HTTP {exc.code}") from exc
    if len(data) > MAX_INPUT_IMAGE_BYTES:
        raise ValueError("Input image exceeds the 20 MiB limit")
    if not data:
        raise ValueError("Input image is empty")
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_bytes(data)
    return destination


def validate_duration_seconds(value: Any) -> int:
    if isinstance(value, bool):
        raise ValueError("duration_seconds must be an integer from 5 to 60 in 5-second increments")
    if isinstance(value, float) and not value.is_integer():
        raise ValueError("duration_seconds must be a whole number of seconds")
    if isinstance(value, str) and not value.strip().isdigit():
        raise ValueError("duration_seconds must be a whole number of seconds")
    try:
        duration = int(value)
    except (TypeError, ValueError) as exc:
        raise ValueError("duration_seconds must be an integer from 5 to 60 in 5-second increments") from exc
    if duration < 5 or duration > 60 or duration % 5 != 0:
        raise ValueError("duration_seconds must be 5 to 60 in 5-second increments")
    return duration


def _run_job(job_id: str, modality: str, prompt: str, input_url: str | None, options: dict[str, Any]) -> None:
    output_file = OUTPUT_DIR / f"{job_id}.mp4"
    input_image = OUTPUT_DIR / f"{job_id}-input.jpg"
    work_dir = OUTPUT_DIR / f"{job_id}-work"
    try:
        with generation_lock:
            with jobs_lock:
                jobs[job_id]["status"] = "processing"

            if not wan22_paths_ready():
                raise RuntimeError("Wan2.2 source or pretrained checkpoint directory is missing")
            gpu = gpu_status()
            if not gpu["available"]:
                raise RuntimeError("CUDA GPU is unavailable. Wan2.2 TI2V-5B requires a supported NVIDIA CUDA GPU.")
            if gpu["vram_gb"] < 24:
                raise RuntimeError(
                    f"Insufficient GPU memory: {gpu['vram_gb']} GiB detected; official 720p guidance requires at least 24 GiB."
                )

            OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
            work_dir.mkdir(parents=True, exist_ok=True)
            size = options.get("size", DEFAULT_SIZE)
            seed = int(options.get("seed", -1))
            sample_steps = options.get("sample_steps", DEFAULT_SAMPLE_STEPS)
            if sample_steps is not None:
                sample_steps = int(sample_steps)
            duration_seconds = validate_duration_seconds(options.get("duration_seconds", DEFAULT_DURATION_SECONDS))
            segment_count = duration_seconds // 5
            previous_segment = None
            first_image = None
            if modality == "image_to_video":
                if not input_url:
                    raise ValueError("image_to_video requires input_url")
                first_image = download_input_image(input_url, input_image)

            ffmpeg = __import__("imageio_ffmpeg").get_ffmpeg_exe()
            segment_files: list[Path] = []
            for index in range(segment_count):
                segment_file = work_dir / f"segment-{index:02d}.mp4"
                continuation_image = first_image if index == 0 else work_dir / f"continuation-{index:02d}.png"
                if index > 0 and previous_segment is not None:
                    frame_result = subprocess.run(
                        [ffmpeg, "-y", "-sseof", "-0.15", "-i", str(previous_segment), "-frames:v", "1", str(continuation_image)],
                        capture_output=True, text=True, timeout=90, check=False,
                    )
                    if frame_result.returncode != 0 or not continuation_image.is_file():
                        raise RuntimeError("Could not extract the previous clip final frame for continuity")
                continuation_prompt = prompt if index == 0 else (
                    "Continue the exact same cinematic scene from the supplied starting frame. "
                    "Preserve the same people, appearance, clothing, location, lighting and visual style; "
                    "continue the action naturally without a scene reset. " + prompt
                )
                segment_seed = seed if seed < 0 else min(seed + index, 2_147_483_647)
                command = build_generation_command(
                    continuation_prompt, segment_file, size, segment_seed, sample_steps,
                    continuation_image if continuation_image and continuation_image.is_file() else None,
                )
                completed = subprocess.run(
                    command, cwd=str(WAN22_REPO_DIR), capture_output=True, text=True,
                    timeout=GENERATION_TIMEOUT_SECONDS, check=False,
                )
                if completed.returncode != 0:
                    diagnostic = (completed.stderr or completed.stdout or "Wan2.2 process failed")[-1200:]
                    raise RuntimeError(f"Wan2.2 segment {index + 1}/{segment_count} failed: {diagnostic}")
                if not segment_file.is_file() or segment_file.stat().st_size == 0:
                    raise RuntimeError(f"Wan2.2 segment {index + 1} produced no MP4 file")
                segment_files.append(segment_file)
                previous_segment = segment_file
                with jobs_lock:
                    jobs[job_id].update({
                        "progress": round((index + 1) / segment_count * 90),
                        "segments_completed": index + 1,
                        "segments_total": segment_count,
                    })

            manifest = work_dir / "concat.txt"
            manifest.write_text("".join(f"file '{item.as_posix()}'\n" for item in segment_files), encoding="utf-8")
            composed = subprocess.run(
                [ffmpeg, "-y", "-f", "concat", "-safe", "0", "-i", str(manifest),
                 "-t", str(duration_seconds), "-c:v", "libx264", "-preset", "veryfast",
                 "-crf", "22", "-pix_fmt", "yuv420p", "-movflags", "+faststart", str(output_file)],
                capture_output=True, text=True, timeout=600, check=False,
            )
            if composed.returncode != 0 or not output_file.is_file() or output_file.stat().st_size == 0:
                diagnostic = (composed.stderr or composed.stdout or "FFmpeg composition failed")[-1200:]
                raise RuntimeError(f"Final MP4 composition failed: {diagnostic}")

        with jobs_lock:
            jobs[job_id].update({
                "status": "completed",
                "progress": 100,
                "video_url": f"/outputs/{job_id}.mp4",
                "model": "Wan2.2-TI2V-5B",
                "resolution": size,
                "duration_seconds": duration_seconds,
                "segments_total": segment_count,
            })
    except subprocess.TimeoutExpired:
        with jobs_lock:
            jobs[job_id].update({"status": "failed", "error": "Wan2.2 generation or composition exceeded the configured timeout"})
    except Exception as exc:
        with jobs_lock:
            jobs[job_id].update({"status": "failed", "error": str(exc)[:1200]})
    finally:
        if input_image.exists():
            input_image.unlink()
        if work_dir.exists():
            import shutil
            shutil.rmtree(work_dir, ignore_errors=True)

@app.get("/health")
def health():
    gpu = gpu_status()
    ready = wan22_paths_ready()
    return {
        "status": "ready" if ready and gpu["available"] and gpu["vram_gb"] >= 24 else "not_ready",
        "model": "Wan2.2-TI2V-5B",
        "source_ready": (WAN22_REPO_DIR / "generate.py").is_file(),
        "checkpoint_ready": checkpoint_weights_ready(),
        "gpu": gpu,
        "minimum_vram_gb": 24,
        "generation_profile": {
            "duration_seconds": DEFAULT_DURATION_SECONDS,
            "size": DEFAULT_SIZE,
            "sample_steps": DEFAULT_SAMPLE_STEPS,
            "clip_strategy": "sequential 5-second clips with final-frame continuation",
        },
        "local_inference_only": True,
    }


@app.post("/v1/generate", status_code=202)
def generate(
    body: GenerateRequest,
    background_tasks: BackgroundTasks,
    authorization: str | None = Header(default=None),
):
    authorize(authorization)
    if body.modality not in {"text_to_video", "image_to_video"}:
        raise HTTPException(status_code=400, detail="Wan2.2 adapter accepts text_to_video and image_to_video")
    if body.modality == "image_to_video" and not body.input_url:
        raise HTTPException(status_code=422, detail="image_to_video requires input_url")
    if body.modality == "text_to_video" and body.input_url:
        raise HTTPException(status_code=422, detail="text_to_video does not accept input_url")
    if not wan22_paths_ready():
        raise HTTPException(
            status_code=503,
            detail="Wan2.2 source and pretrained weights are not installed on this worker.",
        )
    gpu = gpu_status()
    if not gpu["available"] or gpu["vram_gb"] < 24:
        raise HTTPException(
            status_code=503,
            detail=f"Wan2.2 TI2V-5B needs a CUDA GPU with at least 24 GiB VRAM; detected {gpu['vram_gb']} GiB.",
        )

    options = dict(body.options)
    try:
        duration_seconds = validate_duration_seconds(options.get("duration_seconds", DEFAULT_DURATION_SECONDS))
        size = options.get("size", DEFAULT_SIZE)
        seed = int(options.get("seed", -1))
        steps = options.get("sample_steps", DEFAULT_SAMPLE_STEPS)
        if steps is not None:
            steps = int(steps)
        build_generation_command(body.prompt, OUTPUT_DIR / "validation.mp4", size, seed, steps)
    except (TypeError, ValueError) as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc

    job_id = uuid.uuid4().hex
    with jobs_lock:
        jobs[job_id] = {
            "job_id": job_id,
            "status": "queued",
            "model": "Wan2.2-TI2V-5B",
            "duration_seconds": duration_seconds,
            "segments_total": duration_seconds // 5,
        }
    background_tasks.add_task(_run_job, job_id, body.modality, body.prompt, body.input_url, options)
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
