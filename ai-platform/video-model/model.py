"""RIKSDO Video v0: a small text-conditioned pixel-space video diffusion model.

This is an original train-from-scratch baseline, not a pretrained cinematic model.
It is intentionally small (8 frames at 64x64) so the architecture can be tested
before scaling. Text is represented by a deterministic hashed token embedding.
"""
from __future__ import annotations

import hashlib
import math

import torch
from torch import nn


VOCAB_SIZE = 8192
MAX_TOKENS = 32


def tokenize(prompt: str, device: torch.device) -> torch.Tensor:
    words = prompt.lower().split()[:MAX_TOKENS] or ["video"]
    ids = []
    for word in words:
        digest = hashlib.sha256(word.encode("utf-8")).digest()
        ids.append(int.from_bytes(digest[:4], "big") % VOCAB_SIZE)
    ids.extend([0] * (MAX_TOKENS - len(ids)))
    return torch.tensor(ids, dtype=torch.long, device=device).unsqueeze(0)


class ResidualBlock3D(nn.Module):
    def __init__(self, channels: int, cond_dim: int):
        super().__init__()
        self.norm1 = nn.GroupNorm(8, channels)
        self.conv1 = nn.Conv3d(channels, channels, 3, padding=1)
        self.norm2 = nn.GroupNorm(8, channels)
        self.conv2 = nn.Conv3d(channels, channels, 3, padding=1)
        self.condition = nn.Linear(cond_dim, channels * 2)

    def forward(self, x: torch.Tensor, condition: torch.Tensor) -> torch.Tensor:
        scale, shift = self.condition(condition).chunk(2, dim=1)
        h = self.conv1(torch.nn.functional.silu(self.norm1(x)))
        h = self.norm2(h)
        h = h * (1 + scale[:, :, None, None, None]) + shift[:, :, None, None, None]
        h = self.conv2(torch.nn.functional.silu(h))
        return x + h


class RiksdoVideoDiffusion(nn.Module):
    """Compact conditional 3D U-Net-style denoiser trained from random init."""

    def __init__(self, width: int = 64, cond_dim: int = 256, vocab_size: int = VOCAB_SIZE):
        super().__init__()
        self.token_embedding = nn.Embedding(vocab_size, cond_dim, padding_idx=0)
        self.time_mlp = nn.Sequential(nn.Linear(cond_dim, cond_dim), nn.SiLU(), nn.Linear(cond_dim, cond_dim))
        self.input = nn.Conv3d(3, width, 3, padding=1)
        self.down = nn.Conv3d(width, width * 2, 4, stride=2, padding=1)
        self.middle1 = ResidualBlock3D(width * 2, cond_dim)
        self.middle2 = ResidualBlock3D(width * 2, cond_dim)
        self.up = nn.ConvTranspose3d(width * 2, width, 4, stride=2, padding=1)
        self.output_block = ResidualBlock3D(width, cond_dim)
        self.output = nn.Conv3d(width, 3, 3, padding=1)
        self.width = width
        self.cond_dim = cond_dim

    def condition(self, tokens: torch.Tensor, timesteps: torch.Tensor) -> torch.Tensor:
        text = self.token_embedding(tokens).mean(dim=1)
        half = self.cond_dim // 2
        frequencies = torch.exp(
            -math.log(10000) * torch.arange(half, device=timesteps.device).float() / max(half - 1, 1)
        )
        angles = timesteps.float().unsqueeze(1) * frequencies.unsqueeze(0)
        time = torch.cat([angles.sin(), angles.cos()], dim=1)
        if time.shape[1] < self.cond_dim:
            time = torch.nn.functional.pad(time, (0, self.cond_dim - time.shape[1]))
        return text + self.time_mlp(time[:, : self.cond_dim])

    def forward(self, noisy_video: torch.Tensor, timesteps: torch.Tensor, tokens: torch.Tensor) -> torch.Tensor:
        condition = self.condition(tokens, timesteps)
        x = self.input(noisy_video)
        skip = x
        x = self.down(x)
        x = self.middle1(x, condition)
        x = self.middle2(x, condition)
        x = self.up(x)
        if x.shape[-3:] != skip.shape[-3:]:
            x = torch.nn.functional.interpolate(x, size=skip.shape[-3:], mode="trilinear", align_corners=False)
        x = x + skip
        x = self.output_block(x, condition)
        return self.output(torch.nn.functional.silu(x))


def diffusion_schedule(steps: int, device: torch.device):
    beta = torch.linspace(1e-4, 0.02, steps, device=device)
    alpha = 1.0 - beta
    alpha_bar = torch.cumprod(alpha, dim=0)
    return beta, alpha, alpha_bar


@torch.no_grad()
def sample_video(model: RiksdoVideoDiffusion, prompt: str, *, steps: int = 50,
                 frames: int = 8, size: int = 64, guidance_scale: float = 1.5,
                 device: str | torch.device = "cpu") -> torch.Tensor:
    device = torch.device(device)
    model.eval().to(device)
    if not 0.0 <= guidance_scale <= 5.0:
        raise ValueError("guidance_scale must be between 0 and 5")
    tokens = tokenize(prompt, device)
    unconditional_tokens = torch.zeros_like(tokens)
    video = torch.randn(1, 3, frames, size, size, device=device)
    beta, alpha, alpha_bar = diffusion_schedule(steps, device)
    for index in reversed(range(steps)):
        t = torch.full((1,), index, device=device, dtype=torch.long)
        conditional_noise = model(video, t, tokens)
        if guidance_scale == 1.0:
            predicted_noise = conditional_noise
        else:
            unconditional_noise = model(video, t, unconditional_tokens)
            predicted_noise = unconditional_noise + guidance_scale * (conditional_noise - unconditional_noise)
        a = alpha[index]
        ab = alpha_bar[index]
        video = (video - (1 - a) / torch.sqrt(1 - ab) * predicted_noise) / torch.sqrt(a)
        if index:
            video = video + torch.sqrt(beta[index]) * torch.randn_like(video)
    return video.clamp(-1, 1).cpu()
