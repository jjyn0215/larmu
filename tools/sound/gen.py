#!/usr/bin/env python3
"""Larmu alarm sounds: deterministic synthesis of the bundled alarm tones (docs/sound-plan.md).

No recordings, samples or presets: every tone is additive synthesis written below (modal bars, bells, a band-limited
square), so the files carry no third-party rights. Needs python3 and numpy only.

  python3 tools/sound/gen.py            write design/sound/synth/{wav,wave}/ and design/sound/synth/manifest.json
  python3 tools/sound/gen.py --check    regenerate in memory and fail if any committed file differs

Each tone is one seamless loop: notes are rendered on a timeline one loop long and whatever rings past the end is folded
back onto the start, so the file is one period of the tone played forever (no click, no gap at the seam). Shaping,
loudness and peak measurement all work on that period circularly (FFT), which keeps the seam exact.

The getting-louder ramp is not baked into the files: a loop with a ramp inside would drop back to quiet on every repeat.
Players apply it at run time from manifest.json (`ramp`: seconds and the starting level in dB, rising linearly in dB).

Loudness is ITU-R BS.1770-4 integrated loudness of the mono signal (K-weighting, 400 ms blocks, absolute and relative
gates), measured on the periodic signal; true peak is the 4x band-limited interpolation of that period.
"""
from __future__ import annotations

import argparse
import io
import json
import math
import shutil
import subprocess
import sys
import tempfile
import wave
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np

SR = 48_000
ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "design" / "sound" / "synth"  # on hold since 2026-12-01: candidates from licensed recordings replaced them
TRUE_PEAK_MAX_DB = -1.0
LOW_CUT_HZ = 250.0  # phone speakers give nothing useful below this; keep energy where it is heard
HIGH_CUT_HZ = 9_000.0  # no harsh top end, and partials above this are dropped at synthesis
LN1000 = math.log(1000.0)


# ───────── notes ─────────
def hz(name: str) -> float:
    """Equal temperament, A4 = 440 Hz. 'C#6', 'A5', 'F#5'."""
    steps = {"C": -9, "D": -7, "E": -5, "F": -4, "G": -2, "A": 0, "B": 2}
    letter, rest = name[0], name[1:]
    shift = 0
    if rest.startswith("#"):
        shift, rest = 1, rest[1:]
    elif rest.startswith("b"):
        shift, rest = -1, rest[1:]
    octave = int(rest)
    return 440.0 * 2.0 ** ((steps[letter] + shift + 12 * (octave - 4)) / 12.0)


# ───────── voices ─────────
@dataclass(frozen=True)
class Partial:
    ratio: float
    amp: float
    t60: float  # seconds to fall 60 dB
    detune_hz: float = 0.0


def strike(f0: float, partials: list[Partial], attack_s: float, velocity: float) -> np.ndarray:
    """One struck note: decaying sines, a raised-cosine attack, rendered until the longest partial is 80 dB down."""
    kept = [p for p in partials if f0 * p.ratio + p.detune_hz < HIGH_CUT_HZ]
    length = int(SR * max(p.t60 for p in kept) * 80.0 / 60.0)
    t = np.arange(length) / SR
    y = np.zeros(length)
    for p in kept:
        y += p.amp * np.exp(-LN1000 * t / p.t60) * np.sin(2.0 * math.pi * (f0 * p.ratio + p.detune_hz) * t)
    attack = max(1, int(SR * attack_s))
    y[:attack] *= 0.5 - 0.5 * np.cos(math.pi * np.arange(attack) / attack)
    return velocity * y


def beep(f0: float, seconds: float, edge_s: float, harmonics: list[tuple[int, float]]) -> np.ndarray:
    """A steady tone with raised-cosine edges (no clicks); harmonics above the cut are dropped (band-limited)."""
    n = int(SR * seconds)
    t = np.arange(n) / SR
    y = np.zeros(n)
    for k, a in harmonics:
        if f0 * k < HIGH_CUT_HZ:
            y += a * np.sin(2.0 * math.pi * f0 * k * t)
    e = max(1, int(SR * edge_s))
    ramp = 0.5 - 0.5 * np.cos(math.pi * np.arange(e) / e)
    y[:e] *= ramp
    y[n - e:] *= ramp[::-1]
    return y


