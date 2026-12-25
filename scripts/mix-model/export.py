#!/usr/bin/env python3
"""Writes a checkpoint as the int8 file MixBeatModel.kt reads. docs/mix-model.md describes the format.

usage: export.py CHECKPOINT OUTPUT
"""

import struct
import sys
from pathlib import Path

import torch

from model import BeatModel

MAGIC = 0x4D424D31


def export(checkpoint):
    saved = torch.load(checkpoint, map_location="cpu")
    model = BeatModel(**saved["config"]).eval()
    model.load_state_dict(saved["weights"])
    config = model.config
    output = bytearray(
        struct.pack("<8i", MAGIC, *config["channels"], config["features"], config["width"], config["heads"], config["hidden"])
    )

    def floats(values):
        output.extend(values.detach().numpy().astype("<f4").tobytes())

    def matrix(weights, bias=None):
        rows = weights.detach().flatten(1)
        scales = (rows.abs().amax(1) / 127).clamp(1e-12)
        floats(scales)
        output.extend(torch.round(rows / scales[:, None]).to(torch.int8).numpy().tobytes())
        if bias is not None:
            floats(bias)

    def convolution(layers):
        """A convolution with its batch norm folded in."""
        weights, norm = layers[0].weight, layers[1]
        gain = norm.weight / (norm.running_var + norm.eps).sqrt()
        matrix(weights * gain[:, None, None, None], norm.bias - norm.running_mean * gain)

    norm = model.input_norm
    gain = norm.weight / (norm.running_var + norm.eps).sqrt()
    floats(gain)
    floats(norm.bias - norm.running_mean * gain)
    for layers in (model.stem, model.bands1, model.mix1, model.bands2, model.mix2):
        convolution(layers)
    for layer in (model.frame, model.down):
        matrix(layer.weight, layer.bias)
    output.extend(struct.pack("<i", config["blocks"]))
    for block in model.blocks:
        floats(block.attention_norm.gain)
        floats(block.hidden_norm.gain)
        for weights in block.query_key_value.weight.chunk(3):
            matrix(weights)
        matrix(block.merge.weight)
        for layer in (block.expand, block.contract):
            matrix(layer.weight, layer.bias)
    floats(model.up_norm.gain)
    for layer in (model.up, model.smooth, model.combine, model.output):
        matrix(layer.weight, layer.bias)
    return bytes(output)


if __name__ == "__main__":
    Path(sys.argv[2]).write_bytes(export(sys.argv[1]))
