// ui-contract/i18n/languages.json is the one list of the app's languages (docs/i18n-plan.md 2.1): ID (BCP 47), native
// name, status (draft: in the repository, shown nowhere; shipped: offered everywhere), CLDR plural categories, Android engine
// resource qualifier, Compose MP resource directories, public site path, Open Graph locale, body font and month style.
// This module reads it and resolves a system or browser language tag to one of its IDs — the same rules as shared/ui
// LanguageTags.kt, both tested against ui-contract/i18n/resolve-cases.json. The web imports it (languages.d.mts), so it
// stays free of Node modules: strings.mjs reads the file.
export const LANGUAGES = 'ui-contract/i18n/languages.json';
export const STATUSES = ['draft', 'shipped'];
export const CLDR_PLURALS = ['zero', 'one', 'two', 'few', 'many', 'other'];
export const FONTS = ['pretendard', 'system'];
export const MONTHS = ['long', 'short'];
/**
 * Chinese by region when the tag has no script: Traditional in TW, HK, MO; Simplified in CN, SG, MY. Any other Chinese tag
 * (zh, zh-US) cannot be told and reads en — better English than the wrong script (review 2026-12-02).
 */
export const HANT_REGIONS = ['TW', 'HK', 'MO'];
export const HANS_REGIONS = ['CN', 'SG', 'MY'];
const FIELDS = ['id', 'native', 'status', 'plural', 'android', 'compose', 'site', 'og', 'font', 'month'];

/** Canonical text: one language per line in list order, fields in [FIELDS] order. */
export function serializeLanguages(list) {
  return `[\n${list.map((l) => `  { ${FIELDS.filter((f) => f in l).concat(Object.keys(l).filter((f) => !FIELDS.includes(f)))
    .map((f) => `${JSON.stringify(f)}: ${JSON.stringify(l[f]).replace(/","/g, '", "')}`).join(', ')} }`).join(',\n')}\n]\n`;
}

/** Rules every tool relies on: ko and en shipped, unique IDs and directories, known values. */
export function validateLanguages(list) {
  const problems = [];
  if (!Array.isArray(list)) return [`${LANGUAGES}: not a list`];
  const ids = new Set(), compose = new Map(), android = new Map(), sites = new Map();
  for (const l of list) {
    const id = l?.id;
    const where = `${LANGUAGES} ${id ?? '?'}`;
    for (const f of FIELDS) if (!(f in (l ?? {}))) problems.push(`${where}: missing ${f}`);
    const extra = Object.keys(l ?? {}).filter((f) => !FIELDS.includes(f) && f !== 'allowStale');
    if (extra.length) problems.push(`${where}: unknown fields ${extra}`);
    if (typeof id !== 'string' || !/^[a-z]{2,3}(-[A-Z][a-z]{3})?$/.test(id)) problems.push(`${where}: id must be a BCP 47 language with an optional script (no region)`);
    if (ids.has(id)) problems.push(`${where}: duplicate id`);
    ids.add(id);
    if (!STATUSES.includes(l.status)) problems.push(`${where}: status must be ${STATUSES.join(' or ')}`);
    if (!Array.isArray(l.plural) || !l.plural.includes('other') || l.plural.some((p) => !CLDR_PLURALS.includes(p))) problems.push(`${where}: plural must be CLDR categories with other`);
    else if (l.plural.some((p) => p !== 'one' && p !== 'other')) problems.push(`${where}: only one/other plural forms exist in the contract (ui-contract/README 복수형)`);
    if (typeof l.native !== 'string' || !l.native) problems.push(`${where}: native name missing`);
    if (!FONTS.includes(l.font)) problems.push(`${where}: font must be ${FONTS.join(' or ')}`);
    if (!MONTHS.includes(l.month)) problems.push(`${where}: month must be ${MONTHS.join(' or ')}`);
    if (typeof l.og !== 'string' || !/^[a-z]{2}_[A-Z]{2}$/.test(l.og)) problems.push(`${where}: og must look like ko_KR`);
    if (l.allowStale !== undefined && (l.allowStale !== true || l.status !== 'shipped')) problems.push(`${where}: allowStale is only true on a shipped language`);
    if (!Array.isArray(l.compose) || !l.compose.length) problems.push(`${where}: compose directories missing`);
    // Compose MP has no script qualifier: a region-less values-zh would show one script to the other script's readers.
    if (String(id).includes('-') && (l.compose ?? []).some((d) => !d.includes('-r'))) problems.push(`${where}: a script language's Compose directories carry a region (values-zh-rTW…)`);
    for (const d of l.compose ?? []) {
      if (d !== '' && !/^[a-z]{2,3}(-r[A-Z]{2})?$/.test(d)) problems.push(`${where}: compose directory values-${d} is not a Compose MP language(-region) qualifier`);
      if (compose.has(d)) problems.push(`${where}: compose directory values${d && '-' + d} also used by ${compose.get(d)}`);
      compose.set(d, id);
    }
    if (typeof l.android !== 'string' || (l.android !== '' && !/^([a-z]{2,3}|b\+[a-z]{2,3}(\+[A-Z][a-z]{3})?)$/.test(l.android))) problems.push(`${where}: android qualifier must be "", ll or b+ll+Scrp`);
    if (android.has(l.android)) problems.push(`${where}: android qualifier also used by ${android.get(l.android)}`);
    android.set(l.android, id);
    if (typeof l.site !== 'string' || (l.site !== '' && l.site !== id)) problems.push(`${where}: site path must be "" (the root) or the id`);
    if (sites.has(l.site)) problems.push(`${where}: site path also used by ${sites.get(l.site)}`);
    sites.set(l.site, id);
  }
  for (const base of ['ko', 'en']) {
    const l = list.find((x) => x?.id === base);
    if (!l || l.status !== 'shipped') problems.push(`${LANGUAGES}: ${base} must be listed and shipped (strings.json holds ko/en)`);
  }
  // Languages of one primary language (zh-Hans, zh-Hant) ship together: one shipped alone would show its script to the
  // other's readers wherever the region does not tell them apart.
  const byPrimary = new Map();
  for (const l of list) byPrimary.set(String(l?.id).split('-')[0], [...(byPrimary.get(String(l?.id).split('-')[0]) ?? []), l]);
  for (const [primary, group] of byPrimary) {
    if (group.length > 1 && new Set(group.map((l) => l.status)).size > 1) problems.push(`${LANGUAGES}: ${group.map((l) => l.id).join(' and ')} must have the same status (${primary} ships as one)`);
  }
  const en = list.find((x) => x?.id === 'en');
  if (en && (en.android !== '' || !en.compose?.includes(''))) problems.push(`${LANGUAGES}: en is the default resources (android "", compose "")`);
  return problems;
}

