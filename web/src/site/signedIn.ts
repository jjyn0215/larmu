import { knownSignedOut, learnSessionHint, parseSessionHint, SESSION_HINT_KEY } from '../session/sessionHint';

/** The profile of the signed-in account (cookie session); 401 when signed out. */
export const PROFILE = '/api/v1/account/profile';

/**
 * Whether this browser has a session: `in` only from the API's own profile answer — 200, JSON, with a string `userId`, not
 * redirected, never from a cache; `out` only from the API's own 401 (JSON with a code). Anything else says nothing about the
 * session (Codex H2): behind Cloudflare Access a signed-out visitor's request is redirected to Access's sign-in page (200 HTML),
 * a proxy may answer 200 HTML or 502, the network may be gone, or no answer comes within [timeoutMs] — `unknown`.
 */
export async function probeSession(fetcher: typeof fetch, timeoutMs = 5_000): Promise<'in' | 'out' | 'unknown'> {
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), timeoutMs);
  try {
    const r = await fetcher(PROFILE, {
      credentials: 'same-origin', cache: 'no-store', redirect: 'manual', headers: { Accept: 'application/json' }, signal: abort.signal,
    });
    if (r.type === 'opaqueredirect' || r.redirected || (r.status !== 200 && r.status !== 401)) return 'unknown';
    if (!(r.headers.get('content-type') ?? '').toLowerCase().startsWith('application/json')) return 'unknown';
    const body: unknown = await r.json();
    if (!body || typeof body !== 'object') return 'unknown';
    if (r.status === 401) return typeof (body as { code?: unknown }).code === 'string' ? 'out' : 'unknown';
    return typeof (body as { userId?: unknown }).userId === 'string' ? 'in' : 'unknown';
  } catch {
    return 'unknown';
  } finally {
    clearTimeout(timer);
  }
}

/** Whether this browser has a session (only a real profile answer says yes). */
export async function signedIn(fetcher: typeof fetch, timeoutMs = 5_000): Promise<boolean> {
  return (await probeSession(fetcher, timeoutMs)) === 'in';
}

/**
 * The landing (and only the landing) sends someone signed in on to their schedules; it stays otherwise. A browser known to be
 * signed out (`sessionHint`, web-check bug 10; trusted for a day) is not asked about: that answer was a 401 on every visit — the
 * only place the hint is read (Codex H2: a stale one just keeps the landing where it is; the app asks the cookie itself). What
 * the answer says is kept — but a late “no session” does not undo a sign-in made meanwhile, and an answer that says nothing
 * (no network, a proxy) changes nothing. Another tab signing in while the landing is open (its `in` reaches this one as a storage
 * event) is asked about at once, also while an earlier question is out: only the latest question's answer counts. Returns what
 * stops listening. [onStay]: once, when the first check leaves the landing where it is (signed out, known so, or no answer) —
 * its Google button then shows (user decision 2026-12-09: a signed-in visitor goes to the app instead, as before).
 */
export async function startLanding(doc: Document, fetcher: typeof fetch, go: (path: string) => void,
  win: Pick<Window, 'addEventListener' | 'removeEventListener'> = window, onStay?: () => void): Promise<() => void> {
  if (doc.documentElement.dataset.site !== 'landing') return () => {};
  let latest = 0;
  let gone = false;
  const ask = async () => {
    if (gone) return;
    const mine = ++latest;
    const askedAt = Date.now();
    const answer = await probeSession(fetcher);
    if (gone || mine !== latest || answer === 'unknown') return;
    if (learnSessionHint(answer, askedAt) === 'in' && answer === 'in') { gone = true; go('/schedules'); }
  };
  const onStorage = (e: StorageEvent) => {
    if (e.key === SESSION_HINT_KEY && parseSessionHint(e.newValue)?.hint === 'in') void ask();
  };
  win.addEventListener('storage', onStorage);
  const stop = () => win.removeEventListener('storage', onStorage);
  if (!knownSignedOut()) await ask();
  if (!gone) onStay?.();
  return stop;
}
