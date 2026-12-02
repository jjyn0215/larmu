#!/usr/bin/env python3
"""Shared DSP for the Larmu alarm sounds (tools/sound/prep.py): loudness (ITU-R BS.1770-4), true peak, a look-ahead
limiter and writers. Every function treats its input as one period of a loop, so measurements and processing wrap across
the seam and keep it exact.
"""
from __future__ import annotations

import io
import math
import wave

import numpy as np

SR = 48_000
TRUE_PEAK_MAX_DB = -1.0


def freqs(n: int) -> np.ndarray:
    return np.fft.rfftfreq(n, 1.0 / SR)


def biquad_response(b: list[float], a: list[float], n: int) -> np.ndarray:
    z = np.exp(-1j * 2.0 * math.pi * np.arange(n // 2 + 1) / n)
    return (b[0] + b[1] * z + b[2] * z * z) / (a[0] + a[1] * z + a[2] * z * z)


# BS.1770-4 K-weighting at 48 kHz: high shelf, then the RLB high-pass.
K_SHELF = ([1.53512485958697, -2.69169618940638, 1.19839281085285], [1.0, -1.69065929318241, 0.73248077421585])
K_HIGHPASS = ([1.0, -2.0, 1.0], [1.0, -1.99004745483398, 0.99007225036621])


def lufs(x: np.ndarray) -> float:
    n = len(x)
    k = np.fft.irfft(np.fft.rfft(x) * biquad_response(*K_SHELF, n) * biquad_response(*K_HIGHPASS, n), n)
    sq = np.concatenate([k * k, k * k])  # circular blocks across the seam
    csum = np.concatenate([[0.0], np.cumsum(sq)])
    block, step = int(0.4 * SR), int(0.1 * SR)
    starts = np.arange(0, n, step)
    z = (csum[starts + block] - csum[starts]) / block
    with np.errstate(divide="ignore"):
        loud = -0.691 + 10.0 * np.log10(z)
    gated = z[loud > -70.0]
    rel = -0.691 + 10.0 * math.log10(gated.mean()) - 10.0
    final = z[(loud > -70.0) & (loud > rel)]
    return -0.691 + 10.0 * math.log10(final.mean())


def true_peak_db(x: np.ndarray) -> float:
    n = len(x)
    spec = np.fft.rfft(x)
    up = np.zeros(2 * n + 1, dtype=complex)
    up[:len(spec)] = spec
    if n % 2 == 0:
        up[n // 2] *= 0.5
    y = np.fft.irfft(up, 4 * n) * 4.0
    return 20.0 * math.log10(np.max(np.abs(y)))


def limit(x: np.ndarray, ceiling: float) -> tuple[np.ndarray, float]:
    """Look-ahead peak limiter on the period: the needed gain is min-held over 10 ms and then averaged over the same 10 ms,
    so it never lets a sample over the ceiling and moves too slowly to distort. Returns the signal and the deepest cut in dB."""
    w = int(0.01 * SR)
    need = np.minimum(1.0, ceiling / np.maximum(np.abs(x), 1e-12))
    if need.min() >= 1.0:
        return x, 0.0
    # held[i] = min(need[i .. i+w]); g[j] = mean(held[j-w .. j]). Every held in that mean covers need[j], so g <= need.
    held = np.lib.stride_tricks.sliding_window_view(np.concatenate([need, need[:w]]), w + 1).min(axis=1)
    csum = np.concatenate([[0.0], np.cumsum(np.concatenate([held[-w:], held]))])
    g = (csum[w + 1:] - csum[:-w - 1]) / (w + 1)
    return x * g, -20.0 * math.log10(g.min())


def to_pcm(x: np.ndarray) -> np.ndarray:
    return np.clip(np.round(x * 32767.0), -32768, 32767).astype("<i2")


# ───────── outputs ─────────
def wav_bytes(pcm: np.ndarray) -> bytes:
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(pcm.tobytes())
    return buf.getvalue()


def svg_wave(pcm: np.ndarray, width: int = 640, height: int = 96) -> bytes:
    """Min/max envelope per pixel column, drawn as one filled path. Static colour so it works from <img>."""
    x = pcm.astype(float) / 32768.0
    cols = np.array_split(x, width)
    mid = height / 2.0
    top = [mid - max(c.max(), 0.0) * mid * 0.96 for c in cols]
    bottom = [mid - min(c.min(), 0.0) * mid * 0.96 for c in cols]
    pts = [f"{i},{y:.1f}" for i, y in enumerate(top)] + [f"{i},{y:.1f}" for i, y in reversed(list(enumerate(bottom)))]
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} {height}" width="{width}" height="{height}" '
        f'preserveAspectRatio="none" role="img">'
        f'<line x1="0" y1="{mid}" x2="{width}" y2="{mid}" stroke="#FFC59A" stroke-opacity=".35" stroke-width="1"/>'
        f'<path d="M{" L".join(pts)} Z" fill="#FFC59A"/></svg>\n'
    ).encode()


def low_band_db(x: np.ndarray, below_hz: float = 300.0) -> float:
    spec = np.abs(np.fft.rfft(x)) ** 2
    f = freqs(len(x))
    return 10.0 * math.log10(max(spec[f < below_hz].sum(), 1e-30) / spec.sum())

