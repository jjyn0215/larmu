import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { readPref, writePref } from '../platform/prefs';
import { isLang } from './languages';
import { isLoaded, loadLang, pickLang, translate, type Lang, type Params, type StringKey } from './strings';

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
  if (isLang(asked)) return asked;
  const saved = readPref(LANG_PREF);
  if (isLang(saved)) return saved;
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
  // A language other than ko and en is a chunk of its own (docs/i18n-plan.md 2.4): nothing shows until it is here, so the
  // page never flashes in English first (lang-flicker).
  const [loaded, setLoaded] = useState(() => isLoaded(lang));
  useEffect(() => {
    if (isLoaded(lang)) { setLoaded(true); return; }
    let live = true;
    setLoaded(false);
    void loadLang(lang).then(() => { if (live) setLoaded(true); });
    return () => { live = false; };
  }, [lang]);
  // `loaded` is a dependency on purpose: the same language gives a new t once its strings are here.
  const t = useCallback<Translate>((key, params) => translate(lang, key, params), [lang, loaded]);
  const value = useMemo(() => ({ lang, setLang, t }), [lang, setLang, t]);
  if (!isLoaded(lang)) return null;
  return <I18nContext.Provider value={value}>{children}</I18nContext.Provider>;
}

export function useI18n(): I18nValue {
  const value = useContext(I18nContext);
  if (!value) throw new Error('useI18n outside <I18nProvider>');
  return value;
}

export const useT = (): Translate => useI18n().t;
