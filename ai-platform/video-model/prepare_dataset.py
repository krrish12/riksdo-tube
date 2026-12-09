"""Prepare a captioned, rights-documented video dataset for RIKSDO Video v0.

CSV columns: video,caption,rights,source
- video: path relative to --videos, or absolute path
- caption: concise factual description of visible motion and scene
- rights: e.g. owned, licensed, CC-BY-4.0, CC0
- source: optional origin URL or rights note

The script never downloads videos. You must obtain and verify permission yourself.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import random
from pathlib import Path

import imageio.v2 as imageio
import numpy as np
import torch
import torch.nn.functional as F

SUPPORTED = {".mp4", ".mov", ".mkv", ".avi", ".webm"}


def convert_one(video_path: Path, caption: str, destination: Path, frames: int, size: int):
    reader = imageio.get_reader(str(video_path))
    try:
        count = reader.count_frames()
        if count < frames:
            raise ValueError(f"needs at least {frames} frames; found {count}")
        indices = np.linspace(0, count - 1, frames).round().astype(int)
        selected = []
        for index in indices:
            frame = np.asarray(reader.get_data(int(index)))
            if frame.ndim != 3 or frame.shape[2] < 3:
                raise ValueError(f"invalid RGB frame at index {index}")
            selected.append(torch.from_numpy(frame[:, :, :3].copy()))
    finally:
        reader.close()

    clip = torch.stack(selected).permute(0, 3, 1, 2).float() / 127.5 - 1.0
    clip = F.interpolate(clip, size=(size, size), mode="bilinear", align_corners=False)
    destination.mkdir(parents=True, exist_ok=True)
    torch.save(clip.permute(1, 0, 2, 3).contiguous(), destination / f"{video_path.stem}.pt")
    (destination / f"{video_path.stem}.txt").write_text(caption.strip(), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--videos", required=True, type=Path, help="Folder containing source videos")
    parser.add_argument("--manifest", required=True, type=Path, help="CSV with video,caption,rights,source columns")
    parser.add_argument("--output", default=Path("training-data"), type=Path)
    parser.add_argument("--frames", type=int, default=8)
    parser.add_argument("--size", type=int, default=64)
    parser.add_argument("--val-ratio", type=float, default=0.1)
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()

    if not 0 <= args.val_ratio < 0.5:
        parser.error("--val-ratio must be between 0 and 0.5")
    if args.frames < 2 or args.size < 16:
        parser.error("--frames must be >=2 and --size must be >=16")
    if not args.manifest.is_file():
        parser.error(f"Manifest not found: {args.manifest}")

    with args.manifest.open(newline="", encoding="utf-8-sig") as handle:
        rows = list(csv.DictReader(handle))
    required = {"video", "caption", "rights"}
    if not rows or not required.issubset(rows[0].keys()):
        parser.error("CSV must contain video,caption,rights columns and at least one row")

    valid = []
    for line, row in enumerate(rows, start=2):
        name, caption, rights = (row.get(k, "").strip() for k in ("video", "caption", "rights"))
        path = Path(name)
        if not path.is_absolute():
            path = args.videos / path
        if not name or not caption or not rights:
            print(f"SKIP row {line}: video, caption and rights are required")
            continue
        if path.suffix.lower() not in SUPPORTED or not path.is_file():
            print(f"SKIP row {line}: missing or unsupported video: {path}")
            continue
        digest = hashlib.sha256(str(path.resolve()).encode()).hexdigest()[:10]
        valid.append((path, caption, rights, row.get("source", "").strip(), digest))

    if len(valid) < 2:
        parser.error("Need at least 2 valid, captioned, rights-documented videos")

    random.Random(args.seed).shuffle(valid)
    val_count = max(1, round(len(valid) * args.val_ratio)) if args.val_ratio else 0
    validation, training = valid[:val_count], valid[val_count:]
    records = []
    for split, items in (("train", training), ("validation", validation)):
        for path, caption, rights, source, digest in items:
            # Hash avoids collisions when two source folders contain the same filename.
            safe_stem = f"{path.stem[:48]}-{digest}"
            target = args.output / split
            try:
                convert_one(path, caption, target, args.frames, args.size)
                old_pt = target / f"{path.stem}.pt"
                old_txt = target / f"{path.stem}.txt"
                new_pt, new_txt = target / f"{safe_stem}.pt", target / f"{safe_stem}.txt"
                old_pt.replace(new_pt)
                old_txt.replace(new_txt)
                records.append({"split": split, "file": safe_stem, "rights": rights, "source": source})
                print(f"OK {split}: {path.name}")
            except Exception as exc:
                print(f"FAIL {path}: {exc}")

    args.output.mkdir(parents=True, exist_ok=True)
    with (args.output / "dataset-index.csv").open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=["split", "file", "rights", "source"])
        writer.writeheader()
        writer.writerows(records)

    train_count = sum(r["split"] == "train" for r in records)
    val_count = sum(r["split"] == "validation" for r in records)
    print(f"Prepared {len(records)} clips: train={train_count}, validation={val_count}")
    if train_count < 2:
        raise SystemExit("Not enough successfully prepared training clips.")


if __name__ == "__main__":
    main()
