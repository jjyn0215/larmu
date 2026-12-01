import { useCallback, useEffect, useState } from 'react';
import { readPref, writePref } from '../platform/prefs';

/**
 * Light or dark (user decision 2026-12-01): the system's by default, or pinned in this browser — `larmu.scheme` in
 * localStorage, never the server. `data-scheme` on <html> pins it (theme/web.css); public/scheme.js applies the saved choice
 * before the first paint on every page, this module when it changes.
 */
export type Scheme = 'system' | 'light' | 'dark';
const KEY = 'scheme';

export function readScheme(): Scheme {
  const v = readPref(KEY);
  return v === 'light' || v === 'dark' ? v : 'system';
}

export function applyScheme(scheme: Scheme, root: HTMLElement = document.documentElement): void {
  if (scheme === 'system') root.removeAttribute('data-scheme');
  else root.setAttribute('data-scheme', scheme);
}

/** The choice and its setter; another tab's choice follows here too (the `storage` event). */
export function useScheme(): [Scheme, (next: Scheme) => void] {
  const [scheme, setState] = useState<Scheme>(readScheme);
  useEffect(() => {
    const onStorage = (e: StorageEvent) => {
      if (e.key !== null && e.key !== 'larmu.' + KEY) return;
      const next = readScheme();
      applyScheme(next);
      setState(next);
    };
    window.addEventListener('storage', onStorage);
    return () => window.removeEventListener('storage', onStorage);
  }, []);
  const set = useCallback((next: Scheme) => {
    writePref(KEY, next === 'system' ? null : next);
    applyScheme(next);
    setState(next);
  }, []);
  return [scheme, set];
}
