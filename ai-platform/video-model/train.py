"""Train RIKSDO Video v0 from clips you own or are licensed to use.

Each .pt file contains [3, frames, height, width] RGB values in [-1, 1]
and a sibling .txt caption. Supports multi-GPU DataParallel and resumable
epoch checkpoints for time-limited free GPU sessions.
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
    parser.add_argument("--batch-size", type=int, default=2)
    parser.add_argument("--lr", type=float, default=1e-4)
    parser.add_argument("--steps", type=int, default=100)
    parser.add_argument("--resume", action="store_true")
    args = parser.parse_args()

    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    gpu_count = torch.cuda.device_count() if device.type == "cuda" else 0
    print(f"device={device} gpu_count={gpu_count}")
    dataset = ClipDataset(Path(args.data))
    loader = DataLoader(dataset, batch_size=args.batch_size, shuffle=True, num_workers=2 if gpu_count else 0,
                        pin_memory=bool(gpu_count), drop_last=(len(dataset) >= args.batch_size))
    core = RiksdoVideoDiffusion().to(device)
    optimizer = torch.optim.AdamW(core.parameters(), lr=args.lr)
    output = Path(args.output)
    start_epoch = 0
    if args.resume and output.is_file():
        saved = torch.load(output, map_location=device, weights_only=True)
        core.load_state_dict(saved["model"])
        if "optimizer" in saved:
            optimizer.load_state_dict(saved["optimizer"])
        start_epoch = int(saved.get("epoch", 0))
        print(f"Resuming from completed epoch {start_epoch}")
    model = torch.nn.DataParallel(core) if gpu_count > 1 else core
    _, _, alpha_bar = diffusion_schedule(args.steps, device)
    scaler = torch.amp.GradScaler("cuda", enabled=bool(gpu_count))

    for epoch in range(start_epoch, args.epochs):
        model.train()
        total = 0.0
        for clean, prompts in loader:
            clean = clean.to(device, non_blocking=bool(gpu_count))
            batch = clean.shape[0]
            t = torch.randint(0, args.steps, (batch,), device=device)
            noise = torch.randn_like(clean)
            a_bar = alpha_bar[t].view(batch, 1, 1, 1, 1)
            noisy = torch.sqrt(a_bar) * clean + torch.sqrt(1 - a_bar) * noise
            tokens = torch.cat([tokenize(prompt, device) for prompt in prompts], dim=0)
            optimizer.zero_grad(set_to_none=True)
            with torch.autocast(device_type=device.type, dtype=torch.float16, enabled=bool(gpu_count)):
                prediction = model(noisy, t, tokens)
                loss = F.mse_loss(prediction.float(), noise.float())
            scaler.scale(loss).backward()
            scaler.unscale_(optimizer)
            torch.nn.utils.clip_grad_norm_(core.parameters(), 1.0)
            scaler.step(optimizer)
            scaler.update()
            total += loss.item()
        mean_loss = total / max(1, len(loader))
        print(f"epoch={epoch + 1}/{args.epochs} loss={mean_loss:.6f}")
        output.parent.mkdir(parents=True, exist_ok=True)
        torch.save({"model": core.state_dict(), "optimizer": optimizer.state_dict(),
                    "epoch": epoch + 1, "steps": args.steps, "format": "riksdo-video-v0"}, output)
        print(f"Saved resumable checkpoint: {output}")

    print(f"Training complete: {output}")


if __name__ == "__main__":
    main()
