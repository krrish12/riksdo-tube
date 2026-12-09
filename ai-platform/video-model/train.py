"""Train RIKSDO Video v0 from clips you own or are licensed to use.

Prepare the dataset first with prepare_dataset.py. Each .pt file must contain
a float tensor [3, frames, height, width] normalized to [-1, 1] and a prompt
string in a sibling .txt file with the same basename.
"""
from __future__ import annotations

import argparse
from pathlib import Path

import torch
import torch.nn.functional as F
from torch.utils.data import Dataset, DataLoader

from model import RiksdoVideoDiffusion, diffusion_schedule, tokenize


class ClipDataset(Dataset):
    def __init__(self, directory: Path):
        self.files = sorted(directory.glob("*.pt"))
        if not self.files:
            raise ValueError(f"No .pt training clips found in {directory}")

    def __len__(self):
        return len(self.files)

    def __getitem__(self, index):
        path = self.files[index]
        video = torch.load(path, map_location="cpu", weights_only=True).float()
        if video.ndim != 4 or video.shape[0] != 3:
            raise ValueError(f"{path} must contain [3,T,H,W], got {tuple(video.shape)}")
        prompt_path = path.with_suffix(".txt")
        prompt = prompt_path.read_text(encoding="utf-8").strip() if prompt_path.exists() else "video scene"
        video = F.interpolate(video.permute(1, 0, 2, 3), size=(64, 64), mode="bilinear", align_corners=False)
        video = video[:8]
        if video.shape[0] < 8:
            video = torch.cat([video, video[-1:].repeat(8 - video.shape[0], 1, 1, 1)])
        return video.permute(1, 0, 2, 3).clamp(-1, 1), prompt


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", default="training-data")
    parser.add_argument("--output", default="checkpoints/riksdo-video-v0.pt")
    parser.add_argument("--epochs", type=int, default=20)
    parser.add_argument("--batch-size", type=int, default=1)
    parser.add_argument("--lr", type=float, default=1e-4)
    parser.add_argument("--steps", type=int, default=100)
    args = parser.parse_args()

    device = "cuda" if torch.cuda.is_available() else "cpu"
    dataset = ClipDataset(Path(args.data))
    loader = DataLoader(dataset, batch_size=args.batch_size, shuffle=True, num_workers=0)
    model = RiksdoVideoDiffusion().to(device)
    optimizer = torch.optim.AdamW(model.parameters(), lr=args.lr)
    beta, _, alpha_bar = diffusion_schedule(args.steps, torch.device(device))

    for epoch in range(args.epochs):
        model.train()
        total = 0.0
        for clean, prompts in loader:
            clean = clean.to(device)
            batch = clean.shape[0]
            t = torch.randint(0, args.steps, (batch,), device=device)
            noise = torch.randn_like(clean)
            a_bar = alpha_bar[t].view(batch, 1, 1, 1, 1)
            noisy = torch.sqrt(a_bar) * clean + torch.sqrt(1 - a_bar) * noise
            tokens = torch.cat([tokenize(prompt, torch.device(device)) for prompt in prompts], dim=0)
            prediction = model(noisy, t, tokens)
            loss = F.mse_loss(prediction, noise)
            optimizer.zero_grad(set_to_none=True)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optimizer.step()
            total += loss.item()
        print(f"epoch={epoch + 1}/{args.epochs} loss={total / max(1, len(loader)):.6f}")

    output = Path(args.output)
    output.parent.mkdir(parents=True, exist_ok=True)
    torch.save({"model": model.cpu().state_dict(), "steps": args.steps, "format": "riksdo-video-v0"}, output)
    print(f"Saved RIKSDO model checkpoint: {output}")


if __name__ == "__main__":
    main()
