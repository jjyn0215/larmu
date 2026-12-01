#!/usr/bin/env python3
"""Build Larmu's bundled alarm sounds from licensed recordings (docs/sound-plan.md, design/sound/LICENSES.md).

  python3 -E -P tools/sound/prep.py            write the sounds
  python3 -E -P tools/sound/prep.py --check    rebuild in memory and fail if a committed file differs

Input: tools/sound/sounds.json and the downloaded files in design/sound/sources/, which are data only: they are hashed,
decoded by headless Chrome (tools/sound/decode.cjs, any format to mono 48 kHz) and never executed. Run with -E -P so
neither the environment nor the current directory can put modules on the import path.

Output:
  ui-contract/sound/<id>.wav, manifest.json   what the apps bundle and read (ids, names, ramp, credits)
  design/sound/wav/<id>.wav, wave/<id>.svg,    the listening page's copies (same bytes, stored once by git)
  design/sound/manifest.js

Changes made to a source, and nothing else: DC offset removed; trimmed or cut to a loop (a phrase followed by silence, or
an excerpt whose tail is crossfaded into its head); 3 ms edge fades against clicks; where the spec asks, a soft noise gate
between beeps or a gentle high-frequency tilt; loudness normalized (BS.1770-4 on the loop, true peak <= -1 dBTP, at most
`maxLimiterDb` of limiting; quieter than the target rather than squashed).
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
import dsp  # noqa: E402

ROOT = HERE.parents[1]
DESIGN = ROOT / "design" / "sound"
CONTRACT = ROOT / "ui-contract" / "sound"
SPEC = HERE / "sounds.json"
SR = dsp.SR


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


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


def circular_mean(x: np.ndarray, w: int) -> np.ndarray:
    """mean(x[i - w + 1 .. i]) with wrap-around."""
    csum = np.concatenate([[0.0], np.cumsum(np.concatenate([x[-(w - 1):], x]) if w > 1 else x)])
    return (csum[w:] - csum[:-w]) / w


def gate(y: np.ndarray, below_peak_db: float, range_db: float) -> tuple[np.ndarray, float]:
    """Soft noise gate on the loop: where the 5 ms level stays more than `below_peak_db` under the loudest 1 %, the signal
    is turned down by `range_db` (not muted, so nothing pumps). Opens 3 ms early, holds 30 ms, glides over 8 ms.
    Returns the signal and the threshold in dBFS."""
    level = 20.0 * np.log10(np.sqrt(circular_mean(y * y, int(0.005 * SR))) + 1e-12)
    threshold = float(np.percentile(level, 99)) - below_peak_db
    above = (level > threshold).astype(float)
    hold, look = int(0.030 * SR), int(0.003 * SR)
    # open[i] = any(above[i - hold .. i + look]) (circular): a trailing window sum over the indicator shifted by `look`
    opened = circular_mean(np.roll(above, -look), hold + look + 1) > 0
    floor = 10.0 ** (-range_db / 20.0)
    gain = circular_mean(np.roll(floor + (1.0 - floor) * opened, -int(0.004 * SR)), int(0.008 * SR))  # centred 8 ms glide
    return y * gain, threshold


def tilt(y: np.ndarray, from_hz: float, db_per_octave: float) -> np.ndarray:
    """Zero-phase spectral tilt on the loop: 0 dB up to `from_hz`, then `db_per_octave` per octave above it."""
    f = dsp.freqs(len(y))
    g_db = np.where(f > from_hz, db_per_octave * np.log2(np.maximum(f, from_hz) / from_hz), 0.0)
    return np.fft.irfft(np.fft.rfft(y) * 10.0 ** (g_db / 20.0), len(y))


def normalize(y: np.ndarray, target: float, max_cut: float) -> tuple[np.ndarray, float, bool]:
    ceiling_db = dsp.TRUE_PEAK_MAX_DB - 0.3
    gain_db = target - dsp.lufs(y)
    capped = False
    for _ in range(24):
        z = y * 10.0 ** (gain_db / 20.0)
        over = dsp.true_peak_db(z) - ceiling_db
        if over > max_cut + 0.01:  # would need more limiting than allowed: stay quieter instead
            gain_db -= over - max_cut
            capped = True
            continue
        z, cut = dsp.limit(z, 10.0 ** (ceiling_db / 20.0))
        tp = dsp.true_peak_db(z)
        if tp > dsp.TRUE_PEAK_MAX_DB - 0.05:
            ceiling_db -= tp - (dsp.TRUE_PEAK_MAX_DB - 0.1)
            continue
        error = target - dsp.lufs(z)
        if capped or abs(error) < 0.05:
            return z, cut, capped
        gain_db += error
    raise SystemExit("normalization did not converge")


def changes(prep: dict) -> str:
    steps = {"whole": "whole recording looped", "phrase": "trimmed, followed by silence and looped",
             "crossfade": "excerpt looped with a crossfade"}[prep["mode"]]
    extra = []
    if "gate" in prep:
        extra.append(f"soft noise gate (-{prep['gate']['rangeDb']:g} dB between sounds)")
    if "tilt" in prep:
        extra.append(f"high-frequency tilt ({prep['tilt']['dbPerOctave']:g} dB per octave above {prep['tilt']['fromHz']:g} Hz)")
    return "; ".join([steps] + extra + ["loudness normalized"])


def build() -> tuple[dict[Path, bytes], list[str]]:
    spec = json.loads(SPEC.read_text())
    defaults = [s["id"] for s in spec["sounds"] if s.get("default")]
    if len(defaults) != 1:
        raise SystemExit("exactly one sound must be the default")
    files: dict[Path, bytes] = {}
    report: list[str] = []
    entries = []
    with tempfile.TemporaryDirectory() as tmp:
        for s in spec["sounds"]:
            src = DESIGN / s["source"]
            prep = s["prep"]
            y = to_loop(decode(src, Path(tmp)), prep)
            note = ""
            if "gate" in prep:
                y, thr = gate(y, prep["gate"]["belowPeakDb"], prep["gate"]["rangeDb"])
                note += f" gate<{thr:.0f}dB"
            if "tilt" in prep:
                y = tilt(y, prep["tilt"]["fromHz"], prep["tilt"]["dbPerOctave"])
                note += " tilt"
            mastered, cut, capped = normalize(y, spec["targetLufs"], spec["maxLimiterDb"])
            pcm = dsp.to_pcm(mastered)
            z = pcm.astype(float) / 32768.0
            loud, tp = dsp.lufs(z), dsp.true_peak_db(z)
            assert tp <= dsp.TRUE_PEAK_MAX_DB + 1e-9, (s["id"], tp)
            wav = dsp.wav_bytes(pcm)
            files[CONTRACT / f"{s['id']}.wav"] = wav
            files[DESIGN / "wav" / f"{s['id']}.wav"] = wav
            files[DESIGN / "wave" / f"{s['id']}.svg"] = dsp.svg_wave(pcm)
            lic, site = spec["licenses"][s["license"]], spec["sites"][s["site"]]
            entry = {
                "id": s["id"],
                "kind": s["kind"],
                "name": s["name"],
                "default": bool(s.get("default")),
                "file": f"{s['id']}.wav",
                "loopSeconds": round(len(pcm) / SR, 3),
                "ramp": s["ramp"],
                "loudnessLufs": round(loud, 1),
                "truePeakDbtp": round(tp, 1),
                "limiterCutDb": round(cut, 1),
                "credit": {
                    "title": s["title"],
                    "author": s["author"],
                    "site": site["name"],
                    "siteUrl": site["url"],
                    "url": s["url"],
                    "license": s["license"],
                    "licenseName": lic["name"],
                    "licenseUrl": lic["url"],
                    "attribution": lic["attribution"],
                    "changes": changes(prep),
                },
                "provenance": {
                    "source": f"design/sound/{s['source']}",
                    "sourceSha256": sha256(src),
                    **({"fullSha256": s["fullSha256"], "excerpt": s["excerpt"]} if "fullSha256" in s else {}),
                    "prep": prep,
                },
            }
            entries.append(entry)
            report.append(
                f"{s['id']:24s} {len(pcm) / SR:6.2f}s {loud:6.1f} LUFS{' (capped)' if capped else '          '} "
                f"TP {tp:5.1f}  limiter -{cut:.1f} dB  <300Hz {dsp.low_band_db(z):6.1f} dB  {len(wav) // 1024} KiB{note}"
            )
    manifest = {
        "version": 1,
        "generator": "tools/sound/prep.py from tools/sound/sounds.json",
        "decided": spec["decided"],
        "sampleRate": SR,
        "bitsPerSample": 16,
        "channels": 1,
        "loudness": f"ITU-R BS.1770-4 integrated, mono, measured on the loop; target {spec['targetLufs']} LUFS, "
                    f"true peak <= {dsp.TRUE_PEAK_MAX_DB} dBTP, limiter at most {spec['maxLimiterDb']} dB",
        "ramp": "applied by the player, linear in dB from fromDb to 0 dB over seconds; 0 seconds = none",
        "default": defaults[0],
        "fallback": defaults[0],
        "sites": {k: {"name": v["name"], "url": v["url"], "licenseEvidence": v["licenseEvidence"]} for k, v in spec["sites"].items()},
        "sounds": entries,
    }
    text = json.dumps(manifest, ensure_ascii=False, indent=2)
    files[CONTRACT / "manifest.json"] = (text + "\n").encode()
    files[DESIGN / "manifest.js"] = f"// Generated by tools/sound/prep.py, do not edit.\nwindow.LARMU_SOUNDS = {text};\n".encode()
    return files, report


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--check", action="store_true", help="fail if the committed files differ from a fresh build")
    args = ap.parse_args()
    files, report = build()
    print("\n".join(report))
    if args.check:
        stale = [str(p.relative_to(ROOT)) for p, v in files.items() if not p.is_file() or p.read_bytes() != v]
        if stale:
            print("stale or missing: " + ", ".join(sorted(stale)), file=sys.stderr)
            return 1
        print(f"check: {len(files)} files match")
        return 0
    for path, data in files.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        path.chmod(0o644)
    return 0


if __name__ == "__main__":
    sys.exit(main())
