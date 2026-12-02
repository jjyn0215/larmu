/**
 * The app's languages for the web (docs/i18n-plan.md 2.1–2.4): ui-contract/i18n/languages.json is the list, and
 * ui-contract/scripts/languages.mjs resolves a browser tag to one of its IDs — the same rules as the Android app
 * (shared/ui LanguageTags.kt), both tested against ui-contract/i18n/resolve-cases.json. Only shipped languages are offered;
 * a draft can be opened in the dev server with `/login?lang=<id>`.
 */
import list from '../../../ui-contract/i18n/languages.json';
import { pickLanguage, resolveLanguage, type LanguageEntry } from '../../../ui-contract/scripts/languages.mjs';

/** Every ID of languages.json (a test keeps them equal): `<html lang>`, the server's uiLanguage and the site path use it. */
export const LANGUAGE_IDS = ['ko', 'en', 'ja', 'zh-Hans', 'zh-Hant', 'es', 'de', 'fr'] as const;
export type Lang = (typeof LANGUAGE_IDS)[number];

export interface Language extends LanguageEntry {
  id: Lang;
}

export const LANGUAGES: readonly Language[] = list as Language[];
const byId = new Map(LANGUAGES.map((l) => [l.id, l]));
export const language = (id: Lang): Language => byId.get(id)!;

/** The languages the web offers (shipped). */
export const LANGS: readonly Lang[] = LANGUAGES.filter((l) => l.status === 'shipped').map((l) => l.id);
/** Shipped, plus the drafts in the dev server (reached only by `?lang=` or a saved choice, never listed). */
export const OPENABLE: readonly Lang[] = import.meta.env.MODE === 'development' ? LANGUAGES.map((l) => l.id) : LANGS;
/** Android's default resources are English (values/): the web falls back the same way. */
export const DEFAULT_LANG: Lang = 'en';

export const isLang = (value: unknown, among: readonly Lang[] = OPENABLE): value is Lang => typeof value === 'string' && (among as readonly string[]).includes(value);

/** A browser or account tag as one of [among]'s IDs (zh-TW → zh-Hant, es-419 → es), or null. */
export const resolveLang = (tag: string | null | undefined, among: readonly Lang[] = LANGS): Lang | null => resolveLanguage(tag, among) as Lang | null;

/** First supported language in the user's preference list (`navigator.languages`), else en. */
export function pickLang(preferred: readonly string[] | undefined, fallback: Lang = DEFAULT_LANG): Lang {
  const id = pickLanguage(preferred, LANGS) as Lang;
  return (preferred ?? []).some((tag) => resolveLang(tag)) ? id : fallback;
}

/** The public site's prefix for a language: `` (ko, the root) or `/en`, `/ja`… */
export const siteBase = (lang: Lang): string => (language(lang).site ? `/${language(lang).site}` : '');

/**
 * The terms and privacy policy exist in ko (the original) and en; other languages link to en (user decision 2026-12-02:
 * not translated until a native or legal review).
 */
export const policyBase = (lang: Lang): string => siteBase(lang === 'ko' ? 'ko' : 'en');

/** A region-bearing tag for the language when the browser gives none (Open Graph locale: ko_KR → ko-KR). */
export const regionTag = (lang: Lang): string => language(lang).og.replace('_', '-');
