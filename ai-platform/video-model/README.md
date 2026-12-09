# RIKSDO Video v0 — native model prototype

This folder contains an original, randomly initialized, text-conditioned 3D diffusion research model. It does not call a hosted inference API or use FFmpeg storyboards as AI footage.

## Honest capability boundary

The current baseline learns from 8 RGB frames at 64x64 with hashed-token text conditioning. It is not comparable to commercial cinematic text-to-video systems. It has no pretrained weights and no trained checkpoint. A meaningful model needs a large, diverse, correctly captioned and legally usable video dataset, repeated GPU training, evaluation, and a much stronger architecture.

## Prepare a dataset

1. Collect video clips that you own or have explicit permission to use for machine-learning training. Do not assume that a video being publicly viewable means it can be used for training.
2. Put source files in a folder, for example `raw-videos/`.
3. Copy `dataset-manifest.example.csv` to `dataset-manifest.csv` and add one row per clip. Captions must describe the actual visible scene and motion. Record the license/permission basis and source.
4. Install this folder's Python requirements in a Python environment with PyTorch available.
5. Run:

       python prepare_dataset.py --videos raw-videos --manifest dataset-manifest.csv --output training-data

The script validates each row, samples 8 frames uniformly across each clip, resizes to 64x64, normalizes RGB to [-1, 1], and writes paired `.pt` and `.txt` files into `training-data/train/` and `training-data/validation/`. It also writes `training-data/dataset-index.csv` with rights/source metadata. Invalid rows are skipped and reported.

For a small smoke-test set with the default validation split, use at least 3 clips. This is only enough to verify the pipeline, not to train a useful generative model. For real research, use thousands or more varied clips with accurate captions, after verifying each source's license and terms.

## Train

Train on the generated training split and evaluate validation loss after each epoch:

    python train.py --data training-data/train --validation-data training-data/validation --epochs 20 --steps 100

The trainer prints training and validation noise-prediction losses and saves resumable checkpoints. Continue an interrupted run with `--resume`. Use `--no-validation` only when no validation directory exists.

Training needs a supported PyTorch environment. CUDA GPU training is strongly preferred; phone-only CPU training is not a practical route to a realistic video model. Three clips only verify that the pipeline runs; they cannot teach general-purpose video generation.

## Run the worker

Set `RIKSDO_VIDEO_CHECKPOINT=checkpoints/riksdo-video-v0.pt` and optionally `RIKSDO_VIDEO_WORKER_TOKEN`, then:

    uvicorn worker:app --host 0.0.0.0 --port 8091

Configure the existing AI gateway's `RIKSDO_VIDEO_WORKER_URL` to this worker and `RIKSDO_VIDEO_WORKER_URL_TOKEN` to the same token. Keep the worker and checkpoint on persistent storage; the Render free filesystem is ephemeral.

## Current limitations

- Small 64x64, 8-frame output only.
- Hashed word IDs are a basic conditioning baseline, not a language encoder.
- Training drops text conditioning for 10% of examples and inference supports classifier-free guidance (default scale 1.5, bounded 0–5). This is an experimental conditioning technique, not evidence of prompt accuracy or cinematic quality.
- Worker v0 runs inference synchronously and stores job state in memory.
- No training videos or checkpoint are included in Git.
- Do not advertise cinematic generation or production readiness until a trained checkpoint, durable job queue, persistent media storage, and quality tests exist.
