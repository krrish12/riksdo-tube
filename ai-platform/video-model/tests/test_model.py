import sys
from pathlib import Path

import torch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from model import RiksdoVideoDiffusion, tokenize


def test_text_conditioned_denoiser_preserves_video_shape():
    model = RiksdoVideoDiffusion(width=32, cond_dim=64)
    video = torch.randn(2, 3, 8, 64, 64)
    timesteps = torch.tensor([2, 7])
    tokens = torch.cat([tokenize("a red car driving", torch.device("cpu"))] * 2)
    prediction = model(video, timesteps, tokens)
    assert prediction.shape == video.shape


def test_tokenizer_returns_fixed_length_ids():
    ids = tokenize("cinematic sunrise over mountains", torch.device("cpu"))
    assert ids.shape == (1, 32)
    assert ids.dtype == torch.long


def test_guided_sampler_returns_valid_video_tensor():
    from model import sample_video

    model = RiksdoVideoDiffusion(width=32, cond_dim=64)
    clip = sample_video(model, "a small boat on a lake", steps=2,
                        frames=2, size=16, guidance_scale=1.5, device="cpu")
    assert clip.shape == (1, 3, 2, 16, 16)
    assert torch.isfinite(clip).all()
