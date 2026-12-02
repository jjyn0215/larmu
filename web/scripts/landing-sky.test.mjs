// node --test: the landing's sky (landing-sky.mjs) comes from the app's tokens, is deterministic, and keeps the chapters' text AA.
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { css, FIRST_LIGHT, firstLight, landingSkyCss, mix, parse, TOKENS_PATH, writeLandingSkyCss } from './landing-sky.mjs';

const tokens = JSON.parse(readFileSync(TOKENS_PATH, 'utf8'));
const tmp = mkdtempSync(join(tmpdir(), 'larmu-landing-sky-'));
after(() => rmSync(tmp, { recursive: true, force: true }));

const lin = (c) => { c /= 255; return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; };
const luminance = ([r, g, b]) => 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
const over = (fg, bg) => fg.slice(0, 3).map((v, i) => v * fg[3] + bg[i] * (1 - fg[3])).concat(1);
const contrast = (a, b) => { const [x, y] = [luminance(a), luminance(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };

/**
 * The sky at a height of the screen (0 top, 1 bottom) down its middle, as landing.css draws it: the four stops at 0, 34, 70
 * and 100 %, under the glow (an ellipse with a vertical radius of 52 % of the height, centred 8 % below the bottom, clear from 72 % of it).
 */
function skyAt(stage, y) {
  const stops = [[0, stage.s1], [0.34, stage.s2], [0.7, stage.s3], [1, stage.s4]];
  const i = y <= 0.34 ? 0 : y <= 0.7 ? 1 : 2;
  const [[a, ca], [b, cb]] = [stops[i], stops[i + 1]];
  const sky = mix(ca, cb, (y - a) / (b - a));
  const glow = [...stage.glow];
  glow[3] *= Math.max(0, 1 - (1.08 - y) / 0.52 / 0.72);
  return over(glow, sky);
}

test('first light is dawn moved toward day by FIRST_LIGHT, overhead more than the horizon', () => {
  const f = firstLight(tokens);
  const { dawn, day } = tokens.sky.stages;
  for (const k of ['s1', 's2', 's3', 's4', 'glow']) assert.deepEqual(f[k], mix(parse(dawn[k]), parse(day[k]), FIRST_LIGHT[k]));
  assert.ok(FIRST_LIGHT.s1 > 0 && FIRST_LIGHT.s1 >= FIRST_LIGHT.s4);
  assert.ok(f.stars < dawn.stars && f.stars > day.stars);
  assert.match(landingSkyCss(tokens), new RegExp(`\\.lp \\[data-sky='first-light'\\] \\{ --s1: ${css(f.s1).replace(/[()/]/g, '\\$&')};`));
});

test('the dark theme\u2019s text is AA everywhere on first light: ink and ink-2 down the whole screen, a button\u2019s label on its chip, the horizon under the full glow', () => {
  const f = firstLight(tokens);
  const dark = tokens.theme.themes.dark.colors;
  const check = (what, fg, bg) => { const c = contrast(fg, bg); assert.ok(c >= 4.5, `${what}: ${c.toFixed(2)}`); };
  for (let i = 0; i <= 100; i++) {
    const y = i / 100, bg = skyAt(f, y);
    for (const ink of ['ink', 'ink-2']) check(`${ink} at ${i} %`, over(parse(dark[ink]), bg), bg);
    check(`.lp-btn at ${i} %`, parse(dark.ink), over(parse(dark.chip), bg)); // the web chapter's button: ink on --chip
  }
  const horizon = over(f.glow, f.s4); // the app's own rule (check-tokens): the glow at full strength over s4
  check('ink-2 on s4 + glow', over(parse(dark['ink-2']), horizon), horizon);
});

test('dark (pinned, or the system’s with nothing pinned): every section under the night sky in the dark theme', () => {
  const out = landingSkyCss(tokens);
  const night = tokens.sky.stages.night;
  for (const scope of [":root[data-scheme='dark'] .lp", ":root:not([data-scheme='light']) .lp"]) {
    assert.ok(out.includes(`${scope} [data-sky] { --s1: ${night.s1}; --s2: ${night.s2}; --s3: ${night.s3}; --s4: ${night.s4}; --glow: ${night.glow};`), scope);
    assert.ok(out.includes(`${scope} [data-theme] { color-scheme: dark; --ink: ${tokens.theme.themes.dark.colors.ink};`), scope);
  }
  assert.match(out, /@media \(prefers-color-scheme: dark\) \{ :root:not\(\[data-scheme='light'\]\)/);
  assert.ok(out.includes(":root[data-scheme='dark'] { color-scheme: dark; }"));
  assert.ok(out.includes(":root:not([data-scheme='light']) { color-scheme: dark; } }"));
  assert.ok(out.includes(`--lp-root: ${night.s1}; --lp-sun: ${tokens.theme.themes.dark.colors.accent};`));
});

test('deterministic: the written file is what landingSkyCss gives, twice', () => {
  const a = writeLandingSkyCss(TOKENS_PATH, join(tmp, 'a.css'));
  const b = writeLandingSkyCss(TOKENS_PATH, join(tmp, 'b.css'));
  assert.equal(a, b);
  assert.equal(readFileSync(join(tmp, 'a.css'), 'utf8'), landingSkyCss(tokens));
  assert.doesNotMatch(a, /undefined|NaN/);
});
