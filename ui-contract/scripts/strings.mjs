// ui-contract/i18n/strings.json is the source of every UI string: key → { "ko": …, "en": … }, one entry per line, keys
// sorted. design/final/js/i18n.js is a frozen snapshot of the design (2026-10-23): each of its keys must stay in the
// contract with the same text ({app} → Larmu); keys that only the contract has are allowed.
// Other languages (docs/i18n-plan.md 2.2): ui-contract/i18n/languages.json lists them, ui-contract/i18n/l10n/<id>.json holds
// each one's translations as `"key": { "t": …, "src": <sourceHash(en)> }`. A missing or stale key (en changed since) shows
// in en; a draft language only warns about them, a shipped one fails (unless languages.json sets allowStale on it).
//   node ui-contract/scripts/strings.mjs --check    canonical layout + string rules + engine name collisions + design snapshot
//                                                   + languages.json + translation files (coverage per language)
//   node ui-contract/scripts/strings.mjs --check --release   also fails when a shipped language allows stale keys
//   node ui-contract/scripts/strings.mjs --format   rewrite in the canonical layout (sorted, one line per key), then check
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';
import { LANGUAGES, platformTag, serializeLanguages, validateLanguages } from './languages.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
export const STRINGS = 'ui-contract/i18n/strings.json';
export const DESIGN = 'design/final/js/i18n.js';
export const L10N = 'ui-contract/i18n/l10n';
/** The languages of strings.json itself; every other language is a translation file (languages.json). */
export const LANGS = ['ko', 'en'];
export const APP_NAME = 'Larmu';
/** Middle dots the copy rules keep out of every text, sources and translations (ui-contract/README 언어별 문구 규칙, review 2026-12-02). */
const DOTS = /[·・･]/g;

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
      if (DOTS.test(v)) problems.push(`${key} ${lang}: a middle dot between texts (copy rules: use a comma, a full stop or a colon)`);
      DOTS.lastIndex = 0;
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

/** First 8 hex digits of the SHA-256 of the en text a translation was made from: when en changes, the translation is stale. */
export const sourceHash = (en) => createHash('sha256').update(String(en), 'utf8').digest('hex').slice(0, 8);

/** Canonical translation file: sorted keys, `"key": { "t": …, "src": … }` per line (a language per file, docs/i18n-plan.md 2.2). */
export function serializeL10n(entries) {
  const keys = Object.keys(entries).sort();
  if (!keys.length) return '{}\n';
  return `{\n${keys.map((k) => `  ${JSON.stringify(k)}: { "t": ${JSON.stringify(entries[k]?.t)}, "src": ${JSON.stringify(entries[k]?.src)} }`).join(',\n')}\n}\n`;
}

const countOf = (s, re) => (String(s).match(re) ?? []).length;
const cjk = (id) => id === 'ja' || id.startsWith('zh');

/**
 * One language's translations against the contract. `fresh` is what may be shown (well-formed, made from the current en,
 * and for a plural every form the language needs); every other contract key shows in en. `required` counts the keys the
 * language translates (`.one` forms only where it has CLDR `one`). Problems are wrong whatever the status; missing and
 * stale keys are the caller's to judge (draft: warning, shipped: error).
 */
