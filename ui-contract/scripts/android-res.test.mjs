// node --test ui-contract/scripts/android-res.test.mjs — the Android resource and token generator (android-res.mjs).
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { androidText, collisions, color, generate, placeholderOrder, resourceName, stringResources, stringsXml } from './android-res.mjs';
import { sourceHash } from './strings.mjs';

test('aapt2 escapes: quotes, backslash, newline, tab, XML entities, a leading @ or ?', () => {
  assert.equal(androidText(`Plays Larmu's "default"`), `Plays Larmu\\'s \\"default\\"`);
  assert.equal(androidText('a\\b\nc\td'), 'a\\\\b\\nc\\td');
  assert.equal(androidText('Sound & <vibration>'), 'Sound &amp; &lt;vibration&gt;');
  assert.equal(androidText('@home'), '\\@home');
  assert.equal(androidText('?why'), '\\?why');
  assert.equal(androidText('a@b?'), 'a@b?');
});

test('spaces aapt2 would trim or collapse stay: leading, trailing and runs become \\u0020', () => {
  assert.equal(androidText('[Required] '), '[Required]\\u0020');
  assert.equal(androidText(' x'), '\\u0020x');
  assert.equal(androidText('a  b   c'), 'a \\u0020b \\u0020\\u0020c');
  assert.equal(androidText('a b'), 'a b');
});

test('placeholders become %N$s by first appearance in en, a literal % doubles only in a formatted text', () => {
  const order = placeholderOrder('{zone} is {time} ({zone})');
  assert.deepEqual(order, ['zone', 'time']);
  assert.equal(androidText('{time}, {zone}', order), '%2$s, %1$s');
  assert.equal(androidText('{n}% done', ['n']), '%1$s%% done');
  assert.equal(androidText('100%'), '100%');
  assert.throws(() => androidText('{other}', order), /placeholder \{other\}/);
});

test('resource names: . and - become _', () => {
  assert.equal(resourceName('region.ko-KR'), 'region_ko_KR');
  assert.equal(resourceName('appName'), 'appName');
});

const strings = {
  'a.count': { ko: '{n}개', en: '{n} items' },
  'a.count.one': { ko: '{n}개', en: '{n} item' },
  'b.pct': { ko: '100%', en: '100%' },
  'c.greet': { ko: '{name}님', en: 'Hi {name}' },
};
const lang = (id, status, plural, android) => ({ id, native: id, status, plural, android, compose: [android || ''], site: id === 'ko' ? '' : id, og: 'xx_XX', font: 'system', month: 'long' });
const languages = [lang('ko', 'shipped', ['other'], 'ko'), lang('en', 'shipped', ['one', 'other'], ''), lang('ja', 'shipped', ['other'], 'ja'), lang('fr', 'draft', ['one', 'other'], 'fr')];
for (const l of languages) {
  strings[`lang.${l.id}`] = { ko: l.id, en: l.id };
  strings[`lang.native.${l.id}`] = { ko: l.id, en: l.id };
}
const translated = (keys) => Object.fromEntries(keys.map((k) => [k, { t: `ja:${strings[k].en}`, src: sourceHash(strings[k].en) }]));

test('plurals: en one + other, ko and ja other only; a .one key is never a string of its own', () => {
  const en = stringsXml(strings, Object.fromEntries(Object.entries(strings).map(([k, v]) => [k, v.en])), ['one', 'other'], 'test');
  assert.match(en, /<plurals name="a_count">\n {8}<item quantity="one">%1\$s item<\/item>\n {8}<item quantity="other">%1\$s items<\/item>\n {4}<\/plurals>/);
  assert.doesNotMatch(en, /name="a_count_one"/);
  assert.match(en, /<string name="b_pct" formatted="false">100%<\/string>/);
  const ko = stringsXml(strings, Object.fromEntries(Object.entries(strings).map(([k, v]) => [k, v.ko])), ['other'], 'test');
  assert.match(ko, /<plurals name="a_count">\n {8}<item quantity="other">%1\$s개<\/item>\n {4}<\/plurals>/);
  assert.match(ko, /<string name="c_greet">%1\$s님<\/string>/);
});

