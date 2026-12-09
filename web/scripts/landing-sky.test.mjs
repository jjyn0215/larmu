// node --test: the landing's sky (landing-sky.mjs) under the site's B2 tokens (b2-tokens.mjs): deterministic, the morning sky in
// light and the app's night sky in dark, and B2's text AA on every sky as drawn (glow included) and on the cross-fades.
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { EMPHASIS, landingSkyCss, mix, MORNING, MORNING_INK, MORNING_ROOT, parse, STAGES, TOKENS_PATH, writeLandingSkyCss } from './landing-sky.mjs';
import { DARK, LIGHT } from './b2-tokens.mjs';

const tokens = JSON.parse(readFileSync(TOKENS_PATH, 'utf8'));
const tmp = mkdtempSync(join(tmpdir(), 'larmu-landing-sky-'));
after(() => rmSync(tmp, { recursive: true, force: true }));

const lin = (c) => { c /= 255; return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; };
const luminance = ([r, g, b]) => 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
const over = (fg, bg) => fg.slice(0, 3).map((v, i) => v * fg[3] + bg[i] * (1 - fg[3])).concat(1);
/** WCAG contrast of an ink as it shows on an opaque ground: a translucent ink is laid over the ground first (a clear ink is 1:1). */
const contrast = (fg, bg) => {
  assert.equal(bg[3] ?? 1, 1, 'the ground must be opaque');
  const [x, y] = [luminance(over(fg, bg)), luminance(bg)].sort((p, q) => q - p);
  return (x + 0.05) / (y + 0.05);
};
const parsed = (stage) => Object.fromEntries(['s1', 's2', 's3', 's4', 'glow'].map((k) => [k, parse(stage[k])]));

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
const check = (what, fg, bg, min = 4.5) => { const c = contrast(fg, bg); assert.ok(c >= min, `${what}: ${c.toFixed(2)}`); };

test('contrast measures an ink as it shows: a clear ink on a ground is 1:1, a half-clear one less than the opaque one', () => {
  const ground = parse('#FFFBFA');
  assert.equal(contrast(parse('rgba(27, 23, 51, 0)'), ground), 1);
  assert.ok(contrast(parse('rgba(27, 23, 51, .5)'), ground) < contrast(parse('#1B1733'), ground));
  assert.throws(() => contrast(parse('#1B1733'), parse('rgba(255, 255, 255, .5)')), /opaque/);
});

