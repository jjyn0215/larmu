import type { GisPort } from '../session/gis';
import type { LandingSignInDeps } from '../site/landing/signIn';
import { mockApi } from './mockApi';

/**
 * Development and browser tests: the landing's Google button without Google (dev server, `/?mock=out` or `/?mock=new`). The
 * “button” is ours, shaped like Google's personalised one (“지민(으)로 계속”), and hands over a mock credential; the session goes to
 * this page's own mock API (dev/mockApi.ts), and the app opens signed in (`?mock`). `?gis=off` acts as Google not drawing it,
 * `?gisWait=<ms>` as Google's script on a slow line (its answer that much later; 50 ms otherwise). As Google's, the button counts
 * as drawn only once its place can be seen (Google sizes its frame only then: a `visibility: hidden` place kept the real one
 * 0 × 0, release 0.2.4), within session/gis.ts's 5 s. Clicks are counted on `window.__larmuGis`.
 */
export function mockLanding(mode: string): LandingSignInDeps {
  const query = new URLSearchParams(window.location.search);
  const { fetch } = mockApi(mode);
  const seen = { clicks: 0, rendered: [] as { theme: string; lang: string; width: number }[] };
  (window as unknown as { __larmuGis?: typeof seen }).__larmuGis = seen;
  let callback: ((credential: string) => void) | null = null;
  const gis: GisPort = {
    async start(onCredential) {
      callback = onCredential;
      await new Promise((r) => setTimeout(r, Number(query.get('gisWait') ?? 50)));
      return query.get('gis') !== 'off';
    },
    renderButton(el, options) {
      seen.rendered.push({ theme: options.theme, lang: options.lang, width: options.width });
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'gis-mock';
      button.textContent = options.lang === 'ko' ? '지민(으)로 계속' : 'Continue as Jimin';
      // Shaped like Google's white pill (set through the CSSOM: no inline style attribute, as the CSP wants).
      Object.assign(button.style, { width: `${options.width}px`, maxWidth: '100%', minHeight: '44px', borderRadius: '999px', border: '1px solid #DADCE0',
        background: '#FFFFFF', color: '#3C4043', font: 'inherit', fontWeight: '550', cursor: 'pointer' });
      button.addEventListener('click', () => { seen.clicks += 1; callback?.('mock-google-credential'); });
      el.replaceChildren(button);
      return drawnWhereSeen(el);
    },
    takeNonce: () => true,
    renew() {},
  };
  return {
    gis,
    fromGoogle: async () => { await new Promise((r) => setTimeout(r, 150)); return { idToken: 'mock-id-token', displayName: '지민' }; },
    probe: async () => 'out',
    go: (path) => window.location.replace(`${path}?mock`),
    fetch,
  };
}

/** Google's button counts as drawn once [el] can be seen (not `visibility: hidden`, laid out), within 5 s (session/gis.ts). */
function drawnWhereSeen(el: HTMLElement): Promise<boolean> {
  const started = Date.now();
  return new Promise((resolve) => {
    const check = () => {
      if (!el.isConnected) resolve(false);
      else if (getComputedStyle(el).visibility === 'visible' && el.getClientRects().length > 0) resolve(true);
      else if (Date.now() - started >= 5_000) resolve(false);
      else setTimeout(check, 50);
    };
    check();
  });
}
