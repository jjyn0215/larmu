// node --test: generated/b2.css from ui-contract/b2-tokens.json (web v4 plan V0): every token under --b2- with its value,
// light on :root, dark when pinned and for the system's dark, the system's fonts for ja and zh, reduced motion; deterministic.
// That the JSON equals the design source, and its contrast, is ui-contract/scripts/check-b2-tokens.mjs.
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { B2, b2Css, DARK, LIGHT, prefixed, shared, writeB2Css } from './b2-tokens.mjs';

const tmp = mkdtempSync(join(tmpdir(), 'larmu-b2-'));
after(() => rmSync(tmp, { recursive: true, force: true }));

/** Custom properties per block of the generated CSS, @media blocks keyed `@media … | selector`. */
function blocks(css) {
  const text = css.replace(/\/\*[\s\S]*?\*\//g, '');
  const out = {}; const stack = []; let buf = '';
  for (const ch of text) {
    if (ch === '{') { stack.push(buf.trim().replace(/\s+/g, ' ')); buf = ''; }
    else if (ch === '}') {
      const sel = stack.pop();
      if (buf.includes(':')) {
        const d = (out[[...stack, sel].join(' | ')] ??= {});
        for (const decl of buf.split(';')) { const i = decl.indexOf(':'); if (i > 0) d[decl.slice(0, i).trim()] = decl.slice(i + 1).trim(); }
      }
      buf = '';
    } else buf += ch;
  }
  return out;
}
const unprefixed = (block) => Object.fromEntries(Object.entries(block).filter(([k]) => k.startsWith('--b2-')).map(([k, v]) => [k.slice(5), v.replace(/var\(--b2-/g, 'var(--')]));

test('every token comes out under --b2- with its value: light on :root, dark pinned and from the system', () => {
  const b = blocks(b2Css());
  assert.equal(b[':root']['color-scheme'], 'light');
  assert.deepEqual(unprefixed(b[':root']), { ...shared(), ...LIGHT });
  const darkOnly = { ...B2.color.dark, ...B2.shadow.dark };
  for (const sel of [":root[data-scheme='dark']", "@media (prefers-color-scheme: dark) | :root:not([data-scheme='light'])"]) {
    assert.equal(b[sel]['color-scheme'], 'dark', sel);
    assert.deepEqual(unprefixed(b[sel]), darkOnly, sel);
  }
  for (const sel of ['@media (prefers-reduced-motion: reduce) | :root', ':root.reduce-motion']) assert.deepEqual(unprefixed(b[sel]), B2.reduced, sel);
  for (const [lang, font] of Object.entries(B2.fontByLanguage)) assert.deepEqual(b[`:root:lang(${lang})`], { '--b2-font-sans': font });
  assert.deepEqual(Object.keys(B2.fontByLanguage).sort(), ['ja', 'zh-Hans', 'zh-Hant']);
});

test('references to other tokens are prefixed too, and every one resolves', () => {
  assert.equal(prefixed('inset 0 1px 0 var(--glass-hi), 0 2px red'), 'inset 0 1px 0 var(--b2-glass-hi), 0 2px red');
  const all = { ...shared(), ...DARK };
  for (const [k, v] of Object.entries({ ...shared(), ...LIGHT, ...DARK, ...B2.reduced })) {
    for (const [, ref] of String(v).matchAll(/var\(--([\w-]+)\)/g)) assert.ok(ref in all, `${k} reads --${ref}`);
  }
  assert.doesNotMatch(b2Css(), /var\(--(?!b2-)/);
});

test('the values the site was built on (site-b2.mjs before V0) stay, with the landing’s differences now B2’s (U4)', () => {
  const s = shared();
  assert.equal(LIGHT.focus, '#A8411A'); // the light ring is the link colour (3:1 on the light skies)
  assert.equal(LIGHT.focus, LIGHT['text-link']);
  assert.equal(DARK.focus, '#FF9C78');
  assert.equal(s['control-h'], '44px');
  assert.equal(s['control-h-sm'], '36px'); // U5: 36 to see, --tap-min to press
  assert.equal(s['tap-min'], '44px');
  assert.equal(LIGHT['scroll-thumb'], 'rgba(40, 32, 80, .28)');
  assert.equal(DARK['scroll-thumb'], 'rgba(255, 255, 255, .24)');
  assert.doesNotMatch(s['font-sans'], /Noto Sans JP/);
  assert.equal(s['sp-2'], '16px');
  assert.equal(s.r, '12px');
  assert.equal(LIGHT.text, '#1B1733');
  assert.equal(DARK['surface-solid'], '#151A3C');
  assert.equal(B2.reduced.move, '0px');
  assert.ok(!('dur-hold' in s) && 'dur-hold' in B2.omitted); // the web has no group hold (plan 5.1)
});

test('two runs write byte-identical CSS, and the build writes what the generator gives', () => {
  const a = writeB2Css(join(tmp, 'a.css'));
  const b = writeB2Css(join(tmp, 'b.css'));
  assert.equal(a, b);
  assert.equal(readFileSync(join(tmp, 'a.css'), 'utf8'), b2Css());
  assert.match(a, /^\/\* Generated from ui-contract\/b2-tokens\.json by web\/scripts\/b2-tokens\.mjs\. Do not edit\. \*\//);
  assert.doesNotMatch(a, /undefined|NaN|\[object/);
});

test('the site’s subset: every token the site’s stylesheets and scripts name, with what they refer to, at the same values; nothing of the app only', async () => {
  const { namesIn, siteSources, siteTokens, subset, writeB2SiteCss } = await import('./b2-tokens.mjs');
  const sources = siteSources();
  const site = siteTokens();
  const flat = (t) => ({ ...shared(t), ...t.color.light, ...t.shadow.light });
  const all = flat(B2);
  const kept = flat(site);
  // Every var(--b2-…) the site writes is a real token and in the subset (a typo is not, and fails here).
  const unresolved = (src, t) => { const k = flat(t); return [...namesIn(src)].filter((n) => !(n in k)); };
  assert.deepEqual(unresolved(sources, site), []);
  const typo = `${sources}\n.x { color: var(--b2-txet); }`;
  assert.deepEqual(unresolved(typo, siteTokens(B2, typo)), ['txet']);
  // Also checked against every mention of a token name in the site's sources, not only what the generator's var() pattern finds:
  // a reference written another way (spaces inside var(), a fallback) still has to be in the subset.
  const mentioned = new Set([...sources.matchAll(/--b2-([a-z0-9]+(?:-[a-z0-9]+)*)/g)].map((m) => m[1]));
  for (const name of mentioned) assert.ok(name in kept || !(name in all), `the site names --b2-${name}`);
  assert.ok(mentioned.size >= namesIn(sources).size);
  assert.deepEqual([...namesIn('a { color: var( --b2-text ); b: var(--b2-sp-1, 8px) }')], ['text', 'sp-1']);
  for (const [k, v] of Object.entries(kept)) assert.equal(v, all[k], k);
  for (const [k, v] of Object.entries(site.color.dark)) assert.equal(v, B2.color.dark[k], `dark ${k}`);
  // what a kept value refers to is kept too (the shadows read --glass-hi)
  for (const v of Object.values({ ...kept, ...site.color.dark, ...site.shadow.dark })) for (const ref of namesIn(prefixed(v))) assert.ok(ref in kept, `--b2-${ref}`);
  assert.ok(!('group-coral' in kept) && !('ring-sky-1' in kept) && !('surface-skeleton' in kept), 'app-only colours stay out');
  assert.deepEqual(subset(B2, ['glass-hi']).color.light, { 'glass-hi': B2.color.light['glass-hi'] });
  const css = writeB2SiteCss(join(tmp, 'site.css'));
  assert.ok(css.length < b2Css().length / 2, `${css.length} of ${b2Css().length}`);
  assert.match(css, /^\/\* Generated from ui-contract\/b2-tokens\.json/);
  assert.match(css, /:root\[data-scheme='dark'\] \{/);
});
