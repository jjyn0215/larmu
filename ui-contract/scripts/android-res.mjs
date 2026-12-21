// The UI contract for the new Android app (android/, docs/native-migration-plan.md 2.3, ADR 0033): the same sources as every
// other platform, written as standard Android resources and Kotlin, committed so the android/ build needs no Node.
//   strings.json + l10n/<id>.json → android/core/designsystem/src/generated/res/values<-qualifier>/strings.xml
//     en is values/ (the default), every other shipped language its languages.json `android` qualifier (values-ko, values-ja,
//     values-b+zh+Hans …) with only the keys translated from the current en text; Android falls back to values/ per key.
//     `{name}` becomes `%N$s`, N by first appearance in the en text (the same order in every language). A key with a `.one`
//     form becomes <plurals> (the base text is `other`, {n} the quantity), with the forms the language has (languages.json
//     `plural`). Drafts are never written: a values directory shows to everyone whose system language it is.
//   tokens.json → android/core/designsystem/src/generated/kotlin/app/larmu/core/designsystem/token/LarmuTokens.kt
//     Compose values: Color, Dp, sp, springs (the same shape as :shared:ui's LarmuTokens, ui-contract/README 규칙).
// The generator owns src/generated/: a file there it does not make is an error (a removed language must not linger).
//   node ui-contract/scripts/android-res.mjs --write   regenerate
//   node ui-contract/scripts/android-res.mjs --check   fail when the committed files differ from what the sources make (CI)
// Run strings.mjs --check first: this script applies the same rules (validate, checkTranslation) but reports only what stops it.
import { existsSync, mkdirSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';
import { L10N, LANGS, STRINGS, checkTranslation, validate } from './strings.mjs';
import { LANGUAGES, validateLanguages } from './languages.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
export const GENERATED = 'android/core/designsystem/src/generated';
export const TOKENS_PACKAGE = 'app.larmu.core.designsystem.token';
const TOKENS = 'ui-contract/tokens.json';
const SCRIPT = 'ui-contract/scripts/android-res.mjs';
const PLACEHOLDER = /\{(\w+)\}/g;

/** Resource name of a contract key: `.` and `-` become `_` (ui-contract/README 규칙). */
export const resourceName = (key) => key.replace(/[.-]/g, '_');

/** `{name}` order of a text: first appearance, each name once. */
export const placeholderOrder = (text) => [...new Set([...String(text).matchAll(PLACEHOLDER)].map((m) => m[1]))];

/**
 * A text as the body of an Android <string> or <item>: `{name}` → `%N$s` by [order] (a literal % doubled when there are any),
 * then aapt2's escapes (\\ \' \" \n \t, a leading @ or ?), XML entities, and the spaces aapt2 would drop or collapse (leading,
 * trailing, a run) as \u0020.
 */
export function androidText(text, order = []) {
  let t = String(text);
  if (order.length) t = t.replace(/%/g, '%%');
  t = t.replace(PLACEHOLDER, (whole, name) => {
    const i = order.indexOf(name);
    if (i < 0) throw new Error(`placeholder {${name}} not in the en text's ${JSON.stringify(order)}`);
    return `%${i + 1}$s`;
  });
  t = t.replace(/\\/g, '\\\\').replace(/'/g, "\\'").replace(/"/g, '\\"').replace(/\n/g, '\\n').replace(/\t/g, '\\t');
  t = t.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  if (/^[@?]/.test(t)) t = '\\' + t;
  return t.replace(/ /g, (space, at, all) => (at === 0 || at === all.length - 1 || all[at - 1] === ' ' ? '\\u0020' : space));
}

/**
 * One language's strings.xml. [texts]: key → text it shows (a translation: only its fresh keys); [forms]: its CLDR plural
 * categories. Keys in strings.json order (sorted); a `.one` key is an item of its base's <plurals>, never a string.
 */
export function stringsXml(strings, texts, forms, from) {
  const plurals = new Set(Object.keys(strings).filter((k) => k.endsWith('.one') && strings[k.slice(0, -4)]).map((k) => k.slice(0, -4)));
  const lines = ['<?xml version="1.0" encoding="utf-8"?>', `<!-- Generated from ${from} by ${SCRIPT}. Do not edit. -->`, '<resources>'];
  for (const key of Object.keys(strings).sort()) {
    if (key.endsWith('.one') && plurals.has(key.slice(0, -4))) continue;
    const text = texts[key];
    if (text === undefined) continue;
    const name = resourceName(key);
    const order = placeholderOrder(strings[key].en);
    if (!plurals.has(key)) {
      const attr = !order.length && text.includes('%') ? ' formatted="false"' : '';
      lines.push(`    <string name="${name}"${attr}>${androidText(text, order)}</string>`);
      continue;
    }
    lines.push(`    <plurals name="${name}">`);
    if (forms.includes('one')) {
      if (texts[`${key}.one`] === undefined) throw new Error(`${key}.one: missing where ${key} is shown (a plural shows with all its forms)`);
      lines.push(`        <item quantity="one">${androidText(texts[`${key}.one`], order)}</item>`);
    }
    lines.push(`        <item quantity="other">${androidText(text, order)}</item>`);
    lines.push('    </plurals>');
  }
  lines.push('</resources>', '');
  return lines.join('\n');
}

/**
 * Every strings.xml the sources make: path under [GENERATED]/res → text. Throws on what would make wrong resources: a broken
 * contract, a malformed translation, a shipped language with keys in en (unless languages.json allowStale), two languages
 * on one qualifier.
 */
export function stringResources(strings, languages, translations) {
  const problems = [...validate(strings), ...validateLanguages(languages)];
  if (problems.length) throw new Error(`${problems.length} problem(s):\n${problems.join('\n')}`);
  const out = {};
  const warnings = [];
  for (const l of languages) {
    if (l.status !== 'shipped') continue;
    const dir = l.android === '' ? 'values' : `values-${l.android}`;
    let texts, from;
    if (LANGS.includes(l.id)) {
      texts = Object.fromEntries(Object.entries(strings).map(([k, v]) => [k, v[l.id]]));
      from = `${STRINGS} (${l.id})`;
    } else {
      const entries = translations[l.id];
      if (!entries) { problems.push(`${L10N}/${l.id}.json: missing for shipped ${l.id}`); continue; }
      const r = checkTranslation(strings, l, entries);
      problems.push(...r.problems);
      const gaps = r.required.filter((k) => !r.fresh.has(k));
      if (gaps.length && !l.allowStale) problems.push(`${L10N}/${l.id}.json: shipped with ${gaps.length} key(s) in en (${gaps.slice(0, 5).join(', ')}…)`);
      else if (gaps.length) warnings.push(`${l.id}: ${gaps.length} key(s) in en, allowed by ${LANGUAGES} allowStale`);
      texts = Object.fromEntries([...r.fresh].map((k) => [k, entries[k].t]));
      from = `${L10N}/${l.id}.json (${l.id}, values/ en where missing)`;
    }
    if (`res/${dir}/strings.xml` in out) problems.push(`${LANGUAGES} ${l.id}: values directory ${dir} used twice`);
    out[`res/${dir}/strings.xml`] = stringsXml(strings, texts, l.plural, from);
  }
  if (problems.length) throw new Error(`${problems.length} problem(s):\n${problems.join('\n')}`);
  return { files: out, warnings };
}

// ---- tokens.json → LarmuTokens.kt (exact decimals: no binary floating point between the JSON text and the Kotlin literal)

/** A decimal string or number as [digits BigInt, scale] (value = digits / 10^scale). */
function decimal(v) {
  const s = String(v).trim();
  const m = /^([+-]?)(\d*)(?:\.(\d*))?(?:[eE]([+-]?\d+))?$/.exec(s);
  if (!m || (m[2] === '' && (m[3] ?? '') === '')) throw new Error(`${TOKENS}: not a number: ${s}`);
  const frac = m[3] ?? '';
  let digits = BigInt((m[1] === '-' ? '-' : '') + ((m[2] || '0') + frac));
  let scale = frac.length - Number(m[4] ?? 0);
  if (scale < 0) { digits *= 10n ** BigInt(-scale); scale = 0; }
  return [digits, scale];
}

/** [digits, scale] as a plain decimal without trailing zeros (BigDecimal.stripTrailingZeros().toPlainString()). */
function plain([digits, scale]) {
  while (scale > 0 && digits % 10n === 0n) { digits /= 10n; scale--; }
  const negative = digits < 0n;
  let s = (negative ? -digits : digits).toString();
  if (scale > 0) { s = s.padStart(scale + 1, '0'); s = `${s.slice(0, -scale)}.${s.slice(-scale)}`; }
  return (negative ? '-' : '') + s;
}

const num = (v) => plain(decimal(v));
const times = (a, b) => { const [x, s] = decimal(a), [y, t] = decimal(b); return plain([x * y, s + t]); };
const over100 = (v) => { const [x, s] = decimal(v); return plain([x, s + 2]); };
const float = (v) => `${num(v)}f`;
const dp = (v) => `${num(v)}.dp`;
const camel = (css) => css.split('-').map((p, i) => (i === 0 ? p : p[0].toUpperCase() + p.slice(1))).join('');

/** #RRGGBB or rgba(r, g, b, a) → Color(0xAARRGGBB); alpha × 255 rounded half up, like the browser's 8-bit channel. */
export function color(css) {
  const s = String(css).trim();
  let argb;
  if (/^#[0-9A-Fa-f]{6}$/.test(s)) argb = 'FF' + s.slice(1).toUpperCase();
  else {
    const m = /^rgba\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*([\d.]+)\s*\)$/.exec(s);
    if (!m) throw new Error(`${TOKENS}: unsupported color ${s}`);
    const [x, scale] = decimal(times(m[4], 255));
    const unit = 10n ** BigInt(scale);
    const alpha = Number((x * 2n + unit) / (2n * unit));
    argb = [alpha, +m[1], +m[2], +m[3]].map((c) => {
      if (c > 255) throw new Error(`${TOKENS}: channel over 255 in ${s}`);
      return c.toString(16).toUpperCase().padStart(2, '0');
    }).join('');
  }
  return `Color(0x${argb})`;
}

export function tokensKotlin(t) {
  const o = [];
  const w = (s) => o.push(s);
  w(`// Generated from ${TOKENS} by ${SCRIPT}. Do not edit.`);
  w(`package ${TOKENS_PACKAGE}`);
  w('');
  w('import androidx.compose.animation.core.CubicBezierEasing');
  w('import androidx.compose.ui.graphics.Color');
  w('import androidx.compose.ui.unit.Dp');
  w('import androidx.compose.ui.unit.dp');
  w('import androidx.compose.ui.unit.sp');
  w('import kotlin.math.PI');
  w('');
  w('/** Design tokens (design/final/css/tokens.css). Names are the CSS custom property names in camelCase (`--ink-2` → `ink2`). */');
  w('object LarmuTokens {');

  // Sky: 4 stops + glow + stars per stage, each stage tied to its theme; order is the clockwise interpolation path.
  const skyKeys = ['s1', 's2', 's3', 's4', 'glow'];
  w("    /** [fromMinute]: local wall-clock minute of the day the stage starts (core.js phaseOf); it lasts until the next stage's. */");
  w(`    data class SkyStage(val name: String, val theme: String, ${skyKeys.map((k) => `val ${k}: Color`).join(', ')}, val stars: Float, val fromMinute: Int)`);
  w('');
  w('    object Sky {');
  for (const [name, s] of Object.entries(t.sky.stages)) {
    const from = /^([01][0-9]|2[0-3]):([0-5][0-9])$/.exec(String(s.from ?? ''));
    if (!from) throw new Error(`${TOKENS}: sky.stages.${name}.from must be HH:mm, got ${s.from}`);
    w(`        val ${name} = SkyStage("${name}", "${s.theme}", ${skyKeys.map((k) => color(s[k])).join(', ')}, ${float(s.stars)}, ${Number(from[1]) * 60 + Number(from[2])})`);
  }
  w('        /** Clockwise path used when the stage changes. */');
  w(`        val order: List<SkyStage> = listOf(${t.sky.order.join(', ')})`);
  w('        /** ‘항상 어둡게’ uses this stage at every hour. */');
  w(`        val alwaysDark: SkyStage = ${t.sky.alwaysDark}`);
  w('    }');
  w('');

  // Themes: ink/glass/accent colours + shadows; withoutBlur() swaps glass tokens for the solid fallbacks.
  const themes = t.theme.themes;
  const first = Object.values(themes)[0];
  const colorKeys = Object.keys(first.colors), shadowKeys = Object.keys(first.shadows);
  for (const [name, th] of Object.entries(themes)) {
    if (Object.keys(th.colors).join() !== colorKeys.join() || Object.keys(th.shadows).join() !== shadowKeys.join()) {
      throw new Error(`${TOKENS}: theme ${name} keys differ from ${Object.keys(themes)[0]}`);
    }
  }
  w('    data class Shadow(val y: Dp, val blur: Dp, val color: Color)');
  w('');
  w('    data class ThemeColors(');
  w('        val name: String,');
  colorKeys.forEach((k) => w(`        val ${camel(k)}: Color,`));
  shadowKeys.forEach((k) => w(`        val ${camel(k)}: Shadow,`));
  w('    ) {');
  w('        /** Blur unavailable (API 29–30, low-RAM, battery saver): glass becomes a translucent solid. */');
  w(`        fun withoutBlur(): ThemeColors = copy(${Object.entries(t.theme.noBlur).map(([k, v]) => `${camel(k)} = ${camel(String(v))}`).join(', ')})`);
  w('    }');
  w('');
  w('    object Theme {');
  for (const [name, th] of Object.entries(themes)) {
    w(`        val ${name} = ThemeColors(`);
    w(`            name = "${name}",`);
    for (const [k, c] of Object.entries(th.colors)) w(`            ${camel(k)} = ${color(c)},`);
    for (const [k, sh] of Object.entries(th.shadows)) w(`            ${camel(k)} = Shadow(${dp(sh.y)}, ${dp(sh.blur)}, ${color(sh.color)}),`);
    w('        )');
  }
  w('    }');
  w('');

  // Type: rem → sp (1rem = 16sp); big numerals also carry a dp cap (CSS min(rem, px)).
  const type = t.typography;
  w('    object Type {');
  w(`        val fontFamilies: List<String> = listOf(${type.font.map((f) => `"${f}"`).join(', ')})`);
  for (const [k, s] of Object.entries(type.size)) {
    w(`        val ${camel(k)} = ${times(s.rem, 16)}.sp`);
    if (s.maxPx != null) w(`        val ${camel(k)}Max = ${dp(s.maxPx)}`);
  }
  for (const [k, v] of Object.entries(type.weight)) w(`        const val ${camel(k)}: Int = ${num(v)}`);
  w('    }');
  w('');

  for (const [obj, group] of [['Spacing', 'spacing'], ['Radius', 'radius'], ['Size', 'size'], ['Blur', 'blur']]) {
    w(`    object ${obj} {`);
    for (const [k, v] of Object.entries(t[group])) w(`        val ${camel(k)} = ${dp(v)}`);
    w('    }');
    w('');
  }

  // Backdrop roles: which blur radius and saturate(%) each glass surface uses; selectors are checked by check-tokens.mjs.
  w('    /** Backdrop of a glass surface: CSS `blur(<blur>px) saturate(<saturation × 100>%)`; blur is a Gaussian standard deviation. */');
  w('    data class BackdropStyle(val blur: Dp, val saturation: Float)');
  w('');
  w('    object Backdrop {');
  for (const [role, r] of Object.entries(t.backdrop)) {
    const radius = t.blur[r.blur];
    if (radius === undefined) throw new Error(`${TOKENS}: backdrop ${role} uses unknown blur ${r.blur}`);
    w(`        val ${camel(role)} = BackdropStyle(${dp(radius)}, ${over100(r.saturate ?? 100)}f)`);
  }
  w('    }');
  w('');

  // Group orbs: palette per stored index, and the shared fallback examples every platform tests against.
  w('    /** Group orbs: light → mid → deep per stored colour index; [examples] follow tokens.json orb.fallback (tests). */');
  w('    object Orb {');
  w('        val palette: List<List<Color>> = listOf(');
  for (const p of t.orb.palette) w(`            listOf(${p.map(color).join(', ')}),`);
  w('        )');
  w('        data class Example(val groupId: String, val color: Int?, val index: Int)');
  w('        val examples: List<Example> = listOf(');
  for (const e of t.orb.examples) w(`            Example("${e.groupId}", ${e.color ?? 'null'}, ${e.index}),`);
  w('        )');
  w('    }');
  w('');

  // Motion: named springs are (response s, damping ratio); Compose spring(dampingRatio, stiffness = (2π / response)²).
  w('    data class Spring(val response: Float, val dampingRatio: Float) {');
  w('        val stiffness: Float get() = (2 * PI / response).let { (it * it).toFloat() }');
  w('    }');
  w('');
  w('    object Motion {');
  for (const [k, v] of Object.entries(t.motion.easing)) w(`        val ${camel(k)} = CubicBezierEasing(${v.map(float).join(', ')})`);
  for (const [k, s] of Object.entries(t.motion.springs)) w(`        val ${camel(k)} = Spring(${float(s.response)}, ${float(s.damping)})`);
  w('    }');
  w('}');
  w('');
  return o.join('\n');
}

// ---- files

/** Everything under [GENERATED]: relative path → text. */
export function generate(base = root) {
  const strings = JSON.parse(readFileSync(join(base, STRINGS), 'utf8'));
  const languages = JSON.parse(readFileSync(join(base, LANGUAGES), 'utf8'));
  const translations = {};
  for (const l of languages) {
    const path = join(base, L10N, `${l.id}.json`);
    if (!LANGS.includes(l.id) && existsSync(path)) translations[l.id] = JSON.parse(readFileSync(path, 'utf8'));
  }
  const { files, warnings } = stringResources(strings, languages, translations);
  files[`kotlin/${TOKENS_PACKAGE.replace(/\./g, '/')}/LarmuTokens.kt`] = tokensKotlin(JSON.parse(readFileSync(join(base, TOKENS), 'utf8')));
  return { files, warnings };
}

function listFiles(dir) {
  if (!existsSync(dir)) return [];
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    return statSync(path).isDirectory() ? listFiles(path) : [path];
  });
}

