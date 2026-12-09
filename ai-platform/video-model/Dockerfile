# Separate GPU worker image; do not deploy on the CPU-only Render web service.
FROM pytorch/pytorch:2.6.0-cuda12.4-cudnn9-runtime
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
WORKDIR /app
COPY ai-platform/video-model/requirements.txt ./requirements.txt
RUN pip install --no-cache-dir -r requirements.txt
COPY ai-platform/video-model/ ./
EXPOSE 8091
CMD ["uvicorn", "worker:app", "--host", "0.0.0.0", "--port", "8091"]
