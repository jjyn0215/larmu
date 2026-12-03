// Translation files and the language list (docs/i18n-plan.md 2.1–2.2): ui-contract/scripts/strings.mjs rules, the resolution
// table shared with Kotlin (resolve-cases.json) and the web's generated dictionaries.
import assert from 'node:assert/strict';
import { cpSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import strings from '../../ui-contract/i18n/strings.json' with { type: 'json' };
import languages from '../../ui-contract/i18n/languages.json' with { type: 'json' };
import cases from '../../ui-contract/i18n/resolve-cases.json' with { type: 'json' };
import pseudoCases from '../../ui-contract/i18n/pseudo-cases.json' with { type: 'json' };
import listing from '../../docs/store/listing.json' with { type: 'json' };
import { PSEUDO, pseudo } from '../../ui-contract/scripts/pseudo.mjs';
import { followSystem, pickLanguage, platformTag, resolveLanguage, resourceQualifiers, serializeLanguages, validateLanguages } from '../../ui-contract/scripts/languages.mjs';
import { checkAndroid, checkLanguages, checkTranslation, koOnlyChanges, serializeL10n, sourceHash, validate, withFallback } from '../../ui-contract/scripts/strings.mjs';
import { checkContract, dictionaries } from './gen-strings.mjs';

const fr = languages.find((l) => l.id === 'fr');
const ja = languages.find((l) => l.id === 'ja');
const entry = (key, t) => ({ t, src: sourceHash(strings[key].en) });

test('languages.json: valid, canonical, ko and en shipped first', () => {
  assert.deepEqual(validateLanguages(languages), []);
  assert.equal(readFileSync(new URL('../../ui-contract/i18n/languages.json', import.meta.url), 'utf8'), serializeLanguages(languages));
  assert.deepEqual(languages.slice(0, 2).map((l) => [l.id, l.status]), [['ko', 'shipped'], ['en', 'shipped']]);
  const broken = structuredClone(languages);
  broken[2].compose = ['zh-rTW'];
  broken[3].status = 'released';
  const problems = validateLanguages(broken);
  assert.ok(problems.some((p) => p.includes('values-zh-rTW also used')), problems.join('\n'));
  assert.ok(problems.some((p) => p.includes('status must be')), problems.join('\n'));
});

test('resolve-cases.json: the same answers as shared/ui LanguageTags', () => {
  for (const g of cases.resolve) for (const [tag, id] of g.cases) assert.equal(resolveLanguage(tag, g.available), id, tag);
  for (const g of cases.pick) for (const [preferred, id] of g.cases) assert.equal(pickLanguage(preferred, g.available), id, preferred.join());
  for (const [id, region, tag] of cases.platform) assert.equal(platformTag(id, region), tag, `${id} ${region}`);
  for (const g of cases.qualifiers) for (const [tag, language, region] of g.cases) assert.deepEqual(resourceQualifiers(tag, g.available), { language, region }, tag);
  for (const g of cases.followSystem) for (const [tag, applied] of g.cases) assert.equal(followSystem(tag, g.available), applied, tag);
});

test('Chinese: region directories only, and both scripts ship together', () => {
  const broken = structuredClone(languages);
  broken.find((l) => l.id === 'zh-Hans').status = 'shipped';
  assert.ok(validateLanguages(broken).some((p) => p.includes('zh-Hans and zh-Hant must have the same status')));
  broken.find((l) => l.id === 'zh-Hant').status = 'shipped';
  assert.ok(!validateLanguages(broken).some((p) => p.includes('same status')));
  broken.find((l) => l.id === 'zh-Hans').compose = ['zh'];
  assert.ok(validateLanguages(broken).some((p) => p.includes('carry a region')));
});

/** A copy of the repository's contract (and a res directory) to change in a test. */
function scratch(change) {
  const dir = mkdtempSync(join(tmpdir(), 'larmu-i18n-'));
  cpSync(new URL('../../ui-contract/i18n', import.meta.url), join(dir, 'ui-contract/i18n'), { recursive: true });
  const list = structuredClone(languages);
  change(list, dir);
  writeFileSync(join(dir, 'ui-contract/i18n/languages.json'), serializeLanguages(list));
  return { dir, base: dir + '/', done: () => rmSync(dir, { recursive: true, force: true }) };
}

test('a shipped language with gaps fails; allowStale lets it through as a warning, never in a release', () => {
  const s = scratch((list) => { list.find((l) => l.id === 'fr').status = 'shipped'; });
  try {
    const plain = checkLanguages(strings, { base: s.base });
    assert.ok(plain.problems.some((p) => p.includes('fr.json: shipped with')), plain.problems.join('\n'));
  } finally { s.done(); }
  const allowed = scratch((list) => Object.assign(list.find((l) => l.id === 'fr'), { status: 'shipped', allowStale: true }));
  try {
    const dev = checkLanguages(strings, { base: allowed.base });
    assert.ok(!dev.problems.some((p) => p.includes('fr')), dev.problems.join('\n'));
    assert.ok(dev.warnings.some((w) => w.includes('allowed by languages.json allowStale')));
    const release = checkLanguages(strings, { base: allowed.base, release: true });
    assert.ok(release.problems.some((p) => p.includes('allowStale must be gone before a release')), release.problems.join('\n'));
  } finally { allowed.done(); }
});

test('engine strings and the per-app language list follow the shipped languages', () => {
  const res = mkdtempSync(join(tmpdir(), 'larmu-res-'));
  const xml = (names) => `<resources>${names.map((n) => `<string name="${n}">x</string>`).join('')}<string name="app_name" translatable="false">Larmu</string></resources>`;
  try {
    // ko shipped but incomplete; es a draft that already has engine strings (it would show to every Spanish system).
    for (const [d, body] of [['values', xml(['a', 'b'])], ['values-ko', xml(['a'])], ['values-ja', xml(['a', 'b'])], ['values-es', xml(['a', 'b'])]]) {
      mkdirSync(join(res, d), { recursive: true });
      writeFileSync(join(res, d, 'strings.xml'), body);
    }
    mkdirSync(join(res, 'xml'));
    writeFileSync(join(res, 'xml/locales_config.xml'), '<locale-config><locale android:name="ko" /><locale android:name="en" /><locale android:name="es" /></locale-config>');
    const problems = checkAndroid(languages, res + '/');
    assert.ok(problems.some((p) => p.includes('values-ko/strings.xml: names differ') && p.includes('missing b')), problems.join('\n'));
    assert.ok(problems.some((p) => p.includes('values-es: es is draft')), problems.join('\n'));
    assert.ok(problems.some((p) => p.includes('locales_config.xml: lists en,es,ko')), problems.join('\n'));
    assert.ok(!problems.some((p) => p.includes('values-ja')), problems.join('\n'));
    assert.deepEqual(checkAndroid(languages, new URL('../../androidApp/src/main/res/', import.meta.url).pathname), []);
  } finally { rmSync(res, { recursive: true, force: true }); }
});

test('a ko-only change is reported: translations made from en stay fresh unless en changes too', () => {
  const after = { ...strings, 'set.lang': { ko: '표시 언어', en: strings['set.lang'].en }, 'set.week': { ko: strings['set.week'].ko, en: 'Week' } };
  assert.deepEqual(koOnlyChanges(strings, after), ['set.lang']);
  assert.deepEqual(koOnlyChanges(null, after), []);
});

test('the repository: no problem, drafts only warn (an empty zh-Hans.json is 0 shown), shipped ja is complete', () => {
  const r = checkLanguages(strings);
  assert.deepEqual(r.problems, []);
  assert.ok(r.coverage.some((c) => /^zh-Hans \(draft\): 0\/\d+ shown/.test(c)), r.coverage.join('\n'));
  assert.ok(r.coverage.some((c) => /^ja \(shipped\): (\d+)\/\1 shown, 0 missing, 0 stale/.test(c)), r.coverage.join('\n'));
});

test('a translation: fresh, stale (en changed), missing, malformed', () => {
  const r = checkTranslation(strings, fr, {
    'web.nav.schedules': entry('web.nav.schedules', 'Planning'),
    'web.nav.groups': { t: 'Groupes', src: '00000000' }, // made from another en text
    'role.title': entry('role.title', 'Rôle de {nom}'), // placeholder renamed
    'no.such.key': { t: 'x', src: '00000000' },
  });
  assert.ok(r.fresh.has('web.nav.schedules'));
  assert.deepEqual(r.stale, ['web.nav.groups']);
  assert.ok(r.problems.some((p) => p.includes('role.title: placeholders differ')), r.problems.join('\n'));
  assert.ok(r.problems.some((p) => p.includes('no.such.key: not in')), r.problems.join('\n'));
  assert.equal(r.missing.length, Object.keys(strings).length - 3); // the unknown key is not a contract key
});

test('plurals: ja has no .one; fr shows a plural only with both forms', () => {
  const jaOne = checkTranslation(strings, ja, { 'tg.kicker.one': entry('tg.kicker.one', '{n}グループ') });
  assert.ok(jaOne.problems.some((p) => p.includes('no plural form one')), jaOne.problems.join('\n'));
  assert.ok(!checkTranslation(strings, ja, {}).required.includes('tg.kicker.one'));
  const half = checkTranslation(strings, fr, { 'tg.kicker': entry('tg.kicker', '{n} groupes') });
  assert.ok(!half.fresh.has('tg.kicker'), 'a base without its .one falls back with it');
  const both = checkTranslation(strings, fr, { 'tg.kicker': entry('tg.kicker', '{n} groupes'), 'tg.kicker.one': entry('tg.kicker.one', '{n} groupe') });
  assert.ok(both.fresh.has('tg.kicker') && both.fresh.has('tg.kicker.one'));
  const shown = withFallback(strings, both.fresh, { 'tg.kicker': { t: '{n} groupes' }, 'tg.kicker.one': { t: '{n} groupe' } });
  assert.equal(shown['tg.kicker'], '{n} groupes');
  assert.equal(shown['web.nav.groups'], strings['web.nav.groups'].en);
});

test('copy rules: a middle dot is an error in any language (sources too); a much longer text is a warning', () => {
  const key = 'web.nav.schedules';
  const r = checkTranslation(strings, fr, { [key]: entry(key, 'Planning · tout') });
  assert.ok(r.problems.some((p) => p.includes('middle dot')), r.problems.join('\n'));
  assert.ok(validate({ ...strings, [key]: { ko: '일정 · 목록', en: 'Schedules' } }).some((p) => p.includes(`${key} ko: a middle dot`)));
  assert.deepEqual(Object.entries(strings).filter(([, v]) => /[·・･]/.test(v.ko + v.en)).map(([k]) => k), []);
  const long = Object.keys(strings).find((k) => strings[k].en.length >= 20 && !/[{}·]/.test(strings[k].en));
  const w = checkTranslation(strings, fr, { [long]: entry(long, 'x'.repeat(strings[long].en.length * 2)) }).warnings;
  assert.ok(w.some((x) => x.includes('over 1.4×')), w.join('\n'));
  assert.equal(serializeL10n({ b: { t: 'B', src: 'abcdef01' }, a: { t: 'A', src: '01234567' } }), '{\n  "a": { "t": "A", "src": "01234567" },\n  "b": { "t": "B", "src": "abcdef01" }\n}\n');
});

test('the web build runs the language checks: it passes here, and a release refuses allowStale', () => {
  checkContract();
  checkContract({ release: true });
});

test('the web dictionaries: shipped languages only, drafts on request, en everywhere a draft has nothing', () => {
  const shipped = languages.filter((l) => l.status === 'shipped' && l.id !== 'ko' && l.id !== 'en').map((l) => l.id);
  assert.deepEqual(Object.keys(dictionaries()), shipped);
  const drafts = dictionaries({ drafts: true });
  assert.deepEqual(Object.keys(drafts), [...languages.filter((l) => l.id !== 'ko' && l.id !== 'en').map((l) => l.id), PSEUDO]);
  assert.equal(drafts[PSEUDO]['web.nav.schedules'], pseudo(strings['web.nav.schedules'].en));
  assert.equal(Object.keys(drafts.ja).length, Object.keys(strings).length);
});

test('en-XA: accented, 40 % longer, bracketed, placeholders kept — the same cases as the app generator', () => {
  for (const [en, expected] of pseudoCases.cases) assert.equal(pseudo(en), expected, en);
  for (const [key, entry] of Object.entries(strings)) {
    const p = pseudo(entry.en);
    assert.ok(p.startsWith('[') && p.endsWith(']'), key);
    assert.deepEqual([...p.matchAll(/\{\w+\}/g)].map((m) => m[0]), [...entry.en.matchAll(/\{\w+\}/g)].map((m) => m[0]), key);
    assert.ok(p.length - 2 >= entry.en.length + Math.ceil(entry.en.replace(/\{\w+\}/g, '').length * 0.4), `${key}: ${p}`);
  }
});

test('docs/store/listing.json: every Play locale names a language, fits Play limits, follows the copy rules; shipped languages are filled', () => {
  const ids = languages.map((l) => l.id);
  const shipped = languages.filter((l) => l.status === 'shipped').map((l) => l.id);
  const filled = (entry) => ['title', 'short', 'full'].every((f) => typeof entry?.[f] === 'string' && entry[f].trim() !== '');
  for (const [locale, entry] of Object.entries(listing.locales)) {
    assert.ok(ids.includes(entry.lang), `${locale}: ${entry.lang}`);
    if (entry.copyOf) {
      // A copy points at a written locale of the same language, never at another copy.
      const target = listing.locales[entry.copyOf];
      assert.ok(target, `${locale} copies ${entry.copyOf}, which is not listed`);
      assert.equal(target.lang, entry.lang, `${locale} copies ${entry.copyOf}`);
      assert.ok(!target.copyOf, `${locale} copies ${entry.copyOf}, itself a copy`);
      if (shipped.includes(entry.lang)) assert.ok(filled(target), `${locale} copies ${entry.copyOf}, which is not written`);
      continue;
    }
    for (const f of ['title', 'short', 'full']) {
      const text = entry[f];
      assert.ok(text === null || (typeof text === 'string' && text.trim() !== ''), `${locale} ${f}: empty (null for not written yet)`);
      if (typeof text !== 'string') continue;
      assert.ok([...text].length <= listing.limits[f], `${locale} ${f}: ${[...text].length} > ${listing.limits[f]}`);
      assert.ok(!/[·・･]/.test(text), `${locale} ${f}: middle dot`);
    }
    if (shipped.includes(entry.lang)) assert.ok(filled(entry), `${locale}: ${entry.lang} is shipped, its listing must be written`);
    if (entry.title) assert.ok(entry.title.startsWith('Larmu'), `${locale}: the title starts with the app's name`);
  }
  // Every shipped language has a written Play locale.
  for (const id of shipped) assert.ok(Object.values(listing.locales).some((e) => e.lang === id && !e.copyOf && filled(e)), `${id}: no written Play locale`);
});
