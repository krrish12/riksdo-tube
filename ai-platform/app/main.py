import asyncio
import logging
import os
import secrets
import time
import uuid
from typing import Protocol

from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import JSONResponse

from .engine import QwenChatEngine
from .schemas import ChatCompletionRequest

logging.basicConfig(level=os.getenv("LOG_LEVEL", "INFO"))
logger = logging.getLogger("riksdo.ai")

MODEL_ID = os.getenv("RIKSDO_MODEL_ID", "Qwen/Qwen3-0.6B")


class ChatEngine(Protocol):
    model_id: str
    loaded: bool

    def generate(self, messages: list[dict[str, str]], max_tokens: int, temperature: float) -> str: ...


def create_app(engine: ChatEngine | None = None, api_key: str | None = None) -> FastAPI:
    app = FastAPI(
        title="RIKSDO AI Platform",
        version="0.1.0",
        description="Self-hosted, open-weight AI inference gateway. Model weights are not bundled.",
    )
    app.state.engine = engine or QwenChatEngine(MODEL_ID)
    app.state.api_key = api_key if api_key is not None else os.getenv("RIKSDO_AI_API_KEY", "")

    @app.get("/health")
    async def health(request: Request):
        active = request.app.state.engine
        return {
            "status": "ok",
            "service": "riksdo-ai",
            "model": active.model_id,
            "model_loaded": active.loaded,
        }

    @app.get("/v1/models")
    async def models(request: Request):
        active = request.app.state.engine
        return {
            "object": "list",
            "data": [{
                "id": active.model_id,
                "object": "model",
                "owned_by": "riksdo",
                "permission": [],
            }],
        }

    @app.get("/capabilities")
    async def capabilities(request: Request):
        return {
            "chat": {
                "status": "available" if request.app.state.api_key else "disabled",
                "model": MODEL_ID,
                "api": "/v1/chat/completions",
            },
            "vision": {"status": "planned", "candidate": "Qwen/Qwen3-VL-2B-Instruct"},
            "speech": {"status": "planned", "candidate": "Whisper"},
            "text_to_video": {
                "status": "unavailable",
                "candidate": "Wan-AI/Wan2.1-T2V-1.3B",
                "required_worker": "compatible GPU worker",
                "note": "No video-generation worker is connected. The current FFmpeg renderer creates storyboard animations, not AI-generated footage. Phone-only and free CPU hosting cannot run this model.",
            },
        }

    @app.post("/v1/chat/completions")
    async def chat(body: ChatCompletionRequest, request: Request):
        configured_key = request.app.state.api_key
        if not configured_key:
            raise HTTPException(status_code=503, detail="AI inference is disabled until RIKSDO_AI_API_KEY is configured")
        supplied_key = request.headers.get("Authorization", "")
        expected = f"Bearer {configured_key}"
        if not secrets.compare_digest(supplied_key, expected):
            raise HTTPException(status_code=401, detail="Invalid or missing bearer token")
        active = request.app.state.engine
        if body.model not in (active.model_id, "riksdo-chat"):
            raise HTTPException(status_code=400, detail=f"Unsupported model. Use {active.model_id}.")
        messages = [{"role": item.role, "content": item.content} for item in body.messages]
        try:
            answer = await asyncio.to_thread(
                active.generate, messages, body.max_tokens, body.temperature
            )
        except Exception as exc:
            logger.exception("Local model inference failed")
            raise HTTPException(
                status_code=503,
                detail="Local model is unavailable. Check model download, memory and GPU configuration.",
            ) from exc

        return {
            "id": f"chatcmpl-{uuid.uuid4().hex}",
            "object": "chat.completion",
            "created": int(time.time()),
            "model": active.model_id,
            "choices": [{
                "index": 0,
                "message": {"role": "assistant", "content": answer},
                "finish_reason": "stop",
            }],
        }

    @app.exception_handler(Exception)
    async def unexpected_error(_request: Request, exc: Exception):
        logger.exception("Unhandled AI platform error", exc_info=exc)
        return JSONResponse(status_code=500, content={"detail": "Internal AI platform error"})

    return app


app = create_app()
