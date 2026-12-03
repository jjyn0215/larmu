// The web's dictionaries for the languages besides ko and en (docs/i18n-plan.md 2.4): ui-contract/i18n/l10n/<id>.json with
// en filled in for every key that is missing, stale or part of an incomplete plural (ui-contract/scripts/strings.mjs
// withFallback) → src/generated/strings/<id>.json, imported only when that language is shown. ko and en are bundled from
// strings.json directly. Shipped languages always; drafts with --drafts (the dev server) or LARMU_I18N_DRAFTS=1.
// Before writing it runs the contract's language checks (strings.mjs checkLanguages): a shipped language with missing or
// stale keys fails the build unless languages.json allows it; --release (or LARMU_RELEASE=1, a deploy build) refuses that too.
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { PSEUDO, pseudo } from '../../ui-contract/scripts/pseudo.mjs';
import { checkLanguages, checkTranslation, withFallback } from '../../ui-contract/scripts/strings.mjs';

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
  // en-XA, the pseudo-locale, with the drafts (the dev server): en stretched and accented, placeholders kept.
  if (drafts) out[PSEUDO] = Object.fromEntries(Object.keys(strings).sort().map((k) => [k, pseudo(strings[k].en)]));
  return out;
}

/** The contract's language checks (languages.json, every translation file, shipped coverage); throws on a problem. */
export function checkContract({ release = false } = {}) {
  const strings = JSON.parse(readFileSync(root + 'ui-contract/i18n/strings.json', 'utf8'));
  const { problems, warnings } = checkLanguages(strings, { release });
  if (warnings.length) console.warn(`gen-strings: ${warnings.length} copy-rule note(s) (length, middle dots): node ui-contract/scripts/strings.mjs --check lists them`);
  if (problems.length) throw new Error(`gen-strings: ${problems.length} language problem(s), see node ui-contract/scripts/strings.mjs --check\n${problems.join('\n')}`);
}

export function writeDictionaries(options = {}) {
  // A release (a deploy build) never carries drafts or en-XA, the pseudo-locale (i18n S2 review).
  if (options.release && options.drafts) throw new Error('gen-strings: --drafts (or LARMU_I18N_DRAFTS) in a release build: drafts and en-XA are for development only');
  checkContract(options);
  rmSync(OUTPUT_DIR, { recursive: true, force: true });
  mkdirSync(OUTPUT_DIR, { recursive: true });
  const all = dictionaries(options);
  for (const [id, dictionary] of Object.entries(all)) writeFileSync(`${OUTPUT_DIR}${id}.json`, `${JSON.stringify(dictionary)}\n`);
  return Object.keys(all);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  const ids = writeDictionaries({
    drafts: process.argv.includes('--drafts') || process.env.LARMU_I18N_DRAFTS === '1',
    release: process.argv.includes('--release') || process.env.LARMU_RELEASE === '1',
  });
  console.log(`gen-strings: ${ids.length ? ids.join(', ') : 'no languages besides ko and en'}`);
}
