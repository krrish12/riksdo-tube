import asyncio
import logging
import os
import re
import socket
import tempfile

import httpx
from fastapi import FastAPI

logging.basicConfig(level=os.getenv("LOG_LEVEL", "INFO"))
log = logging.getLogger("riksdo.compute.worker")

MANAGER_URL = os.getenv("RIKSDO_COMPUTE_MANAGER_URL", "").rstrip("/")
WORKER_TOKEN = os.getenv("RIKSDO_COMPUTE_WORKER_TOKEN", "")
WORKER_ID = os.getenv("RIKSDO_COMPUTE_WORKER_ID", socket.gethostname())
DISPLAY_NAME = os.getenv("RIKSDO_COMPUTE_WORKER_NAME", WORKER_ID)
MODEL_RUNNER_URL = os.getenv("RIKSDO_MODEL_RUNNER_URL", "").rstrip("/")
POLL_SECONDS = max(3, int(os.getenv("RIKSDO_COMPUTE_POLL_SECONDS", "8")))
CAPABILITIES = [v.strip() for v in os.getenv("RIKSDO_COMPUTE_CAPABILITIES", "text_to_video").split(",") if v.strip()]

app = FastAPI(title="RIKSDO Compute Worker", version="0.2.0")
REQUIRED_MODEL_ID = "Wan-AI/Wan2.2-TI2V-5B"
MIN_GPU_VRAM_GIB = 24.0


def compatible_runner_health(health: dict) -> bool:
    """Fail closed unless the exact locally loaded model and GPU profile are ready."""
    try:
        return (
            health.get("status") == "ready"
            and health.get("model") == REQUIRED_MODEL_ID
            and health.get("cuda_available") is True
            and float(health.get("gpu_vram_gib", 0)) >= MIN_GPU_VRAM_GIB
            and "text_to_video" in (health.get("capabilities") or [])
        )
    except (TypeError, ValueError):
        return False

def capabilities_for_runner(configured: list[str], health: dict) -> list[str]:
    """Advertise only capabilities supported by the verified local runner."""
    if not compatible_runner_health(health):
        return []
    return [cap for cap in configured if cap == "text_to_video"]


def build_generation_request(job: dict) -> dict:
    """Validate a claimed job and prevent user payload from overriding its modality."""
    if not isinstance(job, dict) or job.get("modality") != "text_to_video":
        raise ValueError("Worker only accepts text_to_video jobs")
    payload = job.get("payload") or {}
    if not isinstance(payload, dict):
        raise ValueError("Compute job payload must be a JSON object")
    return {**payload, "modality": "text_to_video"}
client: httpx.AsyncClient | None = None
worker_task: asyncio.Task | None = None
worker_state = {"status": "starting", "last_error": None, "last_job": None, "capabilities": []}

def auth():
    return {"Authorization": f"Bearer {WORKER_TOKEN}"}

async def hardware_info():
    info = {"hostname": WORKER_ID, "model_runner_configured": bool(MODEL_RUNNER_URL),
            "cuda_available": False, "gpu_name": None, "gpu_vram_gib": 0, "loaded_model": None}
    if MODEL_RUNNER_URL and client is not None:
        try:
            response = await client.get(f"{MODEL_RUNNER_URL}/health", timeout=5)
            if response.is_success:
                health = response.json()
                info.update({"cuda_available": bool(health.get("cuda_available")),
                             "gpu_name": health.get("gpu_name") or health.get("device"),
                             "gpu_vram_gib": health.get("gpu_vram_gib", 0),
                             "loaded_model": health.get("model")})
        except Exception:
            pass
    return info

async def runner_ready():
    if not MODEL_RUNNER_URL:
        return False
    try:
        r = await client.get(f"{MODEL_RUNNER_URL}/health", timeout=5)
        return r.is_success and compatible_runner_health(r.json())
    except Exception:
        return False

async def manager_post(path, payload):
    r = await client.post(f"{MANAGER_URL}{path}", json=payload, headers=auth(), timeout=30)
    r.raise_for_status()
    return r.json()

