import { sessionHint, setSessionHint } from '../session/sessionHint';

/** The profile of the signed-in account (cookie session); 401 when signed out. */
export const PROFILE = '/api/v1/account/profile';

/**
 * Whether this browser has a session: only the API's own profile answer says yes — 200, JSON, with a string `userId`, not
 * redirected, never from a cache. Behind Cloudflare Access a signed-out visitor's request is redirected to Access's sign-in
 * page (200 HTML), and a proxy may answer 200 HTML: neither is a session. No answer within [timeoutMs]: no.
 */
export async function signedIn(fetcher: typeof fetch, timeoutMs = 5_000): Promise<boolean> {
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), timeoutMs);
  try {
    const r = await fetcher(PROFILE, {
      credentials: 'same-origin', cache: 'no-store', redirect: 'manual', headers: { Accept: 'application/json' }, signal: abort.signal,
    });
    if (r.type === 'opaqueredirect' || r.redirected || r.status !== 200) return false;
    if (!(r.headers.get('content-type') ?? '').toLowerCase().startsWith('application/json')) return false;
    const body: unknown = await r.json();
    return !!body && typeof body === 'object' && typeof (body as { userId?: unknown }).userId === 'string';
  } catch {
    return false;
  } finally {
    clearTimeout(timer);
  }
}

/**
 * The landing (and only the landing) sends someone signed in on to their schedules; it stays otherwise. A browser known to be
 * signed out (`sessionHint`, web-check bug 10) is not asked about: that answer was a 401 on every visit. The answer is kept.
 */
export async function startLanding(doc: Document, fetcher: typeof fetch, go: (path: string) => void): Promise<void> {
  if (doc.documentElement.dataset.site !== 'landing') return;
  if (sessionHint() === 'out') return;
  const yes = await signedIn(fetcher);
  setSessionHint(yes ? 'in' : 'out');
  if (yes) go('/schedules');
}