/**
 * Hand-written string resources elsewhere in android/ that reuse a generated name: resources of one name merge silently (the
 * app's wins over a library's), so a contract string would be replaced without a build error.
 */
export function collisions(files, base = root) {
  const generated = new Set(Object.values(files).flatMap((xml) => [...xml.matchAll(/<(?:string|plurals) name="([^"]+)"/g)].map((m) => m[1].toLowerCase())));
  const skip = new Set(['build', '.gradle', '.kotlin', 'generated', 'node_modules']);
  const found = [];
  const walk = (dir) => {
    for (const name of existsSync(dir) ? readdirSync(dir) : []) {
      const path = join(dir, name);
      if (statSync(path).isDirectory()) { if (!skip.has(name)) walk(path); continue; }
      if (!/\.xml$/.test(name) || !/\/res\/values[^/]*$/.test(dirname(path))) continue;
      for (const m of readFileSync(path, 'utf8').matchAll(/<(?:string|plurals|string-array)\s+name="([^"]+)"/g)) {
        if (generated.has(m[1].toLowerCase())) found.push(`${relative(base, path)}: ${m[1]} is a generated contract string (add it to ${STRINGS} or rename it)`);
      }
    }
  };
  walk(join(base, 'android'));
  return found;
}

function main() {
  const mode = process.argv[2];
  if (process.argv.length !== 3 || (mode !== '--write' && mode !== '--check')) {
    console.error(`usage: node ${SCRIPT} --write | --check`);
    process.exit(2);
  }
  const { files, warnings } = generate();
  warnings.forEach((w) => console.warn(`warning: ${w}`));
  const dir = join(root, GENERATED);
  const problems = collisions(files);
  const present = listFiles(dir).map((p) => relative(dir, p));
  if (mode === '--write') {
    for (const p of present) if (!(p in files)) rmSync(join(dir, p));
    for (const [p, text] of Object.entries(files)) {
      mkdirSync(dirname(join(dir, p)), { recursive: true });
      if (!existsSync(join(dir, p)) || readFileSync(join(dir, p), 'utf8') !== text) writeFileSync(join(dir, p), text);
    }
  } else {
    for (const p of present) if (!(p in files)) problems.push(`${GENERATED}/${p}: not made by the generator (run node ${SCRIPT} --write)`);
    for (const [p, text] of Object.entries(files)) {
      if (!existsSync(join(dir, p))) problems.push(`${GENERATED}/${p}: missing (run node ${SCRIPT} --write)`);
      else if (readFileSync(join(dir, p), 'utf8') !== text) problems.push(`${GENERATED}/${p}: differs from ${p.startsWith('res/') ? `${STRINGS}, ${L10N}/` : TOKENS} (run node ${SCRIPT} --write)`);
    }
  }
  if (problems.length) {
    problems.forEach((p) => console.error(p));
    process.exit(1);
  }
  const res = Object.keys(files).filter((p) => p.startsWith('res/')).map((p) => p.split('/')[1]);
  console.log(`${GENERATED}: ${mode === '--write' ? 'written' : 'up to date'} (${res.join(', ')}, LarmuTokens.kt)`);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) main();
