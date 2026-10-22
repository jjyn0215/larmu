#!/usr/bin/env node
// Extracts ui-contract/i18n/{en,ko}.json from design/final/js/i18n.js (the design's ko/en dictionary, the upstream source).
//   node ui-contract/scripts/extract-i18n.mjs          write the JSON files
//   node ui-contract/scripts/extract-i18n.mjs --check  fail unless the JSON files equal a fresh extraction byte for byte
// {app} is replaced with the appName entry of the same language (Larmu), so no platform has to substitute it.
// Keys are sorted; values are kept verbatim (whitespace, newlines and typographic quotes included).
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';

const root = fileURLToPath(new URL('../../', import.meta.url));
const SOURCE = 'design/final/js/i18n.js';
const LANGS = { ko: 0, en: 1 };

export function extract(sourceText) {
  // i18n.js is an IIFE that only builds LA.STR and helper functions at load time; nothing runs that needs a DOM.
  const context = { window: { LA: {} } };
  vm.createContext(context);
  vm.runInContext(sourceText, context, { filename: SOURCE });
  const str = context.window.LA.STR;
  if (!str || typeof str !== 'object') throw new Error(`${SOURCE}: LA.STR not defined`);
  const keys = Object.keys(str);

  // Independent count from the source text: a duplicated key in the object literal would silently overwrite.
  const body = sourceText.slice(sourceText.indexOf('const STR = {'), sourceText.indexOf('\n  };', sourceText.indexOf('const STR = {')));
  const literalKeys = [...body.matchAll(/(?:^|[{,\s])(?:'([^']+)'|([A-Za-z_$][\w$]*))\s*:\s*\[/g)].map((m) => m[1] ?? m[2]);
  const duplicates = literalKeys.filter((k, i) => literalKeys.indexOf(k) !== i);
  if (duplicates.length) throw new Error(`${SOURCE}: duplicate keys ${duplicates.join(', ')}`);
  if (literalKeys.length !== keys.length || literalKeys.some((k) => !(k in str))) {
    throw new Error(`${SOURCE}: literal scan found ${literalKeys.length} keys, LA.STR has ${keys.length}`);
  }

  const out = {};
  for (const [lang, index] of Object.entries(LANGS)) {
    const app = str.appName[index];
    const entries = {};
    for (const key of [...keys].sort()) {
      const pair = str[key];
      if (!Array.isArray(pair) || pair.length !== 2 || pair.some((v) => typeof v !== 'string')) throw new Error(`${key}: not a [ko, en] string pair`);
      entries[key] = pair[index].split('{app}').join(app);
    }
    out[lang] = entries;
  }
  return out;
}

export const render = (entries) => JSON.stringify(entries, null, 2) + '\n';

function main() {
  const check = process.argv.includes('--check');
  const fresh = extract(readFileSync(root + SOURCE, 'utf8'));
  let failed = false;
  for (const lang of Object.keys(LANGS)) {
    const path = `ui-contract/i18n/${lang}.json`;
    const text = render(fresh[lang]);
    if (!check) { writeFileSync(root + path, text); continue; }
    let current = '';
    try { current = readFileSync(root + path, 'utf8'); } catch { /* reported below */ }
    if (current === text) continue;
    failed = true;
    const have = current ? JSON.parse(current) : {};
    const want = fresh[lang];
    const missing = Object.keys(want).filter((k) => !(k in have));
    const extra = Object.keys(have).filter((k) => !(k in want));
    const changed = Object.keys(want).filter((k) => k in have && have[k] !== want[k]);
    console.error(`${path} differs from ${SOURCE}: missing ${missing.length} [${missing.slice(0, 10)}], extra ${extra.length} [${extra.slice(0, 10)}], changed ${changed.length} [${changed.slice(0, 10)}]` +
      (missing.length + extra.length + changed.length === 0 ? ' (formatting/order only)' : ''));
  }
  const count = Object.keys(fresh.en).length;
  if (failed) process.exit(1);
  console.log(`${check ? 'checked' : 'wrote'} ui-contract/i18n/{ko,en}.json: ${count} keys each, equal to ${SOURCE}`);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) main();
