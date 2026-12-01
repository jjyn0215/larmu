import { startScheme } from '../theme/schemeCore';
import { pinHeroScheme } from './heroScheme';
import { startLanding } from './signedIn';

/*
 * The public site's only script (design/web-v2 공개 홈: static first, the least script). It never renders account data.
 * - Landing: someone already signed in goes to their schedules (history replaced). Until the answer comes — or when it does not
 *   (no network, the server down, signed out, Access's sign-in page) — the page stays as it is, with its sign-in links.
 * - A language link also becomes the app's display language (the `lang` preference, platform/prefs.ts).
 */
function goHomeIfSignedIn(): void {
  const params = new URLSearchParams(location.search);
  if (import.meta.env.DEV && params.has('mock')) {
    // Development: the mock API lives inside the app page; `?mock=out` stays signed out like the app.
    if (params.get('mock') !== 'out' && document.documentElement.dataset.site === 'landing') location.replace(`/schedules${location.search}`);
    return;
  }
  void startLanding(document, fetch.bind(window), (path) => location.replace(path));
}

function rememberLanguage(): void {
  document.addEventListener('click', (e) => {
    const link = (e.target as Element | null)?.closest<HTMLAnchorElement>('a[data-lang]');
    const lang = link?.dataset.lang;
    if (!lang) return;
    try { localStorage.setItem('larmu.lang', lang); } catch { /* a display preference is best effort */ }
  });
}

goHomeIfSignedIn();
rememberLanguage();
// Light or dark: the saved choice again (should /scheme.js not have loaded), other tabs' changes, and the hero picture.
startScheme();
pinHeroScheme(document);
