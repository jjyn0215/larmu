/**
 * UI strings straight from the shared contract (m4-m5-plan P4): ui-contract/i18n/strings.json is key → { ko, en },
 * already with `Larmu` written in place of `{app}`. The web picks one language and fills `{name}` placeholders; ko and en
 * are bundled as they are, so a new key is usable as soon as it is in strings.json (ui-contract/README for the steps).
 * Another language (docs/i18n-plan.md 2.4) is a generated dictionary, src/generated/strings/<id>.json (scripts/gen-strings.mjs:
 * its fresh translations with en filled in key by key), loaded only when it is shown ([loadLang]).
 */
import strings from '../../../ui-contract/i18n/strings.json';
import { DEFAULT_LANG, LANGS, pickLang, type Lang } from './languages';

export { DEFAULT_LANG, LANGS, pickLang, type Lang };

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
  if (lang === 'ko' || lang === 'en') return format(entry[lang], params);
  // Not loaded yet (the provider waits for it, so this is a caller outside it): English, the default resources.
  return format(dictionaries.get(lang)?.[key] ?? entry.en, params);
}

export const hasKey = (key: string): key is StringKey => Object.hasOwn(strings, key);

/** The generated dictionaries of the other languages, one chunk each (src/generated/strings/<id>.json). */
const loaders = import.meta.glob<{ default: Record<string, string> }>('../generated/strings/*.json');
const dictionaries = new Map<Lang, Record<string, string>>();

/** Whether [lang]'s strings are here: ko and en always, another language once [loadLang] has brought it. */
export const isLoaded = (lang: Lang): boolean => lang === 'ko' || lang === 'en' || dictionaries.has(lang);

/**
 * Brings [lang]'s dictionary (a language without one — not generated in this build — shows in English). A chunk that fails to
 * load (offline, a deploy replaced it) rejects and is not remembered, so a later call tries again.
 */
export async function loadLang(lang: Lang): Promise<void> {
  if (isLoaded(lang)) return;
  const load = loaderFor(lang);
  dictionaries.set(lang, load ? (await load()).default : {});
}

type Loader = () => Promise<{ default: Record<string, string> }>;
let loaderFor = (lang: Lang): Loader | undefined => loaders[`../generated/strings/${lang}.json`];

/** Tests: a dictionary as the generator would write it. */
export const setDictionaryForTest = (lang: Lang, dictionary: Record<string, string> | null) => {
  if (dictionary) dictionaries.set(lang, dictionary);
  else dictionaries.delete(lang);
};

/** Tests: how a language's chunk loads (null: the generated ones). */
export const setLoaderForTest = (load: ((lang: Lang) => Loader | undefined) | null) => {
  loaderFor = load ?? ((lang: Lang): Loader | undefined => loaders[`../generated/strings/${lang}.json`]);
};
