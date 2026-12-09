import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { readPref, writePref } from '../platform/prefs';
import { DEFAULT_LANG, isLang, OPENABLE, resolveLang } from './languages';
import { isLoaded, loadLang, pickLang, translate, type Lang, type Params, type StringKey } from './strings';

export type Translate = (key: StringKey, params?: Params) => string;

interface I18nValue {
  /** The language shown: the signed-in account's ([follow]), else this browser's ([browserLang]). */
  lang: Lang;
  /** This browser's language — its saved choice, else the browser's own: what the page shows signed out (the landing too). */
  browserLang: Lang;
  /** A choice made by the person (the public site's picker, the account screen): shown at once and saved for this browser. */
  setLang(lang: Lang): void;
  /**
   * Signed in, the account's language (its `uiLanguage`, PRD 개정 16) is shown — for the session only, never saved for this
   * browser; null (signed out) shows this browser's again. A fixed language (tests, the catalogue) stays; one this page
   * cannot show leaves this browser's.
   */
  follow(accountLanguage: string | null): void;
  t: Translate;
}

const I18nContext = createContext<I18nValue | null>(null);
const LANG_PREF = 'lang';
/** A language chunk that failed is tried again after 1 s, 2 s, 4 s… up to a minute (and at once when back online). */
const RETRY_FIRST_MS = 1000;
const RETRY_MAX_MS = 60_000;

/**
 * The language the public site sent to the sign-in page (`/login?lang=`, web v2 step 2) for this visit, then the saved choice
 * (the public site's picker, the account screen), then the browser's language list: this browser's language. Signed in, the
 * account's is shown instead, for the session only ([I18nValue.follow], App.tsx). Language never changes times or IDs (PRD 4).
 */
export function initialLang(): Lang {
  const asked = typeof location !== 'undefined' && location.pathname.replace(/\/+$/, '') === '/login' ? new URLSearchParams(location.search).get('lang') : null;
  if (isLang(asked)) return asked;
  const saved = readPref(LANG_PREF);
  if (isLang(saved)) return saved;
  return pickLang(typeof navigator === 'undefined' ? undefined : navigator.languages);
}

export function I18nProvider({ lang: fixed, children }: { lang?: Lang; children: ReactNode }) {
  const [browserLang, setBrowserLang] = useState<Lang>(() => fixed ?? initialLang());
  const [account, setAccount] = useState<Lang | null>(null);
  useEffect(() => {
    if (fixed) setBrowserLang(fixed);
  }, [fixed]);
  const lang = account ?? browserLang;
  // A language other than ko and en is a chunk of its own (docs/i18n-plan.md 2.4). Until it is here the page keeps the
  // language it shows (a switch never flashes English or remounts the screens); on the very first load it shows nothing.
  // A chunk that fails to load (offline, replaced by a deploy) shows English rather than nothing and is tried again,
  // sooner when the browser comes back online.
  const [shown, setShown] = useState<Lang | null>(() => (isLoaded(lang) ? lang : null));
  const current = isLoaded(lang) ? lang : shown;
  useEffect(() => {
    if (isLoaded(lang)) { setShown(lang); return; }
    let live = true;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const attempt = (tries: number) => {
      clearTimeout(timer);
      loadLang(lang).then(() => { if (live) setShown(lang); }, () => {
        if (!live) return;
        setShown((s) => s ?? DEFAULT_LANG);
        timer = setTimeout(() => attempt(tries + 1), Math.min(RETRY_MAX_MS, RETRY_FIRST_MS * 2 ** tries));
      });
    };
    const online = () => attempt(0);
    window.addEventListener('online', online);
    attempt(0);
    return () => { live = false; clearTimeout(timer); window.removeEventListener('online', online); };
  }, [lang]);
  useEffect(() => {
    if (!current) return;
    // Screen readers pick pronunciation from <html lang> (and CJK glyph forms follow it); every language is left-to-right.
    document.documentElement.lang = current;
    document.documentElement.dir = 'ltr';
  }, [current]);
  const setLang = useCallback((next: Lang) => {
    writePref(LANG_PREF, next);
    setBrowserLang(next);
    setAccount((a) => (a === null ? null : next)); // signed in (the account screen): shown now, the profile read again agrees
  }, []);
  const follow = useCallback((accountLanguage: string | null) => {
    setAccount(fixed || !accountLanguage ? null : resolveLang(accountLanguage, OPENABLE));
  }, [fixed]);
  const t = useCallback<Translate>((key, params) => translate(current ?? lang, key, params), [current, lang]);
  const value = useMemo(() => ({ lang: current ?? lang, browserLang, setLang, follow, t }), [current, lang, browserLang, setLang, follow, t]);
  if (!current) return null;
  return <I18nContext.Provider value={value}>{children}</I18nContext.Provider>;
}

export function useI18n(): I18nValue {
  const value = useContext(I18nContext);
  if (!value) throw new Error('useI18n outside <I18nProvider>');
  return value;
}

export const useT = (): Translate => useI18n().t;
