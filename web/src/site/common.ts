import { type Scheme, startScheme } from '../theme/schemeCore';
import { startLanding } from './signedIn';

/*
 * What every public page does as it starts (design/web-v2 공개 홈: static first, the least script; it never renders account
 * data): the landing sends someone already signed in to their schedules (history replaced) — until the answer comes, or when
 * it does not (no network, the server down, signed out, Access's sign-in page), the page stays as it is with its sign-in links;
 * a language link also becomes the app's display language (the `lang` preference, platform/prefs.ts); light or dark is the
 * saved choice again (should /scheme.js not have loaded) and follows other tabs.
 */
export function startSite(opts: { onSchemeChange?: (scheme: Scheme) => void; onLandingStays?: () => void } = {}): void {
  goHomeIfSignedIn(opts.onLandingStays);
  rememberLanguage();
  closeLanguageMenus();
  startScheme(opts.onSchemeChange);
}

/** The language menu (three languages or more, site-pages.mjs langSwitch): Escape or a click outside closes it. */
export function closeLanguageMenus(): void {
  const open = () => Array.from(document.querySelectorAll<HTMLDetailsElement>('details.site-langs[open]'));
  document.addEventListener('click', (e) => {
    for (const menu of open()) if (!menu.contains(e.target as Node)) menu.open = false;
  });
  document.addEventListener('keydown', (e) => {
    if (e.key !== 'Escape') return;
    for (const menu of open()) {
      menu.open = false;
      menu.querySelector('summary')?.focus();
    }
  });
}

function goHomeIfSignedIn(onStay?: () => void): void {
  const params = new URLSearchParams(location.search);
  if (import.meta.env.DEV && params.has('mock')) {
    // Development: the mock API lives inside the app page; `?mock=out` (and `=new`, a Google account without Larmu) stays
    // signed out like the app.
    if (document.documentElement.dataset.site !== 'landing') return;
    if (params.get('mock') === 'out' || params.get('mock') === 'new') onStay?.();
    else location.replace(`/schedules${location.search}`);
    return;
  }
  void startLanding(document, fetch.bind(window), (path) => location.replace(path), window, onStay);
}

function rememberLanguage(): void {
  document.addEventListener('click', (e) => {
    const link = (e.target as Element | null)?.closest<HTMLAnchorElement>('a[data-lang]');
    const lang = link?.dataset.lang;
    if (!lang) return;
    try { localStorage.setItem('larmu.lang', lang); } catch { /* a display preference is best effort */ }
  });
}
