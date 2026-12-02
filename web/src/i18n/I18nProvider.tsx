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
  // A language other than ko and en is a chunk of its own (docs/i18n-plan.md 2.4). Until it is here the page keeps the
  // language it shows (a switch never flashes English or remounts the screens); on the very first load it shows nothing.
  const [shown, setShown] = useState<Lang | null>(() => (isLoaded(lang) ? lang : null));
  const current = isLoaded(lang) ? lang : shown;
  useEffect(() => {
    if (isLoaded(lang)) { setShown(lang); return; }
    let live = true;
    void loadLang(lang).then(() => { if (live) setShown(lang); });
    return () => { live = false; };
  }, [lang]);
  useEffect(() => {
    if (!current) return;
    // Screen readers pick pronunciation from <html lang> (and CJK glyph forms follow it); every language is left-to-right.
    document.documentElement.lang = current;
    document.documentElement.dir = 'ltr';
  }, [current]);
  const setLang = useCallback((next: Lang) => {
    writePref(LANG_PREF, next);
    setLangState(next);
  }, []);
  const t = useCallback<Translate>((key, params) => translate(current ?? lang, key, params), [current, lang]);
  const value = useMemo(() => ({ lang: current ?? lang, setLang, t }), [current, lang, setLang, t]);
  if (!current) return null;
  return <I18nContext.Provider value={value}>{children}</I18nContext.Provider>;
}

export function useI18n(): I18nValue {
  const value = useContext(I18nContext);
  if (!value) throw new Error('useI18n outside <I18nProvider>');
  return value;
}

export const useT = (): Translate => useI18n().t;
