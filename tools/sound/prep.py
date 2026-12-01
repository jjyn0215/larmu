#!/usr/bin/env python3
"""Prepare the licensed alarm-sound candidates for listening (docs/sound-plan.md, design/sound/LICENSES.md).

  python3 -E -P tools/sound/prep.py            write design/sound/candidates/{prepared,wave}/ and manifest.json/.js
  python3 -E -P tools/sound/prep.py --check    rebuild in memory and fail if a committed file differs

Input is tools/sound/candidates.json and the downloaded files in design/sound/candidates/sources/, which are data only:
they are hashed, decoded by headless Chrome (tools/sound/decode.cjs, any format to mono 48 kHz) and never executed.
Run with -E -P so neither the environment nor the current directory can put modules on the import path.

Changes made to each source (and nothing else): DC offset removed, trimmed or cut to a loop (a phrase followed by
silence, or an excerpt whose tail is crossfaded into its head), 3 ms edge fades against clicks, loudness normalized
(BS.1770-4 on the loop, true peak <= -1 dBTP, at most `maxLimiterDb` of limiting; quieter than the target rather than
squashed). No EQ, no denoising. The sources stay as downloaded next to the results.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import subprocess
import sys
import tempfile
import wave
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import gen  # noqa: E402  shared DSP: SR, lufs, true_peak_db, limit, to_pcm, wav_bytes, svg_wave, low_band_db

ROOT = HERE.parents[1]
CANDIDATES = ROOT / "design" / "sound" / "candidates"
SPEC = HERE / "candidates.json"
SR = gen.SR


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def source_format(path: Path) -> str:
    if path.suffix.lower() == ".wav":
        with wave.open(str(path)) as w:
            ch = "mono" if w.getnchannels() == 1 else f"{w.getnchannels()} ch"
            return f"WAV {w.getframerate() / 1000:g} kHz {8 * w.getsampwidth()} bit {ch}"
    if path.suffix.lower() == ".ogg":
        return "Ogg Vorbis"
    return path.suffix.lstrip(".").upper()


def decode(src: Path, tmp: Path) -> np.ndarray:
    out = tmp / (src.stem + ".wav")
    subprocess.run(["node", str(HERE / "decode.cjs"), str(src), str(out)], check=True, capture_output=True)
    with wave.open(str(out)) as w:
        if (w.getsampwidth(), w.getnchannels(), w.getframerate()) != (4, 1, SR):
            raise SystemExit(f"{src.name}: unexpected decoder output")
        x = np.frombuffer(w.readframes(w.getnframes()), "<i4") / 2.0 ** 31
    return x - x.mean()


def raised(n: int) -> np.ndarray:
    return 0.5 - 0.5 * np.cos(math.pi * np.arange(n) / max(n, 1))


def to_loop(x: np.ndarray, prep: dict) -> np.ndarray:
    edge = int(0.003 * SR)
    mode = prep["mode"]
    if mode == "whole":
        y = x.copy()
        y[:edge] *= raised(edge)
        y[-edge:] *= raised(edge)[::-1]
        return y
    if mode == "phrase":
        seg = x[round(prep["start"] * SR):round(prep["end"] * SR)].copy()
        fade = int(prep["fade"] * SR)
        seg[:edge] *= raised(edge)
        seg[-fade:] *= raised(fade)[::-1]
        return np.concatenate([seg, np.zeros(round(prep["gap"] * SR))])
    if mode == "crossfade":
        start, n, xf = round(prep["start"] * SR), round(prep["length"] * SR), round(prep["crossfade"] * SR)
        seg = x[start:start + n + xf]
        if len(seg) < n + xf:
            raise SystemExit(f"excerpt too short for a {prep['length']} s loop with a {prep['crossfade']} s crossfade")
        t = np.arange(xf) / xf
        y = seg[:n].copy()
        # Equal-power: the loop's end runs on into seg[n:], which is faded out over the head as the head fades in.
        y[:xf] = seg[:xf] * np.sin(0.5 * math.pi * t) + seg[n:n + xf] * np.cos(0.5 * math.pi * t)
        return y
    raise SystemExit(f"unknown prep mode {mode}")


def normalize(y: np.ndarray, target: float, max_cut: float) -> tuple[np.ndarray, float, bool]:
    ceiling_db = gen.TRUE_PEAK_MAX_DB - 0.3
    gain_db = target - gen.lufs(y)
    capped = False
    for _ in range(24):
        z = y * 10.0 ** (gain_db / 20.0)
        over = gen.true_peak_db(z) - ceiling_db
        if over > max_cut + 0.01:  # would need more limiting than allowed: stay quieter instead
            gain_db -= over - max_cut
            capped = True
            continue
        z, cut = gen.limit(z, 10.0 ** (ceiling_db / 20.0))
        tp = gen.true_peak_db(z)
        if tp > gen.TRUE_PEAK_MAX_DB - 0.05:
            ceiling_db -= tp - (gen.TRUE_PEAK_MAX_DB - 0.1)
            continue
        error = target - gen.lufs(z)
        if capped or abs(error) < 0.05:
            return z, cut, capped
        gain_db += error
    raise SystemExit("normalization did not converge")


def build() -> tuple[dict[str, bytes], list[str]]:
    spec = json.loads(SPEC.read_text())
    files: dict[str, bytes] = {}
    report: list[str] = []
    entries = []
    with tempfile.TemporaryDirectory() as tmp:
        for c in spec["candidates"]:
            src = CANDIDATES / c["source"]
            loop = to_loop(decode(src, Path(tmp)), c["prep"])
            mastered, cut, capped = normalize(loop, spec["targetLufs"], spec["maxLimiterDb"])
            pcm = gen.to_pcm(mastered)
            y = pcm.astype(float) / 32768.0
            loud, tp, low = gen.lufs(y), gen.true_peak_db(y), gen.low_band_db(y)
            assert tp <= gen.TRUE_PEAK_MAX_DB + 1e-9, (c["id"], tp)
            files[f"prepared/{c['id']}.wav"] = gen.wav_bytes(pcm)
            files[f"wave/{c['id']}.svg"] = gen.svg_wave(pcm)
            lic = spec["licenses"][c["license"]]
            site = spec["sites"][c["site"]]
            entry = {
                "id": c["id"],
                "kind": c["kind"],
                "name": c["name"],
                "about": c["about"],
                "license": c["license"],
                "licenseName": lic["name"],
                "licenseUrl": lic["url"],
                "attribution": lic["attribution"],
                "author": c["author"],
                "site": site["name"],
                "title": c["title"],
                "url": c["url"],
                "source": c["source"],
                "sourceFormat": source_format(src),
                "sourceSha256": sha256(src),
                "prep": c["prep"],
                "prepared": f"prepared/{c['id']}.wav",
                "waveform": f"wave/{c['id']}.svg",
                "loopSeconds": round(len(pcm) / SR, 2),
                "loudnessLufs": round(loud, 1),
                "truePeakDbtp": round(tp, 1),
                "limiterCutDb": round(cut, 1),
                "below300HzDb": round(low, 1),
            }
            for key in ("fullSha256", "excerpt"):
                if key in c:
                    entry[key] = c[key]
            entries.append(entry)
            report.append(
                f"{c['id']:22s} {len(pcm) / SR:6.2f}s {loud:6.1f} LUFS{' (capped)' if capped else '          '} "
                f"TP {tp:5.1f}  limiter -{cut:.1f} dB  <300Hz {low:6.1f} dB  {len(pcm) * 2 // 1024} KiB"
            )
    manifest = {
        "version": 1,
        "generator": "tools/sound/prep.py",
        "retrieved": spec["retrieved"],
        "sampleRate": SR,
        "bitsPerSample": 16,
        "channels": 1,
        "loudness": f"ITU-R BS.1770-4 integrated, mono, measured on the loop; target {spec['targetLufs']} LUFS, "
                    f"true peak <= {gen.TRUE_PEAK_MAX_DB} dBTP, limiter at most {spec['maxLimiterDb']} dB",
        "sites": spec["sites"],
        "candidates": entries,
    }
    text = json.dumps(manifest, ensure_ascii=False, indent=2)
    files["manifest.json"] = (text + "\n").encode()
    files["manifest.js"] = f"// Generated by tools/sound/prep.py, do not edit.\nwindow.LARMU_CANDIDATES = {text};\n".encode()
    return files, report


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--check", action="store_true", help="fail if the committed files differ from a fresh build")
    args = ap.parse_args()
    files, report = build()
    print("\n".join(report))
    if args.check:
        stale = [k for k, v in files.items() if not (CANDIDATES / k).is_file() or (CANDIDATES / k).read_bytes() != v]
        if stale:
            print("stale or missing: " + ", ".join(sorted(stale)), file=sys.stderr)
            return 1
        print(f"check: {len(files)} files match")
        return 0
    for rel, data in files.items():
        path = CANDIDATES / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        path.chmod(0o644)
    return 0


if __name__ == "__main__":
    sys.exit(main())
