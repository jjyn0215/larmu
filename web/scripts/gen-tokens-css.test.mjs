// node --test: the build-time token CSS reproduces design/final exactly and is deterministic; the i18n contract imports as JSON.
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';
import strings from '../../ui-contract/i18n/strings.json' with { type: 'json' };
import { norm, parseCss } from '../../ui-contract/scripts/check-tokens.mjs';
import { validate } from '../../ui-contract/scripts/strings.mjs';
import { generateCss, TOKENS_PATH, writeTokensCss } from './gen-tokens-css.mjs';

const design = (p) => readFileSync(fileURLToPath(new URL(`../../design/final/${p}`, import.meta.url)), 'utf8');
const tokens = JSON.parse(readFileSync(TOKENS_PATH, 'utf8'));
const tmp = mkdtempSync(join(tmpdir(), 'larmu-tokens-'));
/** The `@supports not (linear())` block apart (W6): the rest is what browsers with linear() use. */
const FALLBACK = /@supports not \(transition-timing-function: linear\(0, 1\)\) \{([^{}]*\{[^{}]*\})\s*\}/;
const main = (css) => css.replace(FALLBACK, '');
/** design/final/js/motion.js install() in a VM: the --ease-/--dur- properties it sets, with or without CSS linear(). */
function motionJs(hasLinear) {
  const props = {};
  const html = { style: { setProperty: (k, v) => { props[k] = v; } }, dataset: {} };
  const media = { matches: false, addEventListener() {} };
  const context = { window: { LA: {}, matchMedia: () => media, CSS: { supports: () => hasLinear } }, document: { documentElement: html, addEventListener() {} } };
  context.CSS = context.window.CSS;
  vm.createContext(context);
  vm.runInContext(design('js/motion.js'), context);
  return props;
}
after(() => rmSync(tmp, { recursive: true, force: true }));

test('two runs write byte-identical CSS', () => {
  const a = writeTokensCss(TOKENS_PATH, join(tmp, 'a.css'));
  const b = writeTokensCss(TOKENS_PATH, join(tmp, 'b.css'));
  assert.equal(a, b);
  assert.deepEqual(readFileSync(join(tmp, 'a.css')), readFileSync(join(tmp, 'b.css')));
  assert.doesNotMatch(a, /undefined|NaN|\[object/);
});

test('every design tokens.css custom property comes out with the same value', () => {
  const generated = parseCss(main(generateCss(tokens)));
  const source = parseCss(design('css/tokens.css'));
  const pairs = {
    ':root': ':root',
    "[data-noblur='1'] [data-theme], [data-noblur='1'][data-theme]": "html[data-noblur='1'] .skyhost",
  };
  for (const name of Object.keys(tokens.sky.stages)) pairs[`[data-sky='${name}']`] = `.skyhost[data-sky='${name}']`;
  for (const name of Object.keys(tokens.theme.themes)) pairs[`[data-theme='${name}']`] = `.skyhost[data-theme='${name}']`;
  let compared = 0;
  for (const [ours, theirs] of Object.entries(pairs)) {
    const have = generated[ours];
    assert.ok(have, `generated CSS lacks ${ours}`);
    for (const [k, v] of Object.entries(source[theirs])) {
      if (!k.startsWith('--') && k !== 'color-scheme') continue;
      assert.equal(norm(have[k] ?? 'missing'), norm(v), `${ours} ${k}`);
      compared++;
    }
    // Only the README/app.css blur radii and the spring easings are additions to tokens.css.
    const extra = Object.keys(have).filter((k) => !(k in source[theirs]));
    assert.deepEqual(extra.filter((k) => !/^--(blur-|ease-|dur-)/.test(k)), [], `${ours} has properties tokens.css lacks`);
  }
  assert.ok(compared >= 140, `compared only ${compared}`); // 148 on 2026-10-23

  const registered = (css) => Object.fromEntries([...css.matchAll(/@property\s+--([\w-]+)\s*\{[^}]*initial-value:\s*([^;]+);/g)].map((m) => [m[1], norm(m[2])]));
  assert.deepEqual(registered(main(generateCss(tokens))), registered(design('css/tokens.css')));
});

test('spring easings equal the design motion engine (motion.js install())', () => {
  const props = motionJs(true);
  const root = parseCss(main(generateCss(tokens)))[':root'];
  const names = Object.keys(tokens.motion.springs);
  assert.deepEqual(Object.keys(props).filter((k) => k.startsWith('--ease-')).sort(), names.map((k) => `--ease-${k}`).sort());
  for (const k of names) {
    assert.equal(root[`--ease-${k}`], props[`--ease-${k}`], `--ease-${k}`);
    assert.equal(root[`--dur-${k}`], props[`--dur-${k}`], `--dur-${k}`);
  }
  // README 모션 스펙: nav 621ms, sheet 671ms, morph 392ms, rise 637ms.
  assert.deepEqual(['nav', 'sheet', 'morph', 'rise'].map((k) => root[`--dur-${k}`]), ['621ms', '671ms', '392ms', '637ms']);
});

test('[W6] browsers without CSS linear() (Safari < 17.2, Firefox < 112) get the motion engine\'s fallback curves', () => {
  const props = motionJs(false);
  const block = FALLBACK.exec(generateCss(tokens));
  assert.ok(block, 'no @supports not (linear()) block');
  const fallback = parseCss(block[1])[':root'];
  const names = Object.keys(tokens.motion.springs);
  assert.deepEqual(Object.keys(fallback).sort(), names.map((k) => `--ease-${k}`).sort()); // durations stay
  for (const k of names) assert.equal(norm(fallback[`--ease-${k}`]), norm(props[`--ease-${k}`]), `--ease-${k}`);
  assert.ok(names.some((k) => /1\.3/.test(fallback[`--ease-${k}`])) && names.some((k) => !/1\.3/.test(fallback[`--ease-${k}`])));
});

test('ui-contract strings import directly: every key has ko and en, {app} already written as Larmu', () => {
  assert.ok(Object.keys(strings).length >= 968);
  assert.deepEqual(validate(strings), []);
  assert.equal(strings['notif.title'].en, 'Allow Larmu to send you notifications?');
  assert.equal(strings['tabs.today'].ko, '오늘');
});
