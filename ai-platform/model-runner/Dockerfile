FROM pytorch/pytorch:2.6.0-cuda12.4-cudnn9-runtime
ENV PYTHONUNBUFFERED=1 HF_HOME=/models/huggingface
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY runner.py .
RUN mkdir -p /outputs /models/huggingface
EXPOSE 8092
CMD ["uvicorn", "runner:app", "--host", "0.0.0.0", "--port", "8092"]
