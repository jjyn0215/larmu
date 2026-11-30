/*
 * The public site's only script (design/web-v2 공개 홈: static first, the least script). It never renders account data.
 * - Landing: someone already signed in goes to their schedules (history replaced). Until the answer comes — or when it does not
 *   (no network, the server down, signed out) — the page stays as it is, with its sign-in links.
 * - A language link also becomes the app's display language (the `lang` preference, platform/prefs.ts).
 */
const PROFILE = '/api/v1/account/profile';

function goHomeIfSignedIn(): void {
  if (document.documentElement.dataset.site !== 'landing') return;
  const params = new URLSearchParams(location.search);
  if (import.meta.env.DEV && params.has('mock')) {
    // Development: the mock API lives inside the app page; `?mock=out` stays signed out like the app.
    if (params.get('mock') !== 'out') location.replace(`/schedules${location.search}`);
    return;
  }
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), 5_000);
  fetch(PROFILE, { credentials: 'same-origin', headers: { Accept: 'application/json' }, signal: abort.signal })
    .then((r) => { if (r.ok) location.replace('/schedules'); })
    .catch(() => { /* stay */ })
    .finally(() => clearTimeout(timer));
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
