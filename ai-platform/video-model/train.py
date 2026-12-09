"""Train RIKSDO Video v0 from clips you own or are licensed to use.

Each .pt file contains [3, frames, height, width] RGB values in [-1, 1]
and a sibling .txt caption. Supports multi-GPU DataParallel, validation-loss
reporting, and resumable epoch checkpoints.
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
            raise ValueError(f"No .pt clips found in {directory}")

    def __len__(self):
        return len(self.files)

    def __getitem__(self, index):
        path = self.files[index]
        video = torch.load(path, map_location="cpu", weights_only=True).float()
        if video.ndim != 4 or video.shape[0] != 3:
            raise ValueError(f"{path} must contain [3,T,H,W], got {tuple(video.shape)}")
        prompt_path = path.with_suffix(".txt")
        prompt = prompt_path.read_text(encoding="utf-8").strip() if prompt_path.exists() else "video scene"
        if not prompt:
            raise ValueError(f"{prompt_path} is empty")
        video = F.interpolate(video.permute(1, 0, 2, 3), size=(64, 64),
                              mode="bilinear", align_corners=False)
        video = video[:8]
        if video.shape[0] < 8:
            video = torch.cat([video, video[-1:].repeat(8 - video.shape[0], 1, 1, 1)])
        return video.permute(1, 0, 2, 3).clamp(-1, 1), prompt


def diffusion_loss(model, clean, prompts, alpha_bar, steps, device, generator=None):
    clean = clean.to(device)
    batch = clean.shape[0]
    t = torch.randint(0, steps, (batch,), device=device, generator=generator)
    noise = torch.randn(clean.shape, device=device, dtype=clean.dtype, generator=generator)
    a_bar = alpha_bar[t].view(batch, 1, 1, 1, 1)
    noisy = torch.sqrt(a_bar) * clean + torch.sqrt(1 - a_bar) * noise
    tokens = torch.cat([tokenize(prompt, device) for prompt in prompts], dim=0)
    drop_text = torch.rand((batch, 1), device=device, generator=generator) < 0.1
    tokens = tokens.masked_fill(drop_text, 0)
    prediction = model(noisy, t, tokens)
    return F.mse_loss(prediction.float(), noise.float())


@torch.no_grad()
def evaluate(model, loader, alpha_bar, steps, device):
    model.eval()
    total = 0.0
    batches = 0
    generator = torch.Generator(device=device).manual_seed(20261209)
    for clean, prompts in loader:
        loss = diffusion_loss(model, clean, prompts, alpha_bar, steps, device, generator)
        total += loss.item()
        batches += 1
    return total / max(1, batches)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", default="training-data/train")
    parser.add_argument("--validation-data", default="training-data/validation")
    parser.add_argument("--no-validation", action="store_true")
    parser.add_argument("--output", default="checkpoints/riksdo-video-v0.pt")
    parser.add_argument("--epochs", type=int, default=20)
    parser.add_argument("--batch-size", type=int, default=2)
    parser.add_argument("--lr", type=float, default=1e-4)
    parser.add_argument("--steps", type=int, default=100)
    parser.add_argument("--width", type=int, default=64)
    parser.add_argument("--cond-dim", type=int, default=256)
    parser.add_argument("--resume", action="store_true")
    args = parser.parse_args()

    if args.epochs < 1 or args.batch_size < 1 or args.steps < 2:
        parser.error("epochs and batch-size must be positive; steps must be >= 2")
    if args.width < 8 or args.width % 8 or args.cond_dim < 2 or args.cond_dim % 2:
        parser.error("width must be >=8 and divisible by 8; cond-dim must be even and >=2")

    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    gpu_count = torch.cuda.device_count() if device.type == "cuda" else 0
    print(f"device={device} gpu_count={gpu_count}")
    if device.type == "cpu":
        print("WARNING: CPU mode is for pipeline tests only; realistic video training is not practical.")

    dataset = ClipDataset(Path(args.data))
    loader = DataLoader(dataset, batch_size=args.batch_size, shuffle=True,
                        num_workers=2 if gpu_count else 0, pin_memory=bool(gpu_count),
                        drop_last=(len(dataset) >= args.batch_size))
    validation_loader = None
    if not args.no_validation:
        validation_dataset = ClipDataset(Path(args.validation_data))
        validation_loader = DataLoader(validation_dataset, batch_size=args.batch_size,
                                        shuffle=False, num_workers=2 if gpu_count else 0)

    config = {"width": args.width, "cond_dim": args.cond_dim}
    core = RiksdoVideoDiffusion(**config).to(device)
    optimizer = torch.optim.AdamW(core.parameters(), lr=args.lr)
    output = Path(args.output)
    start_epoch = 0
    best_validation_loss = float("inf")
    if args.resume and output.is_file():
        saved = torch.load(output, map_location=device, weights_only=True)
        saved_config = saved.get("model_config", {"width": 64, "cond_dim": 256})
        if saved_config != config:
            raise ValueError(f"Checkpoint model_config {saved_config} does not match requested {config}")
        core.load_state_dict(saved["model"])
        if "optimizer" in saved:
            optimizer.load_state_dict(saved["optimizer"])
        start_epoch = int(saved.get("epoch", 0))
        best_validation_loss = float(saved.get("best_validation_loss", float("inf")))
        print(f"Resuming from completed epoch {start_epoch}")

    model = torch.nn.DataParallel(core) if gpu_count > 1 else core
    _, _, alpha_bar = diffusion_schedule(args.steps, device)
    scaler = torch.amp.GradScaler("cuda", enabled=bool(gpu_count))

    for epoch in range(start_epoch, args.epochs):
        model.train()
        total = 0.0
        for clean, prompts in loader:
            clean = clean.to(device, non_blocking=bool(gpu_count))
            optimizer.zero_grad(set_to_none=True)
            with torch.autocast(device_type=device.type, dtype=torch.float16, enabled=bool(gpu_count)):
                loss = diffusion_loss(model, clean, prompts, alpha_bar, args.steps, device)
            scaler.scale(loss).backward()
            scaler.unscale_(optimizer)
            torch.nn.utils.clip_grad_norm_(core.parameters(), 1.0)
            scaler.step(optimizer)
            scaler.update()
            total += loss.item()

        train_loss = total / max(1, len(loader))
        validation_loss = None
        improved = False
        if validation_loader is not None:
            validation_loss = evaluate(model, validation_loader, alpha_bar, args.steps, device)
            improved = validation_loss < best_validation_loss
            best_validation_loss = min(best_validation_loss, validation_loss)
            print(f"epoch={epoch + 1}/{args.epochs} train_loss={train_loss:.6f} "
                  f"validation_loss={validation_loss:.6f} best_validation_loss={best_validation_loss:.6f}")
        else:
            print(f"epoch={epoch + 1}/{args.epochs} train_loss={train_loss:.6f}")

        checkpoint = {"model": core.state_dict(), "model_config": config,
                      "optimizer": optimizer.state_dict(), "epoch": epoch + 1,
                      "steps": args.steps, "best_validation_loss": best_validation_loss,
                      "format": "riksdo-video-v0"}
        output.parent.mkdir(parents=True, exist_ok=True)
        temporary = output.with_suffix(output.suffix + ".tmp")
        torch.save(checkpoint, temporary)
        temporary.replace(output)
        if improved:
            best_output = output.with_name(output.stem + ".best" + output.suffix)
            best_temporary = best_output.with_suffix(best_output.suffix + ".tmp")
            torch.save(checkpoint, best_temporary)
            best_temporary.replace(best_output)
            print(f"Saved best validation checkpoint: {best_output}")
        print(f"Saved resumable checkpoint: {output}")

    print(f"Training run complete: {output}")


if __name__ == "__main__":
    main()
