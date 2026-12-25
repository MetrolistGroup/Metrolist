#!/usr/bin/env python3
"""Trains the Mix model on the files prepare.py wrote, and scores it on GTZAN, which it never sees in training.

usage: train.py DATA CHECKPOINT [--steps N]
"""

import argparse
import copy
import json
import math
import os
import queue
import threading
import time
from pathlib import Path

import numpy as np
import torch
import torch.nn.functional as F

from model import BINS, FRAMES, BeatModel
from prepare import BORDER, LEVELS, SETS, answer

FRAME_RATE = 50
TEST_SET = "gtzan"
BATCH = 64
LEARNING_RATE = 2e-3
WARMUP_STEPS = 500
# Frames without a beat outnumber those with one, and more so for downbeats.
BEAT_WEIGHTS = (19.0, 79.0)
TOLERANCE = 3  # frames a label may be off by


class Songs:
    def __init__(self, data, name):
        self.index = json.loads((data / f"{name}.json").read_text())
        self.spectrograms = np.memmap(data / f"{name}.u8", np.uint8, "r").reshape(-1, BINS)
        self.teacher = np.load(data / f"{name}.teacher.npy", mmap_mode="r")

    def spectrogram(self, entry):
        return self.spectrograms[entry["position"] : entry["position"] + entry["frames"]]


def example(songs, entry, random):
    """One block with the teacher's logits, the labels, and which frames each of them covers."""
    frames = entry["frames"]
    last_start = frames - FRAMES + BORDER
    if random.random() < 0.8:
        start = int(random.integers(-BORDER, max(1 - BORDER, last_start)))
    else:
        start = -BORDER if random.random() < 0.5 else last_start
    first, last = max(0, start), min(frames, start + FRAMES)
    inside = slice(first - start, last - start)
    source = slice(entry["position"] + first, entry["position"] + last)

    spectrogram = np.zeros((FRAMES, BINS), np.uint8)
    teacher = np.full((FRAMES, 2), -20, np.float32)
    known = np.zeros((FRAMES, 2), np.float32)
    labels = np.zeros((FRAMES, 2), np.float32)
    spectrogram[inside] = songs.spectrograms[source]
    teacher[inside] = songs.teacher[source]
    known[inside] = 1

    beats = np.array(entry["beats"])
    beat_frames = np.rint(beats * FRAME_RATE).astype(int) - start
    visible = (beat_frames >= 0) & (beat_frames < FRAMES)
    labels[beat_frames[visible], 0] = 1
    labelled = known.copy()
    if entry["numbers"] is None:
        labelled[:, 1] = 0
    else:
        labels[beat_frames[visible & (np.array(entry["numbers"]) == 1)], 1] = 1
    # Annotations often start late or stop early.
    margin = FRAME_RATE // 2
    labelled[: max(0, int(beats[0] * FRAME_RATE) - start - margin)] = 0
    labelled[max(0, int(beats[-1] * FRAME_RATE) - start + margin) :] = 0

    shift = int(random.integers(-3, 4)) if random.random() < 0.3 else 0
    if shift:
        spectrogram = np.roll(spectrogram, shift, 1)
        spectrogram[:, slice(0, shift) if shift > 0 else slice(shift, None)] = 0
    if random.random() < 0.4:
        length = int(random.integers(10, 150))
        gap = int(random.integers(0, FRAMES - length))
        spectrogram[gap : gap + length] = 0
    if random.random() < 0.3:
        length = int(random.integers(4, 24))
        gap = int(random.integers(0, BINS - length))
        spectrogram[:, gap : gap + length] = 0
    level = np.float32(random.uniform(-0.6, 0.4))
    return spectrogram, teacher, known, labels, labelled, level


def batches(sets, tracks):
    """Batches from background threads. Long songs come up more often, but not in proportion to their length."""
    chances = np.array([math.sqrt(min(variants[0][1]["frames"], 15000)) for variants in tracks])
    chances /= chances.sum()
    ready = queue.Queue(24)

    def pick(random):
        variants = tracks[random.choice(len(tracks), p=chances)]
        name, entry = variants[random.integers(len(variants)) if random.random() < 0.75 else 0]
        return example(sets[name], entry, random)

    def work(random):
        while True:
            columns = zip(*(pick(random) for _ in range(BATCH)))
            ready.put([torch.from_numpy(np.stack(column)).pin_memory() for column in columns])

    for random in np.random.default_rng().spawn(8):
        threading.Thread(target=work, args=(random,), daemon=True).start()
    while True:
        yield [column.cuda(non_blocking=True) for column in ready.get()]


def spread(x, frames):
    return F.max_pool1d(x.transpose(1, 2), 2 * frames + 1, 1, frames).transpose(1, 2)


def losses(logits, teacher, known, labels, labelled):
    weights = torch.tensor(BEAT_WEIGHTS, device=logits.device) / 2
    likely = torch.sigmoid(teacher)
    soft = F.binary_cross_entropy_with_logits(logits, likely, weight=known * (1 + 2 * weights * likely), reduction="sum")
    # The best frame near a label counts, and the frames around it are not wrong.
    judged = (labels + 1 - spread(labels, 2 * TOLERANCE)).clamp(0, 1) * labelled
    hard = F.binary_cross_entropy_with_logits(
        spread(logits, TOLERANCE), labels, weight=judged, pos_weight=weights, reduction="sum"
    )
    return soft / known.sum() + hard / labelled.sum().clamp(1)


def peaks(logits):
    found = [i for i in np.flatnonzero(logits > 0) if logits[i] >= logits[max(0, i - 3) : i + 4].max()]
    groups = np.split(found, np.flatnonzero(np.diff(found) > 1) + 1) if found else []
    return np.array([group.mean() for group in groups])


