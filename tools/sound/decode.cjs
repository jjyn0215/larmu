#!/usr/bin/env node
/*
 * Decodes a compressed sound (OGG Vorbis, MP3, ...) to a mono 48 kHz 32-bit PCM WAV with headless Chrome's own decoder,
 * because the dev container has no audio decoder (no ffmpeg, oggdec, sox). Uses the Playwright already in web/node_modules.
 *
 *   node tools/sound/decode.cjs <input> <output.wav>
 *
 * The input is treated as data only: its bytes are handed to decodeAudioData on a blank page (Chrome's sandboxed decoder)
 * and only the decoded samples come back. Channels are averaged to mono; Chrome resamples to 48 kHz.
 */
const fs = require('fs');
const path = require('path');

const repo = path.resolve(__dirname, '..', '..');
const { chromium } = require(require.resolve('@playwright/test', { paths: [path.join(repo, 'web')] }));

async function main() {
  const [input, output] = process.argv.slice(2);
  if (!input || !output) throw new Error('usage: decode.cjs <input> <output.wav>');
  const b64 = fs.readFileSync(input).toString('base64');
  const browser = await chromium.launch({ channel: 'chrome' });
  try {
    const page = await browser.newPage();
    const samples = await page.evaluate(async (data) => {
      const bytes = Uint8Array.from(atob(data), (c) => c.charCodeAt(0));
      const ctx = new OfflineAudioContext(1, 1, 48000);
      const buf = await ctx.decodeAudioData(bytes.buffer);
      const mono = new Float32Array(buf.length);
      for (let c = 0; c < buf.numberOfChannels; c++) {
        const ch = buf.getChannelData(c);
        for (let i = 0; i < ch.length; i++) mono[i] += ch[i] / buf.numberOfChannels;
      }
      return { rate: buf.sampleRate, channels: buf.numberOfChannels, data: Array.from(mono) };
    }, b64);
    if (samples.rate !== 48000) throw new Error(`decoded at ${samples.rate} Hz, expected 48000`);
    const n = samples.data.length;
    const out = Buffer.alloc(44 + n * 4);
    out.write('RIFF', 0); out.writeUInt32LE(36 + n * 4, 4); out.write('WAVE', 8);
    out.write('fmt ', 12); out.writeUInt32LE(16, 16); out.writeUInt16LE(1, 20); out.writeUInt16LE(1, 22);
    out.writeUInt32LE(48000, 24); out.writeUInt32LE(48000 * 4, 28); out.writeUInt16LE(4, 32); out.writeUInt16LE(32, 34);
    out.write('data', 36); out.writeUInt32LE(n * 4, 40);
    for (let i = 0; i < n; i++) {
      const v = Math.max(-1, Math.min(1, samples.data[i]));
      out.writeInt32LE(Math.round(v * 2147483647), 44 + i * 4);
    }
    fs.writeFileSync(output, out);
    console.log(`${path.basename(input)}: ${(n / 48000).toFixed(2)} s, ${samples.channels} ch -> mono 48 kHz`);
  } finally {
    await browser.close();
  }
}

main().catch((e) => { console.error(String(e)); process.exit(1); });