test('light: each stage is the morning sky (no stars), in the order the page shows them; dark: the app’s night sky everywhere', () => {
  const out = landingSkyCss(tokens);
  assert.deepEqual(STAGES, ['dawn', 'first-light', 'day', 'night']);
  for (const name of STAGES) {
    const m = MORNING[name];
    assert.ok(out.includes(`.lp [data-sky='${name}'] { --s1: ${m.s1}; --s2: ${m.s2}; --s3: ${m.s3}; --s4: ${m.s4}; --glow: ${m.glow}; --stars: 0; --lp-ink: ${MORNING_INK[name]}; }`), name);
  }
  const night = tokens.sky.stages.night;
  for (const scope of [":root[data-scheme='dark'] .lp", ":root:not([data-scheme='light']) .lp"]) {
    assert.ok(out.includes(`${scope} [data-sky] { --s1: ${night.s1}; --s2: ${night.s2}; --s3: ${night.s3}; --s4: ${night.s4}; --glow: ${night.glow}; --stars: ${night.stars};`), scope);
  }
  assert.match(out, /@media \(prefers-color-scheme: dark\) \{ :root:not\(\[data-scheme='light'\]\) \.lp \[data-sky\]/);
  assert.ok(out.includes(`:root { --lp-root: ${MORNING_ROOT}; --lp-em-a: ${EMPHASIS.light[0]}; --lp-em-b: ${EMPHASIS.light[1]}; }`));
  // The sky's properties registered here (the landing does not load the app's tokens.css).
  for (const k of ['s1', 's2', 's3', 's4', 'glow']) assert.ok(out.includes(`@property --${k} { syntax: '<color>'; inherits: true;`), k);
  assert.ok(out.includes("@property --stars { syntax: '<number>'; inherits: true; initial-value: 0; }"));
  assert.ok(out.includes(`:root[data-scheme='dark'] { --lp-root: ${night.s1}; --lp-em-a: ${EMPHASIS.dark[0]}; --lp-em-b: ${EMPHASIS.dark[1]}; }`));
  assert.ok(out.includes("--stars: 0.9; --lp-ink: var(--b2-text); }")); // dark: B2's text
  // Bright: every stop of every stage lighter than the app's day sky overhead.
  for (const name of STAGES) for (const k of ['s1', 's2', 's3', 's4']) assert.ok(luminance(parse(MORNING[name][k])) > luminance(parse(tokens.sky.stages.day.s1)), `${name} ${k}`);
});

test('light: B2’s text, secondary and dim text, links and the focus ring are AA down every morning sky and across every cross-fade', () => {
  const light = LIGHT; // the light focus ring is B2's link colour (web v4 plan U4)
  const inks = ['text', 'text-2', 'text-3', 'text-link'];
  for (const name of STAGES) {
    const s = parsed(MORNING[name]);
    for (let i = 0; i <= 100; i++) {
      const bg = skyAt(s, i / 100);
      for (const ink of inks) check(`${ink} on ${name} at ${i} %`, parse(light[ink]), bg);
      check(`focus on ${name} at ${i} %`, parse(light.focus), bg, 3);
      // A primary button's label on its gradient's lighter end; the floating bar's text on its surface.
      check('on-accent', parse(light['on-accent']), parse(light['accent-a']));
      check('bar text', parse(light.text), over(parse(light['surface-solid']), bg));
    }
  }
  // The fixed sky cross-fades between neighbouring stages (landing.ts): halfway is no darker than AA allows.
  for (let j = 1; j < STAGES.length; j++) {
    const a = parsed(MORNING[STAGES[j - 1]]), b = parsed(MORNING[STAGES[j]]);
    for (let i = 0; i <= 20; i++) for (const k of [0.25, 0.5, 0.75]) {
      const y = i / 20, bg = mix(skyAt(a, y), skyAt(b, y), k);
      for (const ink of inks) check(`${ink} between ${STAGES[j - 1]} and ${STAGES[j]}`, parse(light[ink]), bg);
    }
  }
});

test('dark: B2’s text and links are AA down the night sky, the focus ring 3:1', () => {
  const night = parsed(tokens.sky.stages.night);
  for (let i = 0; i <= 100; i++) {
    const bg = skyAt(night, i / 100);
    for (const ink of ['text', 'text-2', 'text-3', 'text-link']) check(`${ink} at ${i} %`, parse(DARK[ink]), bg);
    check(`focus at ${i} %`, parse(DARK.focus), bg, 3);
  }
  check('on-accent', parse(DARK['on-accent']), parse(DARK['accent-a']));
});

test('the titles’ ink is AA on each whole morning sky; the key word’s two inks and their middle on first light (light) and the night (dark)', () => {
  for (const name of STAGES) {
    const s = parsed(MORNING[name]);
    for (let i = 0; i <= 100; i++) check(`ink on ${name} at ${i} %`, parse(MORNING_INK[name]), skyAt(s, i / 100));
  }
  const night = parsed(tokens.sky.stages.night);
  for (const [scheme, sky] of [['light', parsed(MORNING.dawn)], ['dark', night]]) {
    const [a, b] = EMPHASIS[scheme].map(parse);
    for (const ink of [a, b, mix(a, b, 0.5)]) for (let i = 0; i <= 100; i++) check(`${scheme} key word at ${i} %`, ink, skyAt(sky, i / 100));
  }
});

test('deterministic: the written files are what the generators give, twice', () => {
  const a = writeLandingSkyCss(TOKENS_PATH, join(tmp, 'a.css'));
  const b = writeLandingSkyCss(TOKENS_PATH, join(tmp, 'b.css'));
  assert.equal(a, b);
  assert.equal(readFileSync(join(tmp, 'a.css'), 'utf8'), landingSkyCss(tokens));
  assert.doesNotMatch(a, /undefined|NaN/);
});