def beats_of(logits):
    """Beat and downbeat times, picked as BeatWeave does."""
    beats, downbeats = peaks(logits[:, 0]), peaks(logits[:, 1])
    if not len(beats):
        return beats, beats
    nearest = [beats[np.argmin(abs(beats - downbeat))] for downbeat in downbeats]
    matched = {beat for beat, downbeat in zip(nearest, downbeats) if abs(beat - downbeat) <= TOLERANCE}
    return beats / FRAME_RATE, np.array(sorted(matched)) / FRAME_RATE


def f_measure(truth, found, tolerance=0.07, skipped=5):
    """The usual beat tracking score: hits within 70 ms, without the first five seconds."""
    truth, found = truth[truth >= skipped], found[found >= skipped]
    if not len(truth):
        return None
    hits = i = j = 0
    while i < len(truth) and j < len(found):
        if abs(truth[i] - found[j]) <= tolerance:
            hits, i, j = hits + 1, i + 1, j + 1
        elif truth[i] < found[j]:
            i += 1
        else:
            j += 1
    return 2 * hits / (len(truth) + len(found))


def score(model, examples, longest=3 * 60):
    """Beat and downbeat F-measure, and how often the tempo is within 4%, in percent."""
    model.eval()
    beat_scores, downbeat_scores, tempo_scores = [], [], []
    for songs, entry in examples:
        logits = answer(model, songs.spectrogram(entry)[: longest * FRAME_RATE])
        beats, downbeats = beats_of(logits)
        truth = np.array(entry["beats"])
        heard = truth < len(logits) / FRAME_RATE
        beat_scores.append(f_measure(truth[heard], beats))
        if entry["numbers"] is not None:
            downbeat_scores.append(f_measure(truth[heard & (np.array(entry["numbers"]) == 1)], downbeats))
        gap = np.median(np.diff(truth[heard]))
        tempo_scores.append(len(beats) > 2 and abs(gap / np.median(np.diff(beats)) - 1) < 0.04)
    return [100 * np.mean([s for s in scores if s is not None]) for scores in (beat_scores, downbeat_scores, tempo_scores)]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("data", type=Path)
    parser.add_argument("checkpoint", type=Path)
    parser.add_argument("--steps", type=int, default=40_000)
    parser.add_argument("--config", type=json.loads, default={})
    options = parser.parse_args()
    torch.backends.cudnn.benchmark = True

    sets = {name: Songs(options.data, name) for name in SETS if (options.data / f"{name}.teacher.npy").exists()}
    tracks, held_out = {}, []
    for name, songs in sets.items():
        if name == TEST_SET:
            continue
        for entry in songs.index:
            if entry["split"] != "val":
                tracks.setdefault((name, entry["song"]), []).append((name, entry))
            elif not entry["variant"]:
                held_out.append((songs, entry))
    np.random.default_rng(0).shuffle(held_out)
    print(len(sets), "sets,", len(tracks), "songs,", len(held_out), "held out", flush=True)

    model = BeatModel(**options.config).cuda()
    average = copy.deepcopy(model).eval()
    compiled = torch.compile(model)
    weights = [p for p in model.parameters() if p.ndim > 1]
    others = [p for p in model.parameters() if p.ndim <= 1]
    groups = [dict(params=weights, weight_decay=0.02), dict(params=others, weight_decay=0)]
    optimizer = torch.optim.AdamW(groups, lr=LEARNING_RATE, fused=True)
    scaler = torch.amp.GradScaler()
    started = time.monotonic()
    losses_seen = []

    for step, batch in zip(range(1, options.steps + 1), batches(sets, list(tracks.values()))):
        warmup = min(1, step / WARMUP_STEPS)
        decay = 0.5 + 0.5 * math.cos(math.pi * step / options.steps)
        for group in optimizer.param_groups:
            group["lr"] = LEARNING_RATE * warmup * decay + 1e-5
        spectrogram, teacher, known, labels, labelled, level = batch
        spectrogram = spectrogram.float() / LEVELS
        louder = (spectrogram + level[:, None, None]).clamp(0)
        spectrogram = torch.where(spectrogram > 0.05, louder, spectrogram)

        model.train()
        with torch.autocast("cuda", torch.float16):
            logits = compiled(spectrogram)
        loss = losses(logits.float(), teacher, known, labels, labelled)
        optimizer.zero_grad(set_to_none=True)
        scaler.scale(loss).backward()
        scaler.unscale_(optimizer)
        torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
        scaler.step(optimizer)
        scaler.update()
        losses_seen.append(loss.detach())

        with torch.no_grad():
            keep = min(0.999, step / (step + 20))
            for kept, new in zip(average.state_dict().values(), model.state_dict().values()):
                kept.lerp_(new, 1 - keep) if kept.is_floating_point() else kept.copy_(new)

        if step % 2000 == 0 or step == options.steps:
            torch.save(dict(config=model.config, weights=average.state_dict()), options.checkpoint)
            beat, downbeat, tempo = score(average, held_out[:250])
            print(
                f"step {step}, {time.monotonic() - started:.0f} s, loss {torch.stack(losses_seen).mean():.4f}, "
                f"held out: beat {beat:.1f}, downbeat {downbeat:.1f}, tempo {tempo:.1f}",
                flush=True,
            )
            losses_seen.clear()

    if TEST_SET in sets:
        songs = sets[TEST_SET]
        beat, downbeat, tempo = score(average, [(songs, entry) for entry in songs.index])
        print(f"GTZAN: beat {beat:.1f}, downbeat {downbeat:.1f}, tempo {tempo:.1f}", flush=True)
    # The loader threads never stop on their own.
    os._exit(0)


if __name__ == "__main__":
    main()
