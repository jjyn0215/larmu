/**
 * UI strings straight from the shared contract (m4-m5-plan P4): ui-contract/i18n/strings.json is key → { ko, en },
 * already with `Larmu` written in place of `{app}`. The web picks one language and fills `{name}` placeholders;
 * nothing is generated, so a new key is usable as soon as it is in strings.json (ui-contract/README for the steps).
 */
import strings from '../../../ui-contract/i18n/strings.json';

export type Lang = 'ko' | 'en';
export const LANGS: readonly Lang[] = ['ko', 'en'];
/** Android's default resources are English (values/), Korean is values-ko: the web falls back the same way. */
export const DEFAULT_LANG: Lang = 'en';

export type StringKey = keyof typeof strings;
export type Params = Readonly<Record<string, string | number>>;

const PLACEHOLDER = /\{(\w+)\}/g;

/** `{name}` → params.name. A placeholder without a value stays as written so a missing argument shows up, never as "undefined". */
export function format(template: string, params?: Params): string {
  if (!params) return template;
  // A replacer function: `$&`, `$1` in user text (alarm or member names) are inserted literally.
  return template.replace(PLACEHOLDER, (whole, name: string) => (Object.hasOwn(params, name) ? String(params[name]) : whole));
}

const warned = new Set<string>();

/**
 * The string for `key` in `lang`. A key that is not in the contract (a dynamic key built from a server value the web
 * does not know yet, e.g. a new role) shows the key itself instead of breaking the render; development builds warn once.
 */
const plurals = new Map<Lang, Intl.PluralRules>();
const pluralRules = (lang: Lang) => plurals.get(lang) ?? plurals.set(lang, new Intl.PluralRules(lang)).get(lang)!;

/**
 * Plural keys (ui-contract/README rule 8): when `{n}` is a number and the key has a `.one` form, the language's plural rule
 * picks it (en 1 → `.one`; ko has no `one`, so its base text is always used).
 */
function pluralKey(lang: Lang, key: StringKey, params?: Params): StringKey {
  const n = params?.n;
  const one = `${key}.one`;
  return typeof n === 'number' && Object.hasOwn(strings, one) && pluralRules(lang).select(n) === 'one' ? (one as StringKey) : key;
}

export function translate(lang: Lang, key: StringKey, params?: Params): string {
  key = pluralKey(lang, key, params);
  const entry = Object.hasOwn(strings, key) ? strings[key] : undefined;
  if (!entry) {
    if (import.meta.env.DEV && !warned.has(key)) {
      warned.add(key);
      console.warn(`i18n: no string "${key}" in ui-contract/i18n/strings.json`);
    }
    return key;
  }
  return format(entry[lang], params);
}

export const hasKey = (key: string): key is StringKey => Object.hasOwn(strings, key);

/** First supported language in the user's preference list (`navigator.languages`), by primary subtag: ko-KR → ko, en-GB → en. */
export function pickLang(preferred: readonly string[] | undefined, fallback: Lang = DEFAULT_LANG): Lang {
  for (const tag of preferred ?? []) {
    const primary = tag.toLowerCase().split(/[-_]/)[0];
    if ((LANGS as readonly string[]).includes(primary)) return primary as Lang;
  }
  return fallback;
}
