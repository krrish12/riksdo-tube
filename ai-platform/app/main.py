import asyncio
import logging
import os
import re
import secrets
import time
import uuid
from typing import Protocol

import httpx
from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import JSONResponse

from .capabilities import WORKERS, all_capabilities, worker_url
from .engine import QwenChatEngine
from .hf_zero_gpu import check_space, enabled as hf_video_enabled, generate_video as generate_hf_video
from .schemas import ChatCompletionRequest, MediaTaskRequest

logging.basicConfig(level=os.getenv("LOG_LEVEL", "INFO"))
logger = logging.getLogger("riksdo.ai")
MODEL_ID = os.getenv("RIKSDO_MODEL_ID", "Qwen/Qwen3-0.6B")
WORKER_TIMEOUT_SECONDS = float(os.getenv("RIKSDO_WORKER_TIMEOUT_SECONDS", "30"))
MODALITY_TIMEOUT_DEFAULTS = {
    "vision": 120,
    "speech_to_text": 300,
    "text_to_speech": 180,
    "text_to_video": 900,
    "image_to_video": 900,
}

def worker_timeout_seconds(modality: str) -> float:
    """Resolve a per-modality timeout, falling back to the global setting."""
    env_name = f"RIKSDO_{modality.upper()}_WORKER_TIMEOUT_SECONDS"
    default = MODALITY_TIMEOUT_DEFAULTS.get(modality, WORKER_TIMEOUT_SECONDS)
    configured = os.getenv(env_name)
    return max(1.0, float(configured)) if configured else max(1.0, float(default))

class ChatEngine(Protocol):
    model_id: str
    loaded: bool
    def generate(self, messages: list[dict[str, str]], max_tokens: int, temperature: float) -> str: ...

