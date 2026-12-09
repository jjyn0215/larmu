// node --test: lint-b2.mjs finds every kind of value outside the B2 tokens, lets tokens and neutral keywords through, and the
// web's B2 stylesheets have none (web v4 plan V0).
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { after, test } from 'node:test';
import { lintB2, lintCss, targetFiles } from './lint-b2.mjs';

const tmp = mkdtempSync(join(tmpdir(), 'larmu-lint-b2-'));
after(() => rmSync(tmp, { recursive: true, force: true }));
const kinds = (css) => lintCss(css).map(([kind]) => kind);

test('tokens, local custom properties and neutral keywords pass', () => {
  assert.deepEqual(lintCss(`
    .a { padding: var(--b2-sp-0) var(--b2-sp-2); margin: 0 auto; gap: calc(var(--b2-sp-1) * 2); border-radius: var(--b2-r) var(--b2-r) 0 0; }
    .b { color: var(--b2-text); background: transparent; font: inherit; font-size: var(--b2-fs-md); line-height: normal; }
    .c { transition: opacity var(--b2-dur) var(--b2-ease-out); animation: spin var(--b2-dur-shimmer) linear infinite; }
    .d { --val: 50%; background: linear-gradient(90deg, var(--b2-accent-b) var(--val), var(--b2-border-strong) var(--val)); width: 40px; }
    @media (forced-colors: active) { .e { border: 1px solid ButtonText; } }
    .f { padding-bottom: env(safe-area-inset-bottom); }
  `), []);
});

test('the stacking order: a z-index is a layer of ds/layers.css or a small number inside one component (V6 review P1-2)', () => {
  assert.deepEqual(lintCss('.a { z-index: var(--layer-dialog); } .b { z-index: 1; } .c { z-index: -1; } .d { z-index: auto; }'), []);
  assert.deepEqual(kinds('.a { z-index: 90; }'), ['layer']);
  assert.deepEqual(kinds('.a { z-index: 1000; }'), ['layer']);
  assert.deepEqual(kinds('.a { z-index: var(--layer-modal); }'), ['unknown layer']);
  assert.deepEqual(kinds('.a { z-index: var(--z-top); }'), ['foreign token', 'layer']);
});

test('raw colours, spacing, radii, type and motion are found, and another token set', () => {
  assert.deepEqual(kinds('.a { color: #FF946E; }'), ['colour']);
  assert.deepEqual(kinds('.a { background: rgba(0, 0, 0, .5); }'), ['colour']);
  assert.deepEqual(kinds('.a { border-color: white; }'), ['colour']);
  assert.deepEqual(kinds('.a { padding: 12px var(--b2-sp-1); }'), ['spacing']);
  assert.deepEqual(kinds('.a { margin-top: 4px; }'), ['spacing']);
  assert.deepEqual(kinds('.a { gap: calc(var(--b2-sp-1) + 2px); }'), ['spacing']);
  assert.deepEqual(kinds('.a { border-radius: 10px; }'), ['radius']);
  assert.deepEqual(kinds('.a { font-size: 15px; }'), ['type']);
  assert.deepEqual(kinds('.a { font-weight: 650; }'), ['type']);
  assert.deepEqual(kinds('.a { font: 600 14px sans-serif; }'), ['type']);
  assert.deepEqual(kinds('.a { transition: opacity .2s ease; }'), ['motion']);
  assert.deepEqual(kinds('.a { animation-timing-function: cubic-bezier(.2, .8, .2, 1); }'), ['motion']);
  assert.deepEqual(kinds('.a { color: var(--focus); }'), ['foreign token']); // the app's old tokens
  assert.deepEqual(kinds('.a { padding: var(--w-pad); }'), ['foreign token']);
  assert.deepEqual(kinds('.a { background: linear-gradient(90deg, var(--b2-accent-b) var(--b2-val), transparent); }'), ['unknown token']); // a local renamed to a token
  assert.deepEqual(kinds('.a { color: var(--b2-txt); }'), ['unknown token']);
});

test('the targets: every stylesheet under src/ds and site/b2.css; a missing folder is no file', () => {
  mkdirSync(join(tmp, 'src/ds/inner'), { recursive: true });
  mkdirSync(join(tmp, 'src/site'), { recursive: true });
  writeFileSync(join(tmp, 'src/site/b2.css'), '.a { color: var(--b2-text); }');
  writeFileSync(join(tmp, 'src/ds/inner/x.css'), '.x { padding: 3px; }');
  writeFileSync(join(tmp, 'src/ds/y.ts'), 'export {}');
  assert.deepEqual(targetFiles(tmp).map((f) => f.slice(tmp.length + 1)), ['src/site/b2.css', 'src/ds/inner/x.css']);
  assert.deepEqual(lintB2(tmp), [['src/ds/inner/x.css', 'spacing', '.x', 'padding: 3px']]);
  assert.deepEqual(targetFiles(tmp, ['src/none']), []);
});

test('the web\'s B2 stylesheets take every value from the tokens', () => {
  assert.ok(targetFiles().length >= 1);
  assert.deepEqual(lintB2(), []);
});
