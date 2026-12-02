// The licences of what the build ships (Gemini review 2026-12-02: three.js, Lenis, React, Firebase and the rest are MIT, Apache
// and others whose notices must travel with the copies). A Vite plugin: after bundling, every package any output module came
// from (its node_modules folder) is listed with its version, licence and its own LICENSE and NOTICE texts, in
// /third-party-notices.txt next to the pages; the public pages link to it. The font (public/fonts, SIL OFL) is listed too.
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

export const NOTICES_FILE = 'third-party-notices.txt';
const FONT_LICENSE = fileURLToPath(new URL('../public/fonts/Pretendard-LICENSE.txt', import.meta.url));
const require = createRequire(import.meta.url);
/** A text file with its line ends made plain (some licence files are CRLF). */
const read = (path) => readFileSync(path, 'utf8').replace(/\r\n?/g, '\n').trim();
/** Vite's own helpers in the output (module preload) come from virtual modules, not from a node_modules path. */
const VITE_DIR = dirname(require.resolve('vite/package.json'));
/**
 * Licence texts for packages that ship none of their own (the @firebase packages: Apache-2.0 in package.json only). The
 * Apache License 2.0 is copied from TypeScript's LICENSE.txt, which is exactly that text.
 */
const FULL_TEXTS = { 'Apache-2.0': () => read(join(dirname(require.resolve('typescript/package.json')), 'LICENSE.txt')) };

/** The package folder a module path is in: after the last `node_modules/`, one name or `@scope/name`. */
export function packageRoot(id) {
  const path = id.replace(/\\/g, '/').replace(/[?#].*$/, '');
  const at = path.lastIndexOf('/node_modules/');
  if (at < 0) return null;
  const rest = path.slice(at + '/node_modules/'.length).split('/');
  const name = rest[0].startsWith('@') ? `${rest[0]}/${rest[1]}` : rest[0];
  return { name, dir: path.slice(0, at + '/node_modules/'.length) + name };
}

/** A package's licence and notice files (LICENSE, LICENCE, COPYING, NOTICE in any case and extension). */
function texts(dir) {
  return readdirSync(dir).filter((f) => /^(licen[cs]e|copying|notice)(\.(md|txt|markdown))?$/i.test(f)).sort()
    .map((f) => read(join(dir, f)));
}

/** The notices for these package folders, one block each, sorted by name (deterministic). */
export function noticesFor(dirs) {
  const needed = new Set();
  const blocks = [...dirs].map((dir) => {
    const pkg = JSON.parse(readFileSync(join(dir, 'package.json'), 'utf8'));
    const license = typeof pkg.license === 'string' ? pkg.license : pkg.license?.type ?? 'see below';
    const body = texts(dir);
    if (!body.length) {
      if (!FULL_TEXTS[license]) throw new Error(`third-party notices: ${pkg.name} ships no licence text and ${license} has none here`);
      needed.add(license);
    }
    const text = body.length ? body.join('\n\n') : `Licensed under the ${license} licence; its full text is at the end of this file.`;
    return { name: pkg.name, text: `${pkg.name} ${pkg.version} (${license})\n\n${text}` };
  }).sort((a, b) => (a.name < b.name ? -1 : a.name > b.name ? 1 : 0));
  const font = `Pretendard (SIL Open Font License 1.1)\n\n${read(FONT_LICENSE)}`;
  const full = [...needed].sort().map((id) => `${id} (full text)\n\n${FULL_TEXTS[id]()}`);
  return ['Larmu web: third-party software and fonts', ...blocks.map((b) => b.text), font, ...full].join(`\n\n${'='.repeat(72)}\n\n`) + '\n';
}

export function thirdPartyNotices() {
  return {
    name: 'larmu-third-party-notices',
    apply: 'build',
    generateBundle(_options, bundle) {
      const dirs = new Set();
      for (const out of Object.values(bundle)) {
        if (out.type !== 'chunk') continue;
        for (const [id, mod] of Object.entries(out.modules)) {
          if (!mod.renderedLength) continue; // nothing of it in the output
          if (id.startsWith('\0vite/')) { dirs.add(VITE_DIR); continue; }
          const root = packageRoot(id);
          if (root && existsSync(join(root.dir, 'package.json'))) dirs.add(root.dir);
        }
      }
      this.emitFile({ type: 'asset', fileName: NOTICES_FILE, source: noticesFor(dirs) });
    },
  };
}
