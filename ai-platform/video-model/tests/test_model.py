import torch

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
