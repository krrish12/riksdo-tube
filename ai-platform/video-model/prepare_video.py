"""Convert one licensed source video into an RIKSDO training sample."""
from __future__ import annotations

import argparse
from pathlib import Path

import imageio.v2 as imageio
import numpy as np
import torch
import torch.nn.functional as F


def convert(video_path: Path, caption: str, output_dir: Path, frames: int = 8, size: int = 64):
    reader = imageio.get_reader(str(video_path))
    try:
        count = reader.count_frames()
        if count < 1:
            raise ValueError("Source video contains no readable frames")
        indices = np.linspace(0, count - 1, frames).round().astype(int)
        selected = [torch.from_numpy(np.asarray(reader.get_data(int(i)))[:, :, :3].copy()) for i in indices]
    finally:
        reader.close()
    clip = torch.stack(selected).permute(0, 3, 1, 2).float() / 127.5 - 1.0
    clip = F.interpolate(clip, size=(size, size), mode="bilinear", align_corners=False)
    output_dir.mkdir(parents=True, exist_ok=True)
    stem = video_path.stem
    torch.save(clip.permute(1, 0, 2, 3).contiguous(), output_dir / f"{stem}.pt")
    (output_dir / f"{stem}.txt").write_text(caption.strip(), encoding="utf-8")
    return output_dir / f"{stem}.pt"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--video", required=True, type=Path)
    parser.add_argument("--caption", required=True)
    parser.add_argument("--output", default="training-data", type=Path)
    args = parser.parse_args()
    print(convert(args.video, args.caption, args.output))


if __name__ == "__main__":
    main()
