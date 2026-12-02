// node --test: the third-party notices (third-party.mjs) find the package of a bundled module and carry each licence's text.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { noticesFor, packageRoot } from './third-party.mjs';

/** A direct dependency's folder (web/node_modules; some packages export no package.json to resolve). */
const dir = (name) => fileURLToPath(new URL(`../node_modules/${name}`, import.meta.url));

test('a module path names its package: plain, scoped, under pnpm, with a query; app code has none', () => {
  assert.deepEqual(packageRoot('/w/node_modules/.pnpm/three@0.187.0/node_modules/three/build/three.module.js'),
    { name: 'three', dir: '/w/node_modules/.pnpm/three@0.187.0/node_modules/three' });
  assert.deepEqual(packageRoot('/w/node_modules/@firebase/app/dist/esm/index.esm.js?v=1'), { name: '@firebase/app', dir: '/w/node_modules/@firebase/app' });
  assert.equal(packageRoot('/w/src/site/landing/stage.ts'), null);
});

test('each package with its version and licence text; the font; a licence a package does not ship is added once in full', () => {
  const out = noticesFor(new Set([dir('three'), dir('lenis')]));
  assert.match(out, /^three 0\.187\.0 \(MIT\)\n\n.*Copyright/ms);
  assert.match(out, /^lenis 1\.3\.30 \(MIT\)\n\nThe MIT License/m);
  assert.match(out, /^Pretendard \(SIL Open Font License 1\.1\)/m);
  assert.doesNotMatch(out, /\(full text\)/);
  assert.ok(out.indexOf('lenis 1.3.30') < out.indexOf('three 0.187.0')); // sorted
  const firebase = noticesFor(new Set([dir('firebase')]));
  assert.match(firebase, /^firebase \d+\.\d+\.\d+ \(Apache-2\.0\)\n\nLicensed under the Apache-2\.0 licence/m);
  assert.match(firebase, /^Apache-2\.0 \(full text\)\n\nApache License\n\nVersion 2\.0, January 2004/m);
  assert.equal(noticesFor(new Set([dir('firebase')])), firebase); // deterministic
});
