#!/usr/bin/env node
// ui-contract/i18n/strings.json is the source of every UI string: key → { "ko": …, "en": … }, one entry per line, keys
// sorted. design/final/js/i18n.js is a frozen snapshot of the design (2026-10-23): each of its keys must stay in the
// contract with the same text ({app} → Larmu); keys that only the contract has are allowed.
//   node ui-contract/scripts/strings.mjs --check    canonical layout + string rules + engine name collisions + design snapshot
//   node ui-contract/scripts/strings.mjs --format   rewrite in the canonical layout (sorted, one line per key), then check
import { existsSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';

const root = fileURLToPath(new URL('../../', import.meta.url));
export const STRINGS = 'ui-contract/i18n/strings.json';
export const DESIGN = 'design/final/js/i18n.js';
export const LANGS = ['ko', 'en'];
export const APP_NAME = 'Larmu';

/** Canonical text: sorted keys, `"key": { "ko": …, "en": … }` per line, so a missing language and a merge are both one line. */
export function serialize(strings) {
  const keys = Object.keys(strings).sort();
  const lines = keys.map((k) => `  ${JSON.stringify(k)}: { ${LANGS.map((l) => `${JSON.stringify(l)}: ${JSON.stringify(strings[k][l])}`).join(', ')} }`);
  return `{\n${lines.join(',\n')}\n}\n`;
}

const KEY = /^[A-Za-z][A-Za-z0-9]*(?:[.-][A-Za-z0-9]+)*$/;
const PLACEHOLDER = /\{(\w+)\}/g;

/** The rules the Gradle generator also enforces, so web-only edits fail before an Android build. */
export function validate(strings) {
  const problems = [];
  const names = new Map();
  for (const [key, entry] of Object.entries(strings)) {
    if (!KEY.test(key)) problems.push(`${key}: key must be letters/digits separated by . or -`);
    const name = key.replace(/[.-]/g, '_').toLowerCase();
    if (names.has(name)) problems.push(`${key}: same resource name as ${names.get(name)}`);
    names.set(name, key);
    if (!entry || typeof entry !== 'object' || Array.isArray(entry)) { problems.push(`${key}: not a { ko, en } object`); continue; }
    const extra = Object.keys(entry).filter((l) => !LANGS.includes(l));
    if (extra.length) problems.push(`${key}: unknown languages ${extra}`);
    const sets = {};
    for (const lang of LANGS) {
      const v = entry[lang];
      if (typeof v !== 'string') { problems.push(`${key}: missing ${lang}`); continue; }
      if (v.includes('{app}')) problems.push(`${key} ${lang}: write ${APP_NAME} instead of {app}`);
      if (/%\d+\$[ds]/.test(v)) problems.push(`${key} ${lang}: literal %N$s/%N$d would be read as a format argument`);
      if (/[{}]/.test(v.replace(PLACEHOLDER, ''))) problems.push(`${key} ${lang}: stray brace`);
      sets[lang] = [...new Set([...v.matchAll(PLACEHOLDER)].map((m) => m[1]))].sort().join(',');
    }
    if (sets.ko !== undefined && sets.en !== undefined && sets.ko !== sets.en) problems.push(`${key}: placeholders differ (ko {${sets.ko}}, en {${sets.en}})`);
  }
  problems.push(...validatePlurals(strings));
  return problems;
}

/** CLDR plural categories a contract key may add besides `other` (the base key). en needs `one`; ko has only `other`. */
export const PLURAL_FORMS = ['one'];
const PLURAL_SUFFIX = /^(.+)\.(zero|one|two|few|many|other)$/;
const placeholderSet = (v) => [...new Set([...String(v).matchAll(PLACEHOLDER)].map((m) => m[1]))].sort().join(',');

/**
 * Plurals: `<key>.one` is the en singular of `<key>`, whose text is the `other` form and whose {n} is the quantity.
 * ko has no `one` form, so its ko text repeats the base. Android makes `<plurals>`; web picks `.one` when
 * Intl.PluralRules(lang).select(n) is 'one'.
 */
export function validatePlurals(strings) {
  const problems = [];
  for (const [key, entry] of Object.entries(strings)) {
    const m = PLURAL_SUFFIX.exec(key);
    if (!m) continue;
    const [, base, form] = m;
    if (!PLURAL_FORMS.includes(form)) { problems.push(`${key}: plural form ${form} not supported (only ${PLURAL_FORMS.join(', ')})`); continue; }
    const other = strings[base];
    if (!other || typeof other !== 'object') { problems.push(`${key}: plural form without its base key ${base}`); continue; }
    if (!/\{n\}/.test(other.en ?? '')) problems.push(`${key}: base ${base} has no {n} quantity`);
    if (entry?.ko !== other.ko) problems.push(`${key}: ko has no ${form} form, repeat the text of ${base}`);
    if (placeholderSet(entry?.en) !== placeholderSet(other.en)) problems.push(`${key}: placeholders differ from ${base}`);
  }
  return problems;
}

/** The design dictionary as { key: { ko, en } } with {app} replaced, read by running i18n.js (it only builds LA.STR). */
export function readDesign(sourceText) {
  const context = { window: { LA: {} } };
  vm.createContext(context);
  vm.runInContext(sourceText, context, { filename: DESIGN });
  const str = context.window.LA.STR;
  if (!str || typeof str !== 'object') throw new Error(`${DESIGN}: LA.STR not defined`);
  // Independent count from the source text: a duplicated key in the object literal would silently overwrite.
  const start = sourceText.indexOf('const STR = {');
  const body = sourceText.slice(start, sourceText.indexOf('\n  };', start));
  const literalKeys = [...body.matchAll(/(?:^|[{,\s])(?:'([^']+)'|([A-Za-z_$][\w$]*))\s*:\s*\[/g)].map((m) => m[1] ?? m[2]);
  const duplicates = literalKeys.filter((k, i) => literalKeys.indexOf(k) !== i);
  if (duplicates.length) throw new Error(`${DESIGN}: duplicate keys ${duplicates.join(', ')}`);
  if (literalKeys.length !== Object.keys(str).length) throw new Error(`${DESIGN}: literal scan found ${literalKeys.length} keys, LA.STR has ${Object.keys(str).length}`);
  const out = {};
  for (const [key, pair] of Object.entries(str)) {
    if (!Array.isArray(pair) || pair.length !== 2 || pair.some((v) => typeof v !== 'string')) throw new Error(`${DESIGN} ${key}: not a [ko, en] pair`);
    out[key] = Object.fromEntries(LANGS.map((l, i) => [l, pair[i].split('{app}').join(str.appName[i])]));
  }
  return out;
}

/** Engine notification/ringing strings stay in androidApp res/values*; a contract resource name must not reuse theirs. */
export function engineCollisions(strings, engineXml) {
  const engine = new Set(engineXml.flatMap((xml) => [...xml.matchAll(/<(?:string|plurals|string-array)\s+name="([^"]+)"/g)].map((m) => m[1].toLowerCase())));
  return Object.keys(strings).filter((k) => engine.has(k.replace(/[.-]/g, '_').toLowerCase()))
    .map((k) => `${k}: resource name ${k.replace(/[.-]/g, '_')} collides with an androidApp res/values* string`);
}

/** Every design key is in the contract with the same ko/en text. */
export function checkDesign(strings, design) {
  const problems = [];
  for (const [key, entry] of Object.entries(design)) {
    if (!(key in strings)) { problems.push(`${key}: in ${DESIGN}, missing from the contract`); continue; }
    for (const lang of LANGS) {
      if (strings[key]?.[lang] !== entry[lang]) problems.push(`${key} ${lang}: contract ${JSON.stringify(strings[key]?.[lang])} ≠ design ${JSON.stringify(entry[lang])}`);
    }
  }
  return problems;
}

function main() {
  const mode = process.argv[2];
  if (mode !== '--check' && mode !== '--format') {
    console.error('usage: node ui-contract/scripts/strings.mjs --check | --format');
    process.exit(2);
  }
  let text = readFileSync(root + STRINGS, 'utf8');
  const strings = JSON.parse(text);
  if (mode === '--format') writeFileSync(root + STRINGS, (text = serialize(strings)));
  const problems = [];
  if (text !== serialize(strings)) problems.push(`${STRINGS}: not in canonical layout (run node ui-contract/scripts/strings.mjs --format)`);
  problems.push(...validate(strings));
  const res = root + 'androidApp/src/main/res/';
  const engineXml = (existsSync(res) ? readdirSync(res) : []).filter((d) => d.startsWith('values') && existsSync(`${res}${d}/strings.xml`))
    .map((d) => readFileSync(`${res}${d}/strings.xml`, 'utf8'));
  problems.push(...engineCollisions(strings, engineXml));
  const design = readDesign(readFileSync(root + DESIGN, 'utf8'));
  problems.push(...checkDesign(strings, design));
  if (problems.length) {
    problems.forEach((p) => console.error(p));
    console.error(`${problems.length} problem(s) in ${STRINGS}`);
    process.exit(1);
  }
  const total = Object.keys(strings).length, fromDesign = Object.keys(design).length;
  console.log(`${STRINGS}: ${total} keys ok (ko/en, placeholders, layout); design snapshot ${fromDesign} keys included, ${total - fromDesign} contract-only`);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) main();
