// WCAG contrast of each section's text tone on its sky stage. The sky is sampled the way the page paints it (app formula:
// s1 0%, s2 34%, s3 70%, s4 100% plus the bottom glow at 50% 108%, 130% x 52%, fading out at 72%), down the centre of the
// screen. Section text sits in the top 72% of a screen (phones and the glow take the rest), so that band decides; the full
// height is listed too. Run: node scripts/contrast.mjs
import { readSky, mix, parse } from '../sky-tokens.mjs';

const lin = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; };
const lum = ([r, g, b]) => 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
const over = (fg, bg) => [0, 1, 2].map((i) => fg[i] * fg[3] + bg[i] * (1 - fg[3]));
const ratio = (a, b) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };

function skyAt(s, y) {
  const stops = [[0, s.s1], [0.34, s.s2], [0.70, s.s3], [1, s.s4]];
  let c = s.s4;
  for (let i = 0; i < 3; i++) if (y <= stops[i + 1][0]) { c = mix(stops[i][1], stops[i + 1][1], (y - stops[i][0]) / (stops[i + 1][0] - stops[i][0])); break; }
  const d = Math.abs(1.08 - y) / 0.52; // distance from the glow centre in its radii (centre column)
  const k = Math.max(0, 1 - d / 0.72);
  return over([...s.glow.slice(0, 3), s.glow[3] * k], c.slice(0, 3));
}

export function worst(stageName, tone, key, top = 0.72) {
  const { stages, themes } = readSky();
  const s = stages[stageName], fg = parse(themes[tone].colors[key]);
  let w = Infinity;
  for (let y = 0; y <= top + 1e-9; y += 0.02) { const bg = skyAt(s, y); w = Math.min(w, ratio(over(fg, bg), bg)); }
  return w;
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const sections = { dawn: 'dark', first: 'dark', day: 'light', night: 'dark' };
  const rows = [];
  for (const [name, tone] of Object.entries(sections)) for (const key of ['ink', 'ink-2', 'ink-3']) {
    rows.push({ stage: name, tone, text: key, 'top 72%': +worst(name, tone, key).toFixed(2), 'full height': +worst(name, tone, key, 1).toFixed(2) });
  }
  console.table(rows);
}