/** A tag split into language (lower case), script (Title case) and region (upper case); `_` is read as `-`. */
export function splitTag(tag) {
  const parts = String(tag ?? '').trim().replace(/_/g, '-').split('-').filter(Boolean);
  const language = (parts.shift() ?? '').toLowerCase();
  let script = '', region = '';
  if (parts[0] && /^[A-Za-z]{4}$/.test(parts[0])) {
    const s = parts.shift();
    script = s[0].toUpperCase() + s.slice(1).toLowerCase();
  }
  if (parts[0] && /^([A-Za-z]{2}|\d{3})$/.test(parts[0])) region = parts.shift().toUpperCase();
  return { language, script, region };
}

/**
 * The language ID for a system or browser tag, if [available] has it: Chinese by script, else by region (TW, HK, MO
 * Traditional, anything else Simplified); every other language by its primary subtag (es-419 → es). Null otherwise.
 */
export function resolveLanguage(tag, available) {
  const { language, script, region } = splitTag(tag);
  if (!language) return null;
  // A whole ID the list has (en-XA, the pseudo-locale of development builds) before the language rules.
  const whole = [language, script, region].filter(Boolean).join('-');
  if (whole.includes('-') && available.includes(whole)) return whole;
  let id = language;
  if (language === 'zh') {
    id = script === 'Hant' || (!script && HANT_REGIONS.includes(region)) ? 'zh-Hant'
      : script === 'Hans' || (!script && HANS_REGIONS.includes(region)) ? 'zh-Hans' : null;
  }
  return id && available.includes(id) ? id : null;
}

/** The first preference [available] has, else en (the default resources). */
export function pickLanguage(preferred, available) {
  for (const tag of preferred ?? []) {
    const id = resolveLanguage(tag, available);
    if (id) return id;
  }
  return 'en';
}

/**
 * The tag the app applies for [id] (Android per-app language, desktop default locale). Compose MP resources pick by language
 * and region only (no script), and Chinese has only region directories (Simplified values-zh-rCN/-rSG, Traditional
 * values-zh-rTW/-rHK/-rMO), so Chinese carries one of its script's regions: the system's when it is one, else CN / TW.
 * Other languages stay without a region, as before.
 */
export function platformTag(id, systemRegion) {
  const region = String(systemRegion ?? '').toUpperCase();
  if (id === 'zh-Hant') return `zh-Hant-${HANT_REGIONS.includes(region) ? region : 'TW'}`;
  if (id === 'zh-Hans') return `zh-Hans-${region === 'SG' ? 'SG' : 'CN'}`;
  return id;
}

/** Compose MP resource language and region for a tag: its language among [available] (else en), applied as [platformTag]. */
export function resourceQualifiers(tag, available) {
  const { region } = splitTag(tag);
  const id = resolveLanguage(tag, available) ?? 'en';
  const applied = splitTag(platformTag(id, region));
  return { language: applied.language, region: id.startsWith('zh-') ? applied.region : '' };
}

/**
 * Following the system language: the tag to apply instead of [systemTag] so Compose resources find its script's directory
 * (zh-Hans-HK → zh-Hans-CN, zh-Hant-US → zh-Hant-TW), or null when [systemTag] already finds it — every other language, and a
 * Chinese tag that cannot be told (zh, zh-US), which matches no directory and reads en.
 */
export function followSystem(systemTag, available) {
  const id = resolveLanguage(systemTag, available);
  if (!id || !id.startsWith('zh-')) return null;
  const system = splitTag(systemTag);
  const { language, region } = resourceQualifiers(systemTag, available);
  return language === system.language && region === system.region ? null : platformTag(id, system.region);
}
