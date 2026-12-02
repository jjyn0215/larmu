/**
 * Light or dark without React (user decision 2026-12-01), for the app's entry and the public site's script alike: the saved
 * choice (`larmu.scheme` in localStorage, never the server) and `data-scheme` on <html> (theme/web.css). public/scheme.js does
 * the same before the first paint; this repeats it once the page's own script runs (should that file not have loaded) and
 * keeps every open page in step when another tab changes the choice.
 */
export type Scheme = 'system' | 'light' | 'dark';
export const SCHEME_KEY = 'larmu.scheme';

export function readScheme(): Scheme {
  try {
    const v = globalThis.localStorage?.getItem(SCHEME_KEY);
    return v === 'light' || v === 'dark' ? v : 'system';
  } catch {
    return 'system'; // storage unavailable (private mode, disabled): the system's choice
  }
}

/** Saves [scheme] (best effort) and applies it. */
export function saveScheme(scheme: Scheme): void {
  try {
    if (scheme === 'system') globalThis.localStorage?.removeItem(SCHEME_KEY);
    else globalThis.localStorage?.setItem(SCHEME_KEY, scheme);
  } catch {
    // A display preference is best effort: this page still shows it.
  }
  applyScheme(scheme);
}

export function applyScheme(scheme: Scheme, root: HTMLElement = document.documentElement): void {
  if (scheme === 'system') root.removeAttribute('data-scheme');
  else root.setAttribute('data-scheme', scheme);
}

/** Another tab changed the choice (or cleared storage): this page follows. Returns the remover. */
export function followSchemeAcrossTabs(onChange?: (scheme: Scheme) => void): () => void {
  const onStorage = (e: StorageEvent) => {
    if (e.key !== null && e.key !== SCHEME_KEY) return;
    const next = readScheme();
    applyScheme(next);
    onChange?.(next);
  };
  window.addEventListener('storage', onStorage);
  return () => window.removeEventListener('storage', onStorage);
}

/** A page's start: the saved choice now, and other tabs' changes from here on ([onChange] after each). */
export function startScheme(onChange?: (scheme: Scheme) => void): () => void {
  applyScheme(readScheme());
  return followSchemeAcrossTabs(onChange);
}

/** The scheme the page shows now: the pinned one, else the system's. */
export function shownScheme(root: HTMLElement = document.documentElement): 'light' | 'dark' {
  const pinned = root.getAttribute('data-scheme');
  if (pinned === 'light' || pinned === 'dark') return pinned;
  return typeof matchMedia === 'function' && matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}
