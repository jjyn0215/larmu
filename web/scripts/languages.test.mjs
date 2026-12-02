// Translation files and the language list (docs/i18n-plan.md 2.1–2.2): ui-contract/scripts/strings.mjs rules, the resolution
// table shared with Kotlin (resolve-cases.json) and the web's generated dictionaries.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import strings from '../../ui-contract/i18n/strings.json' with { type: 'json' };
import languages from '../../ui-contract/i18n/languages.json' with { type: 'json' };
import cases from '../../ui-contract/i18n/resolve-cases.json' with { type: 'json' };
import { pickLanguage, platformTag, resolveLanguage, resourceQualifiers, serializeLanguages, validateLanguages } from '../../ui-contract/scripts/languages.mjs';
import { checkLanguages, checkTranslation, serializeL10n, sourceHash, withFallback } from '../../ui-contract/scripts/strings.mjs';
import { dictionaries } from './gen-strings.mjs';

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
});

test('the repository: no problem, drafts only warn (an empty ja.json is 0 shown)', () => {
  const r = checkLanguages(strings);
  assert.deepEqual(r.problems, []);
  assert.ok(r.coverage.some((c) => /^ja \(draft\): 0\/\d+ shown/.test(c)), r.coverage.join('\n'));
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

test('copy rules warn: a middle dot the en text does not have, a much longer text', () => {
  const key = 'web.nav.schedules';
  const r = checkTranslation(strings, fr, { [key]: entry(key, 'Planning · tout') });
  assert.ok(r.warnings.some((w) => w.includes('middle dot')), r.warnings.join('\n'));
  const long = Object.keys(strings).find((k) => strings[k].en.length >= 20 && !/[{}·]/.test(strings[k].en));
  const w = checkTranslation(strings, fr, { [long]: entry(long, 'x'.repeat(strings[long].en.length * 2)) }).warnings;
  assert.ok(w.some((x) => x.includes('over 1.4×')), w.join('\n'));
  assert.equal(serializeL10n({ b: { t: 'B', src: 'abcdef01' }, a: { t: 'A', src: '01234567' } }), '{\n  "a": { "t": "A", "src": "01234567" },\n  "b": { "t": "B", "src": "abcdef01" }\n}\n');
});

test('the web dictionaries: shipped languages only, drafts on request, en everywhere a draft has nothing', () => {
  const shipped = languages.filter((l) => l.status === 'shipped' && l.id !== 'ko' && l.id !== 'en').map((l) => l.id);
  assert.deepEqual(Object.keys(dictionaries()), shipped);
  const drafts = dictionaries({ drafts: true });
  assert.deepEqual(Object.keys(drafts), languages.filter((l) => l.id !== 'ko' && l.id !== 'en').map((l) => l.id));
  assert.equal(Object.keys(drafts.ja).length, Object.keys(strings).length);
});
