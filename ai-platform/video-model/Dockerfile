# RIKSDO Wan2.2 GPU inference worker image.
# Build this on a CUDA-capable host; do not deploy it to Render's CPU-only service.
FROM pytorch/pytorch:2.6.0-cuda12.4-cudnn9-devel

ENV DEBIAN_FRONTEND=noninteractive \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    WAN22_REPO_DIR=/opt/Wan2.2 \
    WAN22_CHECKPOINT_DIR=/models/Wan2.2-TI2V-5B \
    RIKSDO_VIDEO_OUTPUT_DIR=/data/riksdo-video

RUN apt-get update && apt-get install -y --no-install-recommends \
      git ffmpeg build-essential \
    && rm -rf /var/lib/apt/lists/*

RUN git clone --depth 1 https://github.com/Wan-Video/Wan2.2.git ${WAN22_REPO_DIR} \
    && pip install --no-cache-dir -r ${WAN22_REPO_DIR}/requirements.txt

WORKDIR /app
COPY ai-platform/video-model/worker-requirements.txt ./worker-requirements.txt
RUN pip install --no-cache-dir -r worker-requirements.txt imageio-ffmpeg
COPY ai-platform/video-model/wan22_worker.py ./wan22_worker.py

EXPOSE 8091
CMD ["uvicorn", "wan22_worker:app", "--host", "0.0.0.0", "--port", "8091"]