# Marimba-like bar (tuned modes near 1 : 4 : 10) with a soft octave shimmer: warm, round attack.
DAWN_BAR = [Partial(1.0, 1.0, 1.7), Partial(2.0, 0.16, 0.9), Partial(3.99, 0.28, 0.45), Partial(9.85, 0.06, 0.15)]
# Handbell-like: strong fundamental with a slow beat partner, near-harmonic upper partials that die fast.
CLEAR_BELL = [
    Partial(1.0, 1.0, 2.2), Partial(1.0, 0.45, 2.0, detune_hz=1.3), Partial(2.0, 0.55, 1.4),
    Partial(3.0, 0.35, 0.9), Partial(4.2, 0.22, 0.5), Partial(5.4, 0.12, 0.35), Partial(6.8, 0.07, 0.25),
]
# Soft kalimba/chime: almost a pure sine, gentle beat, long and quiet tail.
CALM_TINE = [Partial(1.0, 1.0, 2.6), Partial(1.0, 0.35, 2.4, detune_hz=0.7), Partial(2.0, 0.16, 1.2), Partial(3.0, 0.04, 0.6)]


# ───────── tones ─────────
@dataclass
class Tone:
    id: str
    name_ko: str
    name_en: str
    about_ko: str
    about_en: str
    loop_s: float
    target_lufs: float
    ramp_s: float
    ramp_from_db: float
    default: bool = False
    events: list[tuple[float, np.ndarray]] = field(default_factory=list)


def dawn() -> Tone:
    """'새벽': a rising D major pentatonic phrase on soft bars, 32 slots of 0.28 s; it ends on E5 and resolves into D5."""
    slot = 0.28
    phrase = [
        "D5", "F#5", "A5", "D6", "A5", "F#5", None, None,
        "E5", "A5", "B5", "E6", "B5", "A5", None, None,
        "F#5", "A5", "D6", "F#6", "D6", "A5", None, None,
        "E6", "D6", "B5", "A5", "F#5", "E5", None, None,
    ]
    accent = [1.0, 0.78, 0.84, 0.9, 0.8, 0.74, 0, 0]
    tone = Tone("larmu_dawn", "새벽", "Dawn", "부드럽게 시작해서 점점 커져요", "Starts soft, gets louder", slot * len(phrase), -15.0, 20.0, -30.0, default=True)
    for i, note in enumerate(phrase):
        if note:
            tone.events.append((i * slot, strike(hz(note), DAWN_BAR, 0.006, accent[i % 8])))
    return tone


def bell() -> Tone:
    """'맑은 종': a quick rising A major chime twice per 3 s, bright handbells."""
    tone = Tone("larmu_bell", "맑은 종", "Clear bell", "또렷한 종소리", "Bright bells", 3.0, -14.0, 3.0, -12.0)
    for start, top in ((0.0, 0.92), (1.5, 1.0)):
        for j, (note, vel) in enumerate((("A5", 0.95), ("C#6", 0.85), ("E6", 0.85), ("A6", top))):
            tone.events.append((start + j * 0.14, strike(hz(note), CLEAR_BELL, 0.0015, vel)))
    return tone


def digital() -> Tone:
    """'디지털': the classic four beeps and a pause, band-limited square at A6."""
    tone = Tone("larmu_digital", "디지털", "Digital", "익숙한 비프음", "Classic beeps", 1.2, -15.0, 0.0, 0.0)
    square = [(1, 1.0), (3, 1 / 3), (5, 1 / 5)]
    for k in range(4):
        tone.events.append((k * 0.15, beep(hz("A6"), 0.09, 0.004, square)))
    return tone


