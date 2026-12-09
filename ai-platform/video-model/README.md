# RIKSDO Video v0 — native model prototype

This folder adds an original, randomly initialized, text-conditioned 3D diffusion
model. It does **not** download Hugging Face weights, call a hosted inference API,
or use FFmpeg storyboards as a substitute for AI footage.

## Honest capability boundary

The first version is a research baseline: 8 frames at 64x64, trained in pixel
space with a hashed-token text embedding. It is not comparable to commercial
cinematic text-to-video systems. A useful model requires a substantial licensed
video-caption dataset, repeated GPU training, evaluation, and much larger
architectures. The model starts with random weights; until training finishes,
there is no trained RIKSDO video model checkpoint to serve.

## Dataset format

Create one pair per training clip:
- `clip-0001.pt`: float tensor shaped [3, T, H, W], RGB in [-1, 1]
- `clip-0001.txt`: a caption describing that clip

Use only video you own or have permission to train on. The trainer samples/pads
8 frames and resizes them to 64x64.

## Train

Install the packages in this folder in a CUDA-enabled PyTorch environment, then:

    python train.py --data training-data --epochs 20 --steps 100

The starter settings are for smoke tests and experimentation, not production
quality. Training time and memory depend on dataset size and GPU.

## Run the worker

Set `RIKSDO_VIDEO_CHECKPOINT=checkpoints/riksdo-video-v0.pt` and optionally
`RIKSDO_VIDEO_WORKER_TOKEN`, then:

    uvicorn worker:app --host 0.0.0.0 --port 8091

Configure the existing AI gateway's `RIKSDO_VIDEO_WORKER_URL` to this worker
and `RIKSDO_VIDEO_WORKER_URL_TOKEN` to the same token. Keep the worker and
checkpoint on persistent storage; the Render free filesystem is ephemeral.

## Current limitations

- Small 64x64, 8-frame output only.
- Hashed word IDs are a basic conditioning baseline, not a language encoder.
- Worker v0 runs inference synchronously and stores job state in memory.
- No checkpoint is included in Git; train one from licensed data.
- Do not advertise cinematic generation or production readiness until a trained
  checkpoint, durable job queue, persistent media storage, and quality tests exist.
