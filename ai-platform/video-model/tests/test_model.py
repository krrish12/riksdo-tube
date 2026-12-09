import sys
import subprocess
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


def test_diffusion_loss_is_reproducible_with_seeded_generator():
    from model import diffusion_schedule
    from train import diffusion_loss

    model = RiksdoVideoDiffusion(width=32, cond_dim=64)
    clean = torch.randn(2, 3, 2, 16, 16)
    _, _, alpha_bar = diffusion_schedule(8, torch.device("cpu"))
    first = diffusion_loss(model, clean, ["a moving car", "a quiet lake"],
                          alpha_bar, 8, torch.device("cpu"),
                          torch.Generator().manual_seed(1234))
    second = diffusion_loss(model, clean, ["a moving car", "a quiet lake"],
                            alpha_bar, 8, torch.device("cpu"),
                            torch.Generator().manual_seed(1234))
    assert torch.allclose(first, second)


def test_training_cli_creates_loadable_checkpoint(tmp_path):
    data = tmp_path / "train"
    data.mkdir()
    torch.save(torch.rand(3, 2, 16, 16) * 2 - 1, data / "sample.pt")
    (data / "sample.txt").write_text("a test clip", encoding="utf-8")
    checkpoint = tmp_path / "checkpoint.pt"
    script = Path(__file__).resolve().parents[1] / "train.py"
    subprocess.run([
        sys.executable, str(script), "--data", str(data), "--no-validation",
        "--output", str(checkpoint), "--epochs", "1", "--batch-size", "1",
        "--steps", "2", "--width", "8", "--cond-dim", "16"
    ], check=True, capture_output=True, text=True, timeout=180)
    payload = torch.load(checkpoint, map_location="cpu", weights_only=True)
    assert payload["format"] == "riksdo-video-v0"
    assert payload["epoch"] == 1
    assert payload["model_config"] == {"width": 8, "cond_dim": 16}
    restored = RiksdoVideoDiffusion(**payload["model_config"])
    restored.load_state_dict(payload["model"])