def calm() -> Tone:
    """'잔잔한': sparse G major pentatonic chimes, 16 slots of 0.6 s; ends on A5 and resolves into G5."""
    slot = 0.6
    phrase = ["G5", "D6", "B5", None, "A5", "E6", "D6", None, "G5", "B5", "D6", "E6", "D6", "B5", "A5", None]
    tone = Tone("larmu_calm", "잔잔한", "Calm", "낮잠에 어울리는 가벼운 소리", "Light, for naps", slot * len(phrase), -16.0, 12.0, -24.0)
    for i, note in enumerate(phrase):
        if note:
            tone.events.append((i * slot, strike(hz(note), CALM_TINE, 0.03, 0.85 if i % 4 else 1.0)))
    return tone


TONES = [dawn, bell, digital, calm]


# ───────── periodic DSP ─────────
def render_loop(tone: Tone) -> np.ndarray:
    n = round(tone.loop_s * SR)
    longest = max(int(round(t * SR)) + len(s) for t, s in tone.events)
    buf = np.zeros(max(n, longest))
    for t, s in tone.events:
        i = int(round(t * SR))
        buf[i:i + len(s)] += s
    out = buf[:n].copy()
    for k in range(n, len(buf), n):  # fold everything past the end back onto the start, as many times as needed
        seg = buf[k:k + n]
        out[:len(seg)] += seg
    return out


def freqs(n: int) -> np.ndarray:
    return np.fft.rfftfreq(n, 1.0 / SR)


def shape(x: np.ndarray) -> np.ndarray:
    """Zero-phase 4th-order Butterworth magnitude high-pass and low-pass on the period (removes DC and rumble)."""
    f = freqs(len(x))
    with np.errstate(divide="ignore"):
        hp = 1.0 / np.sqrt(1.0 + (LOW_CUT_HZ / np.maximum(f, 1e-9)) ** 8)
    lp = 1.0 / np.sqrt(1.0 + (f / HIGH_CUT_HZ) ** 8)
    hp[0] = 0.0
    return np.fft.irfft(np.fft.rfft(x) * hp * lp, len(x))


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


def master(x: np.ndarray, target: float) -> tuple[np.ndarray, float]:
    x = shape(x)
    ceiling = 10.0 ** ((TRUE_PEAK_MAX_DB - 0.3) / 20.0)
    cut = 0.0
    base = x
    gain_db = target - lufs(base)
    for _ in range(12):
        y, cut = limit(base * 10.0 ** (gain_db / 20.0), ceiling)
        error = target - lufs(y)
        tp = true_peak_db(y)
        if tp > TRUE_PEAK_MAX_DB - 0.05:
            ceiling *= 10.0 ** ((TRUE_PEAK_MAX_DB - 0.1 - tp) / 20.0)
            continue
        if abs(error) < 0.05:
            return y, cut
        gain_db += error
    raise SystemExit(f"loudness did not converge (error {error:.2f} LU, true peak {tp:.2f} dBTP)")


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