test('shipped languages only, each in its languages.json android qualifier; a translation shows only its fresh keys', () => {
  const keys = Object.keys(strings).filter((k) => !k.endsWith('.one'));
  const stale = { ...translated(keys), 'c.greet': { t: 'ja:old {name}', src: sourceHash('Hello {name}') } };
  const ja = { ...languages[2], allowStale: true };
  const { files, warnings } = stringResources(strings, [languages[0], languages[1], ja, languages[3]], { ja: stale, fr: {} });
  assert.deepEqual(Object.keys(files).sort(), ['res/values-ja/strings.xml', 'res/values-ko/strings.xml', 'res/values/strings.xml']);
  assert.match(files['res/values-ja/strings.xml'], /<string name="b_pct" formatted="false">ja:100%<\/string>/);
  assert.doesNotMatch(files['res/values-ja/strings.xml'], /c_greet/, 'a stale key falls back to values/ (en)');
  assert.match(warnings.join(), /ja: 1 key\(s\) in en/);
});

test('a shipped language with keys in en fails without allowStale; a broken contract fails', () => {
  const keys = Object.keys(strings).filter((k) => !k.endsWith('.one') && k !== 'c.greet');
  assert.throws(() => stringResources(strings, languages, { ja: translated(keys) }), /shipped with 1 key\(s\) in en \(c\.greet/);
  assert.throws(() => stringResources({ ...strings, 'd.x': { ko: '{a}', en: '{b}' } }, languages, { ja: translated(Object.keys(strings).filter((k) => !k.endsWith('.one'))) }), /placeholders differ/);
});

test('colors: #RRGGBB opaque, rgba alpha × 255 rounded half up', () => {
  assert.equal(color('#ffd3b0'), 'Color(0xFFFFD3B0)');
  assert.equal(color('rgba(246, 244, 255, .86)'), 'Color(0xDBF6F4FF)');
  assert.equal(color('rgba(0, 0, 0, .5)'), 'Color(0x80000000)');
  assert.equal(color('rgba(0, 0, 0, .3)'), 'Color(0x4D000000)');
  assert.throws(() => color('red'), /unsupported color/);
});

test('the repository generates: en, ko, ja and the tokens; every shipped language complete', () => {
  const { files, warnings } = generate();
  assert.deepEqual(Object.keys(files).filter((p) => p.startsWith('res/')).sort(), ['res/values-ja/strings.xml', 'res/values-ko/strings.xml', 'res/values/strings.xml']);
  assert.deepEqual(warnings, []);
  assert.match(files['kotlin/app/larmu/core/designsystem/token/LarmuTokens.kt'], /^\/\/ Generated from ui-contract\/tokens\.json[^\n]*\npackage app\.larmu\.core\.designsystem\.token\n/);
});

test('a hand-written android/ string with a generated name is reported', () => {
  const base = mkdtempSync(join(tmpdir(), 'android-res-'));
  try {
    const res = join(base, 'android/app/src/main/res/values');
    mkdirSync(res, { recursive: true });
    writeFileSync(join(res, 'strings.xml'), '<resources><string name="Today_Title">x</string><string name="app_label">y</string></resources>');
    mkdirSync(join(base, 'android/core/designsystem/src/generated/res/values'), { recursive: true });
    writeFileSync(join(base, 'android/core/designsystem/src/generated/res/values/strings.xml'), '<string name="today_title">Today</string>');
    const found = collisions({ 'res/values/strings.xml': '<string name="today_title">Today</string>' }, base);
    assert.equal(found.length, 1);
    assert.match(found[0], /^android\/app\/src\/main\/res\/values\/strings\.xml: Today_Title is a generated contract string/);
  } finally {
    rmSync(base, { recursive: true, force: true });
  }
});
