#!/usr/bin/env python3
"""Turns the Beat This! spectrograms and annotations into training files, with the teacher's answers beside them.

usage: prepare.py DATA [SET ...]

Each SET leaves DATA/SET.u8 (uint8 spectrograms), SET.json (where each song is, and its beats) and SET.teacher.npy.
"""

import io
import json
import subprocess
import sys
import zipfile
from pathlib import Path

import numpy as np
import torch
from beat_this.inference import load_model

from model import BINS, FRAMES

RECORD = "https://zenodo.org/api/records/13922116/files/{}.zip/content"
SETS = "gtzan hjdb hainsworth simac ballroom beatles tapcorrect smc guitarset jaah rwc harmonix filosax".split()
# The published pitch and tempo variants we train on.
VARIANTS = ["", "_ts-16", "_ts-8", "_ts8", "_ts16", "_ps-4", "_ps-2", "_ps2", "_ps5"]
LEVELS = 25.5  # uint8 steps per unit of the log-mel spectrogram
BORDER = 6  # frames at a block's edge that the block next to it answers better


def fetch(url, directory):
    archive = directory / "download.zip"
    subprocess.check_call(["curl", "-fL", "--retry", "8", "-C", "-", "-o", archive, url])
    with zipfile.ZipFile(archive) as contents:
        contents.extractall(directory)
    archive.unlink()


def convert(name, data, annotations):
    fetch(RECORD.format(name), data)
    source = data / f"{name}.npz"
    folder = annotations / name
    split_file = folder / "single.split"
    lines = split_file.read_text().splitlines() if split_file.exists() else []
    split = dict(line.split("\t") for line in lines)
    index = []
    position = 0
    with zipfile.ZipFile(source) as songs, open(data / f"{name}.u8", "wb") as output:
        names = set(songs.namelist())
        for song in sorted({entry.split("/")[0] for entry in names}):
            path = folder / "annotations" / "beats" / f"{song}.beats"
            if not path.exists():
                continue
            beats = np.loadtxt(path, ndmin=2)
            if len(beats) < 4:
                continue
            for variant in VARIANTS:
                entry = f"{song}/track{variant}.npy"
                if entry not in names:
                    continue
                spectrogram = np.load(io.BytesIO(songs.read(entry))).astype(np.float32)
                levels = np.clip(np.rint(spectrogram * LEVELS), 0, 255).astype(np.uint8)
                output.write(levels.tobytes())
                speed = 1 + int(variant[3:]) / 100 if variant.startswith("_ts") else 1
                index.append(
                    dict(
                        song=song,
                        variant=variant,
                        position=position,
                        frames=len(levels),
                        split=split.get(song, "train"),
                        beats=(beats[:, 0] / speed).round(4).tolist(),
                        # Where each beat falls in its bar, from 1; some sets only mark beats.
                        numbers=beats[:, 1].astype(int).tolist() if beats.shape[1] > 1 else None,
                    )
                )
                position += len(levels)
    (data / f"{name}.json").write_text(json.dumps(index))
    source.unlink()


def cut(spectrogram, starts):
    """Blocks of a song as the app cuts them, with silence outside the song."""
    blocks = np.zeros((len(starts), FRAMES, BINS), np.uint8)
    for block, start in zip(blocks, starts):
        first, last = max(0, start), min(len(spectrogram), start + FRAMES)
        block[first - start : last - start] = spectrogram[first:last]
    return torch.from_numpy(blocks).cuda(non_blocking=True).float() / LEVELS


def answer(network, spectrogram):
    """The logits of a whole song, from overlapping blocks."""
    frames = len(spectrogram)
    starts = list(range(-BORDER, frames - BORDER, FRAMES - 2 * BORDER))
    logits = np.full((frames, 2), -20, np.float32)
    for batch in (starts[i : i + 8] for i in range(0, len(starts), 8)):
        with torch.inference_mode(), torch.autocast("cuda", torch.float16):
            outputs = network(cut(spectrogram, batch)).float().cpu().numpy()
        for output, start in zip(outputs, batch):
            first, last = start + BORDER, min(frames, start + FRAMES - BORDER)
            logits[first:last] = output[BORDER : BORDER + last - first]
    return logits


def label(name, data, teacher):
    index = json.loads((data / f"{name}.json").read_text())
    spectrograms = np.memmap(data / f"{name}.u8", np.uint8, "r").reshape(-1, BINS)

    def network(blocks):
        output = teacher(blocks)
        return torch.stack([output["beat"], output["downbeat"]], -1)

    logits = [answer(network, spectrograms[e["position"] : e["position"] + e["frames"]]) for e in index]
    np.save(data / f"{name}.teacher.npy", np.concatenate(logits).astype(np.float16))


def main():
    data = Path(sys.argv[1])
    data.mkdir(parents=True, exist_ok=True)
    annotations = data / "beat_this_annotations-1.0"
    if not annotations.exists():
        fetch(RECORD.format("beat_this_annotations"), data)
    teacher = load_model("final0", "cuda").eval()
    for name in sys.argv[2:] or SETS:
        if not (data / f"{name}.json").exists():
            convert(name, data, annotations)
        if not (data / f"{name}.teacher.npy").exists():
            label(name, data, teacher)
        print(name, "ready", flush=True)


if __name__ == "__main__":
    main()