def build() -> tuple[dict[str, bytes], list[str]]:
    files: dict[str, bytes] = {}
    report: list[str] = []
    entries = []
    for make in TONES:
        tone = make()
        mastered, cut = master(render_loop(tone), tone.target_lufs)
        pcm = to_pcm(mastered)
        y = pcm.astype(float) / 32768.0
        measured, tp = lufs(y), true_peak_db(y)
        sample_peak = 20.0 * math.log10(np.max(np.abs(y)))
        seam = abs(y[0] - y[-1]) / max(np.max(np.abs(np.diff(y))), 1e-12)
        low = low_band_db(y)
        assert tp <= TRUE_PEAK_MAX_DB + 1e-9, (tone.id, tp)
        assert abs(measured - tone.target_lufs) <= 0.5, (tone.id, measured)
        assert seam <= 1.0, (tone.id, seam)  # the wrap is no bigger a step than one inside the loop
        files[f"wav/{tone.id}.wav"] = wav_bytes(pcm)
        files[f"wave/{tone.id}.svg"] = svg_wave(pcm)
        entries.append({
            "id": tone.id,
            "name": {"ko": tone.name_ko, "en": tone.name_en},
            "about": {"ko": tone.about_ko, "en": tone.about_en},
            "default": tone.default,
            "wav": f"wav/{tone.id}.wav",
            "waveform": f"wave/{tone.id}.svg",
            "loopSeconds": round(len(pcm) / SR, 3),
            "loudnessLufs": round(measured, 1),
            "truePeakDbtp": round(tp, 1),
            "samplePeakDbfs": round(sample_peak, 1),
            "limiterCutDb": round(cut, 1),
            "below300HzDb": round(low, 1),
            "ramp": {"seconds": tone.ramp_s, "fromDb": tone.ramp_from_db},
        })
        report.append(
            f"{tone.id:14s} {len(pcm) / SR:5.2f}s  {measured:6.1f} LUFS  TP {tp:5.1f} dBTP  limiter -{cut:.1f} dB  "
            f"<300Hz {low:6.1f} dB  seam {seam:.2f}  {len(files[f'wav/{tone.id}.wav']) // 1024} KiB"
        )
    manifest = {
        "version": 1,
        "generator": "tools/sound/gen.py",
        "sampleRate": SR,
        "bitsPerSample": 16,
        "channels": 1,
        "loudness": "ITU-R BS.1770-4 integrated, mono, measured on the loop",
        "ramp": "applied by the player, linear in dB from fromDb to 0 dB over seconds; 0 seconds = none",
        "tones": entries,
    }
    text = json.dumps(manifest, ensure_ascii=False, indent=2)
    files["manifest.json"] = (text + "\n").encode()
    # The same data as a script, so design/sound/index.html also works opened from disk (file:// cannot fetch JSON).
    files["manifest.js"] = f"// Generated by tools/sound/gen.py, do not edit.\nwindow.LARMU_SOUNDS = {text};\n".encode()
    return files, report


def encode_ogg(out: Path, names: list[str]) -> str:
    """Vorbis copies for Android/web when an encoder is installed (none is in the dev container; see docs/sound-plan.md).
    ANDROID_LOOP=true lets Android's media framework loop the file without a gap."""
    oggenc, ffmpeg = shutil.which("oggenc"), shutil.which("ffmpeg")
    if not (oggenc or ffmpeg):
        return "ogg: skipped, no oggenc or ffmpeg on PATH (WAV only)"
    (out / "ogg").mkdir(exist_ok=True)
    for name in names:
        src, dst = out / "wav" / f"{name}.wav", out / "ogg" / f"{name}.ogg"
        if oggenc:
            cmd = [oggenc, "-Q", "-q", "4", "--serial", "1", "-c", "ANDROID_LOOP=true", "-o", str(dst), str(src)]
        else:
            cmd = [ffmpeg, "-loglevel", "error", "-y", "-i", str(src), "-c:a", "libvorbis", "-q:a", "4",
                   "-metadata", "ANDROID_LOOP=true", "-fflags", "+bitexact", "-flags:a", "+bitexact", str(dst)]
        subprocess.run(cmd, check=True)
    return f"ogg: wrote {len(names)} files with {'oggenc' if oggenc else 'ffmpeg'}"


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--check", action="store_true", help="fail if the committed files differ from a fresh build")
    ap.add_argument("--out", type=Path, default=OUT)
    args = ap.parse_args()
    files, report = build()
    print("\n".join(report))
    if args.check:
        stale = [k for k, v in files.items() if not (args.out / k).is_file() or (args.out / k).read_bytes() != v]
        if stale:
            print("stale or missing: " + ", ".join(sorted(stale)), file=sys.stderr)
            return 1
        print(f"check: {len(files)} files match")
        return 0
    for rel, data in files.items():
        path = args.out / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as tmp:
            tmp.write(data)
        Path(tmp.name).replace(path)
        path.chmod(0o644)
    print(encode_ogg(args.out, [e["id"] for e in json.loads(files["manifest.json"])["tones"]]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