export function checkTranslation(strings, language, entries) {
  const problems = [], warnings = [];
  const id = language.id;
  const hasOne = language.plural.includes('one');
  const where = `${L10N}/${id}.json`;
  const required = Object.keys(strings).filter((k) => hasOne || !k.endsWith('.one'));
  const ok = new Set(), stale = [];
  if (!entries || typeof entries !== 'object' || Array.isArray(entries)) return { problems: [`${where}: not an object`], warnings, fresh: new Set(), stale, missing: required, required };
  for (const [key, entry] of Object.entries(entries)) {
    const base = strings[key];
    if (!base) { problems.push(`${where} ${key}: not in ${STRINGS}`); continue; }
    if (!entry || typeof entry !== 'object' || typeof entry.t !== 'string' || typeof entry.src !== 'string' || Object.keys(entry).some((f) => f !== 't' && f !== 'src')) {
      problems.push(`${where} ${key}: must be { "t": text, "src": hash }`); continue;
    }
    const t = entry.t;
    if (!/^[0-9a-f]{8}$/.test(entry.src)) problems.push(`${where} ${key}: src must be 8 hex digits (sourceHash of the en text)`);
    if (key.endsWith('.one') && !hasOne) { problems.push(`${where} ${key}: ${id} has no plural form one (languages.json plural)`); continue; }
    if (!t.trim()) problems.push(`${where} ${key}: empty translation`);
    if (t.includes('{app}')) problems.push(`${where} ${key}: write ${APP_NAME} instead of {app}`);
    if (/%\d+\$[ds]/.test(t)) problems.push(`${where} ${key}: literal %N$s/%N$d would be read as a format argument`);
    if (/[{}]/.test(t.replace(PLACEHOLDER, ''))) problems.push(`${where} ${key}: stray brace`);
    if (placeholderSet(t) !== placeholderSet(base.en)) problems.push(`${where} ${key}: placeholders differ (en {${placeholderSet(base.en)}}, ${id} {${placeholderSet(t)}})`);
    if (countOf(t, DOTS)) problems.push(`${where} ${key}: a middle dot between texts (copy rules: no · or ・, in any language)`);
    const [mine, theirs, limit] = cjk(id) ? [[...t].length, [...base.ko].length, 1.3] : [t.length, base.en.length, 1.4];
    // A text kept in English on purpose (the terms and privacy policy, user decision 2026-12-02) is not a long translation.
    if (t !== base.en && theirs >= 10 && mine > theirs * limit) warnings.push(`${where} ${key}: ${mine} characters, over ${limit}× the ${cjk(id) ? 'ko' : 'en'} text (${theirs})`);
    if (entry.src !== sourceHash(base.en)) { stale.push(key); continue; }
    ok.add(key);
  }
  // A plural shows only with all its forms: a base without its `.one` (or the other way) would mix languages in one string.
  const fresh = new Set(ok);
  for (const key of Object.keys(strings)) {
    if (!key.endsWith('.one') || !hasOne) continue;
    const base = key.slice(0, -'.one'.length);
    if (!(fresh.has(key) && fresh.has(base))) { fresh.delete(key); fresh.delete(base); }
  }
  const missing = required.filter((k) => !(k in entries));
  return { problems, warnings, fresh, stale, missing, required };
}

/** The dictionary a language shows: its fresh translations, en for everything else (key-level fallback, docs/i18n-plan.md 2.2). */
export function withFallback(strings, fresh, entries) {
  return Object.fromEntries(Object.keys(strings).sort().map((k) => [k, fresh.has(k) ? entries[k].t : strings[k].en]));
}

/**
 * Keys whose ko text changed while en did not, [before] → [after]. Translations are made from en (`src` is its hash), so such
 * a change leaves every translation “fresh”: when the meaning changed, en must change too (ui-contract/README 번역 2).
 */
export function koOnlyChanges(before, after) {
  return Object.keys(after).filter((k) => before?.[k] && before[k].ko !== after[k].ko && before[k].en === after[k].en);
}

