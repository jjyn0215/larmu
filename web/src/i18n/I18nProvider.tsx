import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { readPref, writePref } from '../platform/prefs';
import { LANGS, pickLang, translate, type Lang, type Params, type StringKey } from './strings';

export type Translate = (key: StringKey, params?: Params) => string;

interface I18nValue {
  lang: Lang;
  setLang(lang: Lang): void;
  t: Translate;
}

const I18nContext = createContext<I18nValue | null>(null);
const LANG_PREF = 'lang';

/**
 * The language the public site sent to the sign-in page (`/login?lang=`, web v2 step 2) for this visit, then the saved choice
 * (account settings, W5), then the browser's language list. Language never changes times or IDs (PRD 4).
 */
export function initialLang(): Lang {
  const asked = typeof location !== 'undefined' && location.pathname.replace(/\/+$/, '') === '/login' ? new URLSearchParams(location.search).get('lang') : null;
  if (asked && (LANGS as readonly string[]).includes(asked)) return asked as Lang;
  const saved = readPref(LANG_PREF);
  if (saved && (LANGS as readonly string[]).includes(saved)) return saved as Lang;
  return pickLang(typeof navigator === 'undefined' ? undefined : navigator.languages);
}

export function I18nProvider({ lang: fixed, children }: { lang?: Lang; children: ReactNode }) {
  const [lang, setLangState] = useState<Lang>(() => fixed ?? initialLang());
  useEffect(() => {
    if (fixed) setLangState(fixed);
  }, [fixed]);
  useEffect(() => {
    // Screen readers pick pronunciation from <html lang>; both languages are left-to-right.
    document.documentElement.lang = lang;
    document.documentElement.dir = 'ltr';
  }, [lang]);
  const setLang = useCallback((next: Lang) => {
    writePref(LANG_PREF, next);
    setLangState(next);
  }, []);
  const t = useCallback<Translate>((key, params) => translate(lang, key, params), [lang]);
  const value = useMemo(() => ({ lang, setLang, t }), [lang, setLang, t]);
  return <I18nContext.Provider value={value}>{children}</I18nContext.Provider>;
}

export function useI18n(): I18nValue {
  const value = useContext(I18nContext);
  if (!value) throw new Error('useI18n outside <I18nProvider>');
  return value;
}

export const useT = (): Translate => useI18n().t;
