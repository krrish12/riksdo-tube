"""Standalone RIKSDO Video v0 inference worker.

Requires a checkpoint trained with train.py. It deliberately refuses requests
when weights are absent instead of substituting a slideshow or remote provider.
"""
from __future__ import annotations

import os
import uuid
from pathlib import Path
from threading import Lock

import torch
from fastapi import FastAPI, Header, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

from model import RiksdoVideoDiffusion, sample_video

app = FastAPI(title="RIKSDO Video Model", version="0.1.0")
CHECKPOINT = Path(os.getenv("RIKSDO_VIDEO_CHECKPOINT", "checkpoints/riksdo-video-v0.pt"))
OUTPUT_DIR = Path(os.getenv("RIKSDO_VIDEO_OUTPUT_DIR", "outputs"))
API_KEY = os.getenv("RIKSDO_VIDEO_WORKER_TOKEN", "")
DEVICE = "cuda" if torch.cuda.is_available() else "cpu"
model = None
MODEL_STEPS = 100
jobs: dict[str, dict] = {}
lock = Lock()


class GenerateRequest(BaseModel):
    modality: str = "text_to_video"
    prompt: str = Field(min_length=3, max_length=2000)
    language: str = "en"
    input_url: str | None = None
    options: dict = Field(default_factory=dict)


def load_model():
    global model, MODEL_STEPS
    if model is not None:
        return model
    if not CHECKPOINT.is_file():
        raise RuntimeError(f"Trained checkpoint not found: {CHECKPOINT}")
    payload = torch.load(CHECKPOINT, map_location=DEVICE, weights_only=True)
    config = payload.get("model_config", {"width": 64, "cond_dim": 256})
    instance = RiksdoVideoDiffusion(**config).to(DEVICE)
    instance.load_state_dict(payload["model"])
    MODEL_STEPS = int(payload.get("steps", 100))
    if MODEL_STEPS < 2:
        raise RuntimeError("Checkpoint contains an invalid diffusion step count")
    instance.eval()
    model = instance
    return model


def authorize(authorization: str | None):
    if API_KEY and authorization != f"Bearer {API_KEY}":
        raise HTTPException(status_code=401, detail="Invalid worker token")


@app.get("/health")
def health():
    return {"status": "ok" if CHECKPOINT.is_file() else "model_not_trained",
            "model": "RIKSDO-Video-v0", "checkpoint_ready": CHECKPOINT.is_file(),
            "device": DEVICE, "trained_weights_loaded": model is not None,
            "diffusion_steps": MODEL_STEPS if CHECKPOINT.is_file() else None}


@app.post("/v1/generate")
def generate(body: GenerateRequest, authorization: str | None = Header(default=None)):
    authorize(authorization)
    if body.modality != "text_to_video":
        raise HTTPException(status_code=400, detail="This worker currently supports text_to_video only")
    if not CHECKPOINT.is_file():
        raise HTTPException(status_code=503, detail="RIKSDO Video has not been trained yet. Add licensed training clips and train a checkpoint first.")
    job_id = uuid.uuid4().hex
    with lock:
        jobs[job_id] = {"job_id": job_id, "status": "queued", "model": "RIKSDO-Video-v0"}
    try:
        with lock:
            jobs[job_id]["status"] = "processing"
        active = load_model()
        guidance_scale = float(body.options.get("guidance_scale", 1.5))
        if not 0.0 <= guidance_scale <= 5.0:
            raise ValueError("guidance_scale must be between 0 and 5")
        clip = sample_video(active, body.prompt, steps=MODEL_STEPS,
                            frames=8, size=64, guidance_scale=guidance_scale, device=DEVICE)[0]
        frames = ((clip.permute(1, 2, 3, 0).numpy() + 1) * 127.5).clip(0, 255).astype("uint8")
        OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
        output = OUTPUT_DIR / f"{job_id}.mp4"
        import imageio.v2 as imageio
        imageio.mimsave(output, list(frames), fps=8, codec="libx264", quality=7)
        with lock:
            jobs[job_id].update({"status": "completed", "video_url": f"/outputs/{job_id}.mp4"})
        return jobs[job_id]
    except Exception as exc:
        with lock:
            jobs[job_id].update({"status": "failed", "error": str(exc)[:300]})
        raise HTTPException(status_code=500, detail="RIKSDO video inference failed") from exc


@app.get("/v1/jobs/{job_id}")
def job_status(job_id: str, authorization: str | None = Header(default=None)):
    authorize(authorization)
    with lock:
        result = jobs.get(job_id)
    if result is None:
        raise HTTPException(status_code=404, detail="Job not found")
    return result


@app.get("/outputs/{filename}")
def output_file(filename: str):
    if not filename.endswith(".mp4") or Path(filename).name != filename:
        raise HTTPException(status_code=400, detail="Invalid output name")
    path = OUTPUT_DIR / filename
    if not path.is_file():
        raise HTTPException(status_code=404, detail="Video not found")
    return FileResponse(path, media_type="video/mp4", filename=filename)
