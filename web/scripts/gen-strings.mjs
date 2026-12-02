// The web's dictionaries for the languages besides ko and en (docs/i18n-plan.md 2.4): ui-contract/i18n/l10n/<id>.json with
// en filled in for every key that is missing, stale or part of an incomplete plural (ui-contract/scripts/strings.mjs
// withFallback) → src/generated/strings/<id>.json, imported only when that language is shown. ko and en are bundled from
// strings.json directly. Shipped languages always; drafts with --drafts (the dev server) or LARMU_I18N_DRAFTS=1.
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { checkTranslation, withFallback } from '../../ui-contract/scripts/strings.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
export const OUTPUT_DIR = fileURLToPath(new URL('../src/generated/strings/', import.meta.url));

/** id → dictionary for every generated language. A malformed translation file fails like strings.mjs --check. */
export function dictionaries({ drafts = false } = {}) {
  const strings = JSON.parse(readFileSync(root + 'ui-contract/i18n/strings.json', 'utf8'));
  const languages = JSON.parse(readFileSync(root + 'ui-contract/i18n/languages.json', 'utf8'));
  const out = {};
  for (const l of languages) {
    if (l.id === 'ko' || l.id === 'en' || (l.status !== 'shipped' && !drafts)) continue;
    const file = `${root}ui-contract/i18n/l10n/${l.id}.json`;
    const entries = existsSync(file) ? JSON.parse(readFileSync(file, 'utf8')) : {};
    const result = checkTranslation(strings, l, entries);
    if (result.problems.length) throw new Error(`${file}: ${result.problems.length} problem(s), run node ui-contract/scripts/strings.mjs --check\n${result.problems.join('\n')}`);
    out[l.id] = withFallback(strings, result.fresh, entries);
  }
  return out;
}

export function writeDictionaries(options) {
  rmSync(OUTPUT_DIR, { recursive: true, force: true });
  mkdirSync(OUTPUT_DIR, { recursive: true });
  const all = dictionaries(options);
  for (const [id, dictionary] of Object.entries(all)) writeFileSync(`${OUTPUT_DIR}${id}.json`, `${JSON.stringify(dictionary)}\n`);
  return Object.keys(all);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  const ids = writeDictionaries({ drafts: process.argv.includes('--drafts') || process.env.LARMU_I18N_DRAFTS === '1' });
  console.log(`gen-strings: ${ids.length ? ids.join(', ') : 'no languages besides ko and en'}`);
}