/** strings.json as last committed (git HEAD), or null outside a repository. */
function committedStrings() {
  try {
    return JSON.parse(execFileSync('git', ['show', `HEAD:${STRINGS}`], { cwd: root, encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'], maxBuffer: 16 << 20 }));
  } catch {
    return null;
  }
}

/** Each language's `lang.<id>` (its name in the UI language) and `lang.native.<id>` (native name, then that name) exist. */
export function checkLanguageNames(strings, languages) {
  const problems = [];
  for (const l of languages) {
    if (!strings[`lang.${l.id}`]) problems.push(`lang.${l.id}: every language in ${LANGUAGES} needs its name in ${STRINGS}`);
    const native = strings[`lang.native.${l.id}`];
    if (!native) problems.push(`lang.native.${l.id}: every language in ${LANGUAGES} needs its language-list label in ${STRINGS}`);
    else for (const lang of LANGS) if (!native[lang]?.startsWith(l.native)) problems.push(`lang.native.${l.id} ${lang}: starts with the native name ${l.native}`);
  }
  return problems;
}

const res = root + 'androidApp/src/main/res/';
/** Translatable engine string names (`translatable="false"`, like app_name, stay in values/ only). */
const engineNames = (xml) => [...xml.matchAll(/<(?:string|plurals|string-array)\s+name="([^"]+)"([^>]*)>/g)].filter((m) => !/translatable="false"/.test(m[2])).map((m) => m[1]).sort();

/**
 * Engine strings (androidApp res/values-<android>) and the system's per-app language list (res/xml/locales_config.xml):
 * every shipped language has the engine strings and is listed; a draft has neither — a values directory would already show
 * to everyone whose system language it is.
 */
export function checkAndroid(languages, resDir = res) {
  const res = resDir;
  if (!existsSync(res)) return [];
  const problems = [];
  const base = existsSync(`${res}values/strings.xml`) ? engineNames(readFileSync(`${res}values/strings.xml`, 'utf8')) : [];
  for (const l of languages) {
    if (l.android === '') continue;
    const file = `${res}values-${l.android}/strings.xml`;
    if (l.status !== 'shipped') {
      if (existsSync(file)) problems.push(`androidApp res/values-${l.android}: ${l.id} is draft, its engine strings would show to every ${l.id} system (add them when it ships)`);
      continue;
    }
    if (!existsSync(file)) { problems.push(`androidApp res/values-${l.android}/strings.xml: missing for shipped ${l.id}`); continue; }
    const names = engineNames(readFileSync(file, 'utf8'));
    const lacking = base.filter((n) => !names.includes(n)), extra = names.filter((n) => !base.includes(n));
    if (lacking.length || extra.length) problems.push(`androidApp res/values-${l.android}/strings.xml: names differ from values/ (missing ${lacking}, extra ${extra})`);
  }
  const config = `${res}xml/locales_config.xml`;
  if (existsSync(config)) {
    const listed = [...readFileSync(config, 'utf8').matchAll(/<locale\s+android:name="([^"]+)"/g)].map((m) => m[1]).sort();
    const expected = languages.filter((l) => l.status === 'shipped').map((l) => platformTag(l.id, '')).sort();
    if (listed.join() !== expected.join()) problems.push(`androidApp res/xml/locales_config.xml: lists ${listed}, shipped languages are ${expected}`);
  }
  return problems;
}

/** Reads languages.json and every translation file; returns problems, warnings and one coverage line per translated language. */
export function checkLanguages(strings, { release = false, format = false, base = root } = {}) {
  const root = base; // tests point it at a copy of the repository's ui-contract and androidApp res
  const problems = [], warnings = [], coverage = [];
  const text = readFileSync(root + LANGUAGES, 'utf8');
  const languages = JSON.parse(text);
  if (format && text !== serializeLanguages(languages)) writeFileSync(root + LANGUAGES, serializeLanguages(languages));
  else if (text !== serializeLanguages(languages)) problems.push(`${LANGUAGES}: not in canonical layout (run node ui-contract/scripts/strings.mjs --format)`);
  problems.push(...validateLanguages(languages));
  problems.push(...checkLanguageNames(strings, languages));
  const files = existsSync(root + L10N) ? readdirSync(root + L10N).filter((f) => f.endsWith('.json')) : [];
  for (const f of files) if (!languages.some((l) => `${l.id}.json` === f && !LANGS.includes(l.id))) problems.push(`${L10N}/${f}: not a translated language in ${LANGUAGES}`);
  for (const l of languages) {
    if (LANGS.includes(l.id)) continue;
    const path = `${root}${L10N}/${l.id}.json`;
    if (!existsSync(path)) {
      (l.status === 'shipped' ? problems : warnings).push(`${L10N}/${l.id}.json: missing (${l.status})`);
      continue;
    }
    let raw = readFileSync(path, 'utf8');
    const entries = JSON.parse(raw);
    if (format) writeFileSync(path, (raw = serializeL10n(entries)));
    if (raw !== serializeL10n(entries)) problems.push(`${L10N}/${l.id}.json: not in canonical layout (run node ui-contract/scripts/strings.mjs --format)`);
    const r = checkTranslation(strings, l, entries);
    problems.push(...r.problems);
    warnings.push(...r.warnings);
    const fresh = r.required.filter((k) => r.fresh.has(k)).length;
    coverage.push(`${l.id} (${l.status}): ${fresh}/${r.required.length} shown, ${r.missing.length} missing, ${r.stale.length} stale`);
    const gaps = r.required.length - fresh;
    if (l.status === 'shipped' && gaps) {
      const line = `${L10N}/${l.id}.json: shipped with ${gaps} key(s) in en (${r.missing.length} missing, ${r.stale.length} stale: ${[...r.stale, ...r.missing].slice(0, 5).join(', ')}…)`;
      if (l.allowStale && !release) warnings.push(`${line} — allowed by languages.json allowStale`);
      else problems.push(line);
    }
    if (l.allowStale && release) problems.push(`${LANGUAGES} ${l.id}: allowStale must be gone before a release`);
  }
  problems.push(...checkAndroid(languages, `${root}androidApp/src/main/res/`));
  return { problems, warnings, coverage, languages };
}

function main() {
  const args = process.argv.slice(2);
  const mode = args[0];
  if ((mode !== '--check' && mode !== '--format') || args.slice(1).some((a) => a !== '--release')) {
    console.error('usage: node ui-contract/scripts/strings.mjs --check [--release] | --format');
    process.exit(2);
  }
  let text = readFileSync(root + STRINGS, 'utf8');
  const strings = JSON.parse(text);
  if (mode === '--format') writeFileSync(root + STRINGS, (text = serialize(strings)));
  const problems = [];
  if (text !== serialize(strings)) problems.push(`${STRINGS}: not in canonical layout (run node ui-contract/scripts/strings.mjs --format)`);
  problems.push(...validate(strings));
  const engineXml = (existsSync(res) ? readdirSync(res) : []).filter((d) => d.startsWith('values') && existsSync(`${res}${d}/strings.xml`))
    .map((d) => readFileSync(`${res}${d}/strings.xml`, 'utf8'));
  problems.push(...engineCollisions(strings, engineXml));
  const design = readDesign(readFileSync(root + DESIGN, 'utf8'));
  problems.push(...checkDesign(strings, design));
  const languages = checkLanguages(strings, { release: args.includes('--release'), format: mode === '--format' });
  problems.push(...languages.problems);
  languages.warnings.forEach((w) => console.warn(`warning: ${w}`));
  // Against the last commit: a ko-only change keeps every translation fresh (made from en), so ask whether en changes too.
  const translated = languages.languages.some((l) => !LANGS.includes(l.id));
  if (translated) for (const k of koOnlyChanges(committedStrings(), strings)) {
    console.warn(`warning: ${k}: ko changed, en did not — translations stay as they were; if the meaning changed, change en too so they go stale`);
  }
  if (problems.length) {
    problems.forEach((p) => console.error(p));
    console.error(`${problems.length} problem(s) in ${STRINGS}, ${LANGUAGES} or ${L10N}/`);
    process.exit(1);
  }
  const total = Object.keys(strings).length, fromDesign = Object.keys(design).length;
  console.log(`${STRINGS}: ${total} keys ok (ko/en, placeholders, layout); design snapshot ${fromDesign} keys included, ${total - fromDesign} contract-only`);
  const shipped = languages.languages.filter((l) => l.status === 'shipped').map((l) => l.id);
  console.log(`${LANGUAGES}: shipped ${shipped.join(', ')}; ${languages.coverage.length ? languages.coverage.join('; ') : 'no translation files'}`);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) main();
