import { useCallback, useEffect, useState } from 'react';
import { followSchemeAcrossTabs, readScheme, saveScheme, shownScheme, type Scheme } from './schemeCore';

export { applyScheme, readScheme, type Scheme } from './schemeCore';

/**
 * The choice for a control (the account page's 화면 테마): its value follows another tab's change; applying the choice to the
 * page is schemeCore's, started for the whole app in main.tsx.
 */
export function useScheme(): [Scheme, (next: Scheme) => void] {
  const [scheme, setState] = useState<Scheme>(readScheme);
  useEffect(() => followSchemeAcrossTabs(setState), []);
  const set = useCallback((next: Scheme) => {
    saveScheme(next);
    setState(next);
  }, []);
  return [scheme, set];
}

/** Light or dark as the page shows it now, following a pin (`data-scheme`) and the system's change alike. */
export function useShownScheme(): 'light' | 'dark' {
  const [shown, setShown] = useState(shownScheme);
  useEffect(() => {
    const update = () => setShown(shownScheme());
    const media = typeof matchMedia === 'function' ? matchMedia('(prefers-color-scheme: dark)') : null;
    media?.addEventListener?.('change', update);
    const observer = typeof MutationObserver === 'function' ? new MutationObserver(update) : null;
    observer?.observe(document.documentElement, { attributes: true, attributeFilter: ['data-scheme'] });
    return () => { media?.removeEventListener?.('change', update); observer?.disconnect(); };
  }, []);
  return shown;
}