async def process_claimed_job(job: dict, http: httpx.AsyncClient):
    """Generate, download, upload, and complete one claimed video job."""
    request = build_generation_request(job)
    result = await http.post(
        f"{MODEL_RUNNER_URL}/v1/generate",
        json=request,
        timeout=float(os.getenv("RIKSDO_MODEL_TIMEOUT_SECONDS", "1800")),
    )
    result.raise_for_status()
    generation = result.json()
    video_path = generation.get("video_url")
    if not isinstance(video_path, str) or not re.fullmatch(r"/v1/videos/[A-Za-z0-9_-]{1,128}", video_path):
        raise RuntimeError("Model runner returned an invalid video URL")

    with tempfile.NamedTemporaryFile(suffix=".mp4") as video_file:
        async with http.stream("GET", f"{MODEL_RUNNER_URL}{video_path}", timeout=300) as video_response:
            video_response.raise_for_status()
            async for chunk in video_response.aiter_bytes():
                video_file.write(chunk)
        video_file.flush()
        if video_file.tell() <= 100:
            raise RuntimeError("Model runner returned an empty or invalid MP4 artifact")
        video_file.seek(4)
        if video_file.read(4) != b"ftyp":
            raise RuntimeError("Model runner artifact is not a valid MP4 container")
        video_file.seek(0)
        artifact_response = await http.post(
            f"{MANAGER_URL}/api/v1/compute/workers/{WORKER_ID}/jobs/{job['job_id']}/artifact",
            headers=auth(),
            files={"file": (generation.get("file_name") or "generated.mp4", video_file, "video/mp4")},
            timeout=600,
        )
        artifact_response.raise_for_status()
        artifact = artifact_response.json()

    await manager_post(
        f"/api/v1/compute/workers/{WORKER_ID}/jobs/{job['job_id']}/complete",
        {"result": {**generation, **artifact}},
    )
    return {**generation, **artifact}


async def run_loop():
    global client
    async with httpx.AsyncClient() as http:
        client = http
        while True:
            try:
                hardware = await hardware_info()
                runner_health = {}
                if MODEL_RUNNER_URL:
                    try:
                        runner_response = await client.get(f"{MODEL_RUNNER_URL}/health", timeout=5)
                        if runner_response.is_success:
                            runner_health = runner_response.json()
                    except Exception:
                        pass
                capabilities = capabilities_for_runner(CAPABILITIES, runner_health)
                worker_state.update(capabilities=capabilities)
                if not capabilities:
                    worker_state.update(status="waiting_for_gpu_model_runner", last_error=None)
                else:
                    await manager_post("/api/v1/compute/workers/register", {
                        "workerId": WORKER_ID, "displayName": DISPLAY_NAME,
                        "capabilities": capabilities, "hardware": hardware
                    })
                    await manager_post(f"/api/v1/compute/workers/{WORKER_ID}/heartbeat", {"hardware": hardware})
                    claimed = await manager_post(f"/api/v1/compute/workers/{WORKER_ID}/jobs/claim", {"capabilities": capabilities})
                    job = claimed.get("job")
                    if job:
                        worker_state.update(status="busy", last_job=job.get("job_id"))
                        try:
                            await process_claimed_job(job, http)
                            worker_state.update(status="ready", last_error=None)
                        except Exception as exc:
                            await manager_post(f"/api/v1/compute/workers/{WORKER_ID}/jobs/{job['job_id']}/fail", {"error": str(exc)[:1800]})
                            worker_state.update(status="ready", last_error=str(exc)[:500])
                    else:
                        worker_state.update(status="ready", last_error=None)
            except Exception as exc:
                worker_state.update(status="disconnected", last_error=str(exc)[:500])
                log.exception("Compute worker loop error")
            await asyncio.sleep(POLL_SECONDS)

@app.on_event("startup")
async def startup():
    global worker_task
    if not MANAGER_URL or not WORKER_TOKEN:
        worker_state.update(status="misconfigured", last_error="Set RIKSDO_COMPUTE_MANAGER_URL and RIKSDO_COMPUTE_WORKER_TOKEN")
        return
    worker_task = asyncio.create_task(run_loop())

@app.on_event("shutdown")
async def shutdown():
    if worker_task:
        worker_task.cancel()

@app.get("/health")
async def health():
    hardware = await hardware_info()
    return {"status": "ready" if worker_state["status"] == "ready" else worker_state["status"],
            "worker_id": WORKER_ID, "capabilities": worker_state.get("capabilities", []), "hardware": hardware, **worker_state}