def create_app(engine: ChatEngine | None = None, api_key: str | None = None) -> FastAPI:
    app = FastAPI(title="RIKSDO AI Platform", version="0.2.0", description="Modular self-hosted AI gateway for chat and independently hosted multimodal model workers.")
    app.state.engine = engine or QwenChatEngine(MODEL_ID)
    app.state.api_key = api_key if api_key is not None else os.getenv("RIKSDO_AI_API_KEY", "")
    app.state.chat_enabled = os.getenv("RIKSDO_CHAT_ENABLED", "true").strip().lower() in {"1", "true", "yes", "on"}
    app.state.hf_video_jobs = {}

    def authorize(request: Request) -> None:
        configured_key = request.app.state.api_key
        if not configured_key:
            raise HTTPException(status_code=503, detail="AI inference is disabled until RIKSDO_AI_API_KEY is configured")
        supplied_key = request.headers.get("Authorization", "")
        if not secrets.compare_digest(supplied_key, f"Bearer {configured_key}"):
            raise HTTPException(status_code=401, detail="Invalid or missing bearer token")

    @app.get("/health")
    async def health(request: Request):
        active = request.app.state.engine
        return {"status": "ok", "service": "riksdo-ai", "model": active.model_id, "model_loaded": active.loaded}

    @app.get("/v1/models")
    async def models(request: Request):
        active = request.app.state.engine
        return {"object": "list", "data": [{"id": active.model_id, "object": "model", "owned_by": "riksdo", "permission": []}]}

    @app.get("/capabilities")
    async def capabilities(request: Request):
        payload = all_capabilities(bool(request.app.state.api_key) and request.app.state.chat_enabled)
        async with httpx.AsyncClient(timeout=min(WORKER_TIMEOUT_SECONDS, 3.0)) as client:
            async def probe(modality: str):
                config = WORKERS[modality]
                target = worker_url(modality)
                if not target and modality == "text_to_video" and hf_video_enabled():
                    payload[modality]["health"] = "healthy" if await check_space() else "unreachable"
                    return
                if not target:
                    payload[modality]["health"] = "not_configured"
                    return
                token = os.getenv(f"{config['env']}_TOKEN", "").strip()
                headers = {"Authorization": f"Bearer {token}"} if token else {}
                try:
                    response = await client.get(f"{target.rstrip('/')}/health", headers=headers)
                    payload[modality]["health"] = "healthy" if response.is_success else "unhealthy"
                except httpx.HTTPError:
                    payload[modality]["health"] = "unreachable"
            await asyncio.gather(*(probe(modality) for modality in WORKERS))
        return payload

    @app.post("/v1/chat/completions")
    async def chat(body: ChatCompletionRequest, request: Request):
        authorize(request)
        if not request.app.state.chat_enabled:
            raise HTTPException(status_code=503, detail="Chat inference is disabled on this lightweight video gateway")
        active = request.app.state.engine
        if body.model not in (active.model_id, "riksdo-chat"):
            raise HTTPException(status_code=400, detail=f"Unsupported model. Use {active.model_id}.")
        messages = [{"role": item.role, "content": item.content} for item in body.messages]
        try:
            answer = await asyncio.to_thread(active.generate, messages, body.max_tokens, body.temperature)
        except Exception as exc:
            logger.exception("Local model inference failed")
            raise HTTPException(status_code=503, detail="Local model is unavailable. Check model download, memory and GPU configuration.") from exc
        return {"id": f"chatcmpl-{uuid.uuid4().hex}", "object": "chat.completion", "created": int(time.time()), "model": active.model_id, "choices": [{"index": 0, "message": {"role": "assistant", "content": answer}, "finish_reason": "stop"}]}

    @app.post("/v1/media/{modality}")
    async def run_media_task(modality: str, body: MediaTaskRequest, request: Request):
        authorize(request)
        worker_config = WORKERS.get(modality)
        if worker_config is None:
            raise HTTPException(status_code=404, detail="Unknown AI modality")
        target = worker_url(modality)
        if not target and modality == "text_to_video" and hf_video_enabled():
            if not body.prompt or not body.prompt.strip():
                raise HTTPException(status_code=422, detail="Text-to-video requires a non-empty prompt")
            job_id = "ltx_" + uuid.uuid4().hex

            async def run_ltx_job():
                job = request.app.state.hf_video_jobs[job_id]
                job["status"] = "processing"
                try:
                    job["output_url"] = await generate_hf_video(body.prompt.strip())
                    job["status"] = "succeeded"
                    job["progress"] = 100
                except Exception as exc:
                    logger.exception("LTX-2.3 ZeroGPU generation failed")
                    job["status"] = "failed"
                    job["error"] = str(exc)[:500]

            request.app.state.hf_video_jobs[job_id] = {
                "job_id": job_id,
                "status": "queued",
                "progress": 0,
                "provider": "Lightricks LTX-2.3 Distilled / Hugging Face ZeroGPU",
            }
            asyncio.create_task(run_ltx_job())
            return dict(request.app.state.hf_video_jobs[job_id])
        if not target:
            raise HTTPException(status_code=503, detail=f"{modality} model worker is not connected. Configure {worker_config['env']} to enable it.")
        worker_token = os.getenv(f"{worker_config['env']}_TOKEN", "").strip()
        headers = {"Authorization": f"Bearer {worker_token}"} if worker_token else {}
        try:
            async with httpx.AsyncClient(timeout=worker_timeout_seconds(modality)) as client:
                result = await client.post(f"{target.rstrip('/')}/v1/generate", json={"modality": modality, **body.model_dump()}, headers=headers)
                result.raise_for_status()
                return result.json()
        except httpx.TimeoutException as exc:
            raise HTTPException(status_code=504, detail=f"{modality} worker timed out") from exc
        except httpx.HTTPStatusError as exc:
            logger.warning("%s worker returned HTTP %s", modality, exc.response.status_code)
            raise HTTPException(status_code=502, detail=f"{modality} worker rejected or failed the task") from exc
        except (httpx.HTTPError, ValueError) as exc:
            logger.exception("%s worker request failed", modality)
            raise HTTPException(status_code=503, detail=f"{modality} worker is unreachable or returned invalid JSON") from exc

    @app.get("/v1/media/{modality}/jobs/{job_id}")
    async def media_job_status(modality: str, job_id: str, request: Request):
        authorize(request)
        worker_config = WORKERS.get(modality)
        if worker_config is None:
            raise HTTPException(status_code=404, detail="Unknown AI modality")
        if not re.fullmatch(r"[A-Za-z0-9_-]{1,128}", job_id):
            raise HTTPException(status_code=400, detail="Invalid worker job ID")
        target = worker_url(modality)
        if not target and modality == "text_to_video" and hf_video_enabled():
            job = request.app.state.hf_video_jobs.get(job_id)
            if job is None:
                raise HTTPException(status_code=404, detail="Video job was not found on this AI platform instance")
            return dict(job)
        if not target:
            raise HTTPException(status_code=503, detail=f"{modality} model worker is not connected")
        worker_token = os.getenv(f"{worker_config['env']}_TOKEN", "").strip()
        headers = {"Authorization": f"Bearer {worker_token}"} if worker_token else {}
        try:
            async with httpx.AsyncClient(timeout=15.0) as client:
                response = await client.get(f"{target.rstrip('/')}/v1/jobs/{job_id}", headers=headers)
                response.raise_for_status()
                return response.json()
        except httpx.TimeoutException as exc:
            raise HTTPException(status_code=504, detail=f"{modality} worker status request timed out") from exc
        except httpx.HTTPStatusError as exc:
            if exc.response.status_code == 404:
                raise HTTPException(status_code=404, detail="Worker job was not found") from exc
            logger.warning("%s worker status returned HTTP %s", modality, exc.response.status_code)
            raise HTTPException(status_code=502, detail=f"{modality} worker could not return job status") from exc
        except (httpx.HTTPError, ValueError) as exc:
            logger.exception("%s worker status request failed", modality)
            raise HTTPException(status_code=503, detail=f"{modality} worker is unreachable or returned invalid JSON") from exc

    @app.exception_handler(Exception)
    async def unexpected_error(_request: Request, exc: Exception):
        logger.exception("Unhandled AI platform error", exc_info=exc)
        return JSONResponse(status_code=500, content={"detail": "Internal AI platform error"})
    return app

app = create_app()
