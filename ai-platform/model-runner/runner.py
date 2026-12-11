import asyncio
import logging
import os
import secrets
import uuid
from pathlib import Path

import torch
from diffusers import WanPipeline
from diffusers.utils import export_to_video
from fastapi import FastAPI, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

logging.basicConfig(level=os.getenv('LOG_LEVEL', 'INFO'))
log = logging.getLogger('riksdo.wan22.runner')
MODEL_ID = 'Wan-AI/Wan2.2-TI2V-5B'
MODEL_PATH = Path(os.getenv('RIKSDO_WAN_MODEL_PATH', '/models/wan22-ti2v-5b'))
OUTPUT_DIR = Path(os.getenv('RIKSDO_VIDEO_OUTPUT_DIR', '/outputs'))
FPS = 16
MAX_FRAMES = 81
app = FastAPI(title='RIKSDO Wan2.2 Model Runner', version='0.1.0')
pipe = None
generation_lock = asyncio.Lock()
load_error = None

class GenerateRequest(BaseModel):
    modality: str = 'text_to_video'
    prompt: str = Field(min_length=8, max_length=2000)
    negative_prompt: str = Field(default='low quality, blurry, distorted, watermark, text', max_length=1000)
    width: int = Field(default=1280, ge=832, le=1280)
    height: int = Field(default=720, ge=480, le=720)
    num_frames: int = Field(default=81, ge=17, le=81)
    num_inference_steps: int = Field(default=30, ge=10, le=50)
    guidance_scale: float = Field(default=5.0, ge=1.0, le=10.0)
    seed: int | None = Field(default=None, ge=0, le=2**32 - 1)

def load_model():
    global pipe, load_error
    try:
        if not torch.cuda.is_available():
            raise RuntimeError('CUDA GPU is not available')
        vram = torch.cuda.get_device_properties(0).total_memory / (1024 ** 3)
        if vram < 24:
            raise RuntimeError(f'GPU has {vram:.1f} GiB VRAM; this profile requires approximately 24 GiB or more')
        if not MODEL_PATH.is_dir() or not (MODEL_PATH / 'model_index.json').is_file():
            raise RuntimeError(f'Local Diffusers checkpoint is missing or invalid: {MODEL_PATH}. Stage approved weights locally; network downloads are disabled.')
        log.info('Loading local checkpoint %s for %s on %s (%.1f GiB VRAM)', MODEL_PATH, MODEL_ID, torch.cuda.get_device_name(0), vram)
        model = WanPipeline.from_pretrained(str(MODEL_PATH), torch_dtype=torch.bfloat16, local_files_only=True)
        model.enable_model_cpu_offload()
        pipe = model
        load_error = None
    except Exception as exc:
        pipe = None
        load_error = str(exc)
        log.exception('Wan2.2 model load failed')

@app.on_event('startup')
async def startup():
    OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
    await asyncio.to_thread(load_model)

@app.get('/health')
async def health():
    cuda_available = torch.cuda.is_available()
    vram_gib = round(torch.cuda.get_device_properties(0).total_memory / (1024 ** 3), 2) if cuda_available else 0
    if pipe is None:
        return {'status': 'unavailable', 'model': MODEL_ID, 'error': load_error, 'cuda_available': cuda_available, 'gpu_name': torch.cuda.get_device_name(0) if cuda_available else None, 'gpu_vram_gib': vram_gib, 'capabilities': []}
    return {'status': 'ready', 'model': MODEL_ID, 'device': torch.cuda.get_device_name(0), 'cuda_available': True, 'gpu_name': torch.cuda.get_device_name(0), 'gpu_vram_gib': vram_gib, 'capabilities': ['text_to_video'], 'fps': FPS, 'max_frames': MAX_FRAMES, 'max_duration_seconds': 5}

@app.post('/v1/generate')
async def generate(req: GenerateRequest):
    if req.modality != 'text_to_video':
        raise HTTPException(status_code=422, detail='This runner currently supports text_to_video only')
    if pipe is None:
        raise HTTPException(status_code=503, detail=f'Model is not ready: {load_error or "unknown error"}')
    if req.width % 16 or req.height % 16:
        raise HTTPException(status_code=422, detail='width and height must be multiples of 16')
    async with generation_lock:
        job_id = uuid.uuid4().hex
        output_path = OUTPUT_DIR / f'{job_id}.mp4'
        seed = req.seed if req.seed is not None else secrets.randbelow(2**32 - 1)
        generator = torch.Generator(device='cpu').manual_seed(seed)
        try:
            result = await asyncio.to_thread(pipe, prompt=req.prompt, negative_prompt=req.negative_prompt, height=req.height, width=req.width, num_frames=req.num_frames, num_inference_steps=req.num_inference_steps, guidance_scale=req.guidance_scale, generator=generator)
            frames = result.frames[0]
            await asyncio.to_thread(export_to_video, frames, str(output_path), fps=FPS)
            if not output_path.exists() or output_path.stat().st_size == 0:
                raise RuntimeError('Video export did not produce a valid MP4')
            return {'status': 'completed', 'job_id': job_id, 'video_url': f'/v1/videos/{job_id}', 'file_name': output_path.name, 'size_bytes': output_path.stat().st_size, 'duration_seconds': round(len(frames) / FPS, 2), 'fps': FPS, 'width': req.width, 'height': req.height, 'seed': seed, 'model': MODEL_ID}
        except Exception as exc:
            output_path.unlink(missing_ok=True)
            log.exception('Video generation failed')
            raise HTTPException(status_code=500, detail=str(exc)[:1000])

@app.get('/v1/videos/{job_id}')
async def get_video(job_id: str):
    if not job_id.isalnum():
        raise HTTPException(status_code=400, detail='Invalid video ID')
    path = OUTPUT_DIR / f'{job_id}.mp4'
    if not path.is_file():
        raise HTTPException(status_code=404, detail='Video not found')
    return FileResponse(path, media_type='video/mp4', filename=path.name)