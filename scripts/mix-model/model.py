"""Metrolist's beat and downbeat model. See docs/mix-model.md."""

import torch
import torch.nn.functional as F
from torch import nn

FRAMES = 1500  # 20 ms each
BINS = 128
STEP = 4  # frames per attention token


class RmsNorm(nn.Module):
    def __init__(self, width):
        super().__init__()
        self.gain = nn.Parameter(torch.ones(width))

    def forward(self, x):
        return x * self.gain / (x.float().pow(2).mean(-1, keepdim=True) + 1e-6).sqrt().to(x.dtype)


class Block(nn.Module):
    """Attention with rotary positions, then a feed-forward layer. Both add to their input."""

    def __init__(self, width, heads, hidden, dropout):
        super().__init__()
        self.heads = heads
        self.dropout = dropout
        self.attention_norm = RmsNorm(width)
        self.hidden_norm = RmsNorm(width)
        self.query_key_value = nn.Linear(width, 3 * width, bias=False)
        self.merge = nn.Linear(width, width, bias=False)
        self.expand = nn.Linear(width, hidden)
        self.contract = nn.Linear(hidden, width)

    def forward(self, x, cosines, sines):
        batch, tokens, width = x.shape

        def drop(y):
            return F.dropout(y, self.dropout, self.training)

        def rotate(y):
            a, b = y.chunk(2, -1)
            return torch.cat([a * cosines - b * sines, a * sines + b * cosines], -1).to(y.dtype)

        joined = self.query_key_value(self.attention_norm(x)).view(batch, tokens, 3, self.heads, -1)
        query, key, value = joined.permute(2, 0, 3, 1, 4)
        attended = F.scaled_dot_product_attention(
            rotate(query), rotate(key), value, dropout_p=self.dropout if self.training else 0
        )
        x = x + drop(self.merge(attended.transpose(1, 2).reshape(batch, tokens, width)))
        return x + drop(self.contract(drop(F.relu(self.expand(self.hidden_norm(x))))))


def convolution(inputs, outputs, kernel=3, stride=(1, 2), groups=1):
    return nn.Sequential(
        nn.Conv2d(inputs, outputs, kernel, stride, kernel // 2, groups=groups, bias=False),
        nn.BatchNorm2d(outputs),
    )


class BeatModel(nn.Module):
    def __init__(self, channels=(12, 24, 32), features=64, width=160, heads=4, blocks=6, hidden=320, dropout=0.1):
        super().__init__()
        self.config = dict(
            channels=channels, features=features, width=width, heads=heads, blocks=blocks, hidden=hidden, dropout=dropout
        )
        self.dropout = dropout
        self.input_norm = nn.BatchNorm1d(BINS)
        self.stem = convolution(1, channels[0])
        self.bands1 = convolution(channels[0], channels[0], groups=channels[0])
        self.mix1 = convolution(channels[0], channels[1], kernel=1, stride=1)
        self.bands2 = convolution(channels[1], channels[1], groups=channels[1])
        self.mix2 = convolution(channels[1], channels[2], kernel=1, stride=1)
        self.frame = nn.Linear(channels[2] * BINS // 8, features)
        self.down = nn.Linear(STEP * features, width)
        self.blocks = nn.ModuleList(Block(width, heads, hidden, dropout) for _ in range(blocks))
        self.up_norm = RmsNorm(width)
        self.up = nn.Linear(width, STEP * features)
        self.smooth = nn.Conv1d(features, features, 7, padding=3, groups=features)
        self.combine = nn.Linear(features, features)
        self.output = nn.Linear(features, 2)

        half = width // heads // 2
        turns = torch.arange(FRAMES // STEP)[:, None] * 100 ** (-torch.arange(half) / half)
        self.register_buffer("cosines", turns.cos(), persistent=False)
        self.register_buffer("sines", turns.sin(), persistent=False)

    def forward(self, spectrogram):
        """Spectrograms (batch, frames, bins) to beat and downbeat logits (batch, frames, 2)."""
        batch, frames, _ = spectrogram.shape
        x = self.input_norm(spectrogram.transpose(1, 2)).transpose(1, 2)[:, None]
        x = F.relu(self.stem(x))
        x = F.relu(self.mix1(F.relu(self.bands1(x))))
        x = F.relu(self.mix2(F.relu(self.bands2(x))))
        x = F.dropout(x.permute(0, 2, 1, 3).flatten(2), self.dropout, self.training)
        x = F.relu(self.frame(x))
        tokens = self.down(x.reshape(batch, frames // STEP, -1))
        for block in self.blocks:
            tokens = block(tokens, self.cosines[: frames // STEP], self.sines[: frames // STEP])
        x = x + self.up(self.up_norm(tokens)).reshape(batch, frames, -1)
        x = x + self.combine(F.relu(self.smooth(x.transpose(1, 2)).transpose(1, 2)))
        beat, downbeat = self.output(F.relu(x)).unbind(-1)
        # A downbeat is a beat too.
        return torch.stack([beat + downbeat, downbeat], -1)
