#!/usr/bin/env python3
"""Cut a lossless excerpt of a PCM WAV: same channels, rate and bit depth, frames copied byte for byte.

  python3 -E -P tools/sound/excerpt.py <in.wav> <out.wav> <start_s> <length_s>

For long field recordings whose full file is too large to keep in git (docs/sound-plan.md): the excerpt is kept as the
source, and the full file's SHA-256 and the offsets go to tools/sound/candidates.json. Prints both hashes.
"""
import hashlib
import sys
import wave


def main() -> None:
    src, dst, start, length = sys.argv[1], sys.argv[2], float(sys.argv[3]), float(sys.argv[4])
    with wave.open(src, "rb") as w:
        params = w.getparams()
        first = round(start * params.framerate)
        count = round(length * params.framerate)
        if first + count > params.nframes:
            raise SystemExit(f"excerpt ends at {(first + count) / params.framerate:.2f} s, file is {params.nframes / params.framerate:.2f} s")
        w.setpos(first)
        frames = w.readframes(count)
    with wave.open(dst, "wb") as o:
        o.setnchannels(params.nchannels)
        o.setsampwidth(params.sampwidth)
        o.setframerate(params.framerate)
        o.writeframes(frames)
    for label, path in (("full", src), ("excerpt", dst)):
        with open(path, "rb") as f:
            print(label, hashlib.sha256(f.read()).hexdigest(), path)


if __name__ == "__main__":
    main()
