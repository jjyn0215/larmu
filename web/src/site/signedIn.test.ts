// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest';
import { OUT_TRUSTED_MS, sessionHint, setSessionHint, SESSION_HINT_KEY } from '../session/sessionHint';
import { PROFILE, probeSession, signedIn, startLanding } from './signedIn';
import '../test/dom';

/*
 * Step 2 review 1: only a real profile answer moves a visitor from the landing to their schedules. Cloudflare Access sends a
 * signed-out visitor to its sign-in page (a redirect to a 200 HTML page), a proxy may answer 200 HTML: neither is a session.
 */
const answer = (body: string, init: { status?: number; type?: string; redirected?: boolean; contentType?: string } = {}) => ({
  status: init.status ?? 200, ok: (init.status ?? 200) < 300, type: init.type ?? 'basic', redirected: init.redirected ?? false,
  headers: new Headers({ 'content-type': init.contentType ?? 'application/json; charset=utf-8' }),
  json: () => Promise.resolve(JSON.parse(body)),
}) as unknown as Response;

/** The landing's storage listeners of each test stop after it (a later test's storage event must not reach them). */
const stops: (() => void)[] = [];
const land = async (...args: Parameters<typeof startLanding>) => {
  const stop = await startLanding(...args);
  stops.push(stop);
  return stop;
};

afterEach(() => { vi.useRealTimers(); document.documentElement.removeAttribute('data-site'); stops.splice(0).forEach((stop) => stop()); });

describe('signedIn', () => {
  it('asks with the cookie, never from a cache, without following redirects', async () => {
    const fetcher = vi.fn().mockResolvedValue(answer('{"userId":"u-1"}'));
    expect(await signedIn(fetcher)).toBe(true);
    expect(fetcher).toHaveBeenCalledWith(PROFILE, expect.objectContaining({ credentials: 'same-origin', cache: 'no-store', redirect: 'manual' }));
  });

  it.each([
    ['an HTML page with 200 (Access sign-in, a proxy)', answer('{"userId":"u-1"}', { contentType: 'text/html; charset=utf-8' })],
    ['a redirect not followed (Access)', answer('', { status: 0, type: 'opaqueredirect' })],
    ['a redirect followed elsewhere', answer('{"userId":"u-1"}', { redirected: true })],
    ['JSON without a user', answer('{"code":"x"}')],
    ['a user that is not a string', answer('{"userId":7}')],
    ['401', answer('{"code":"UNAUTHENTICATED"}', { status: 401 })],
    ['502', answer('', { status: 502, contentType: 'text/plain' })],
  ])('%s: stays', async (_name, response) => {
    expect(await signedIn(vi.fn().mockResolvedValue(response))).toBe(false);
  });

  it('no network, or no answer within its time: stays', async () => {
    expect(await signedIn(vi.fn().mockRejectedValue(new TypeError('offline')))).toBe(false);
    vi.useFakeTimers();
    const hanging = vi.fn((_url: string, init: RequestInit) => new Promise<Response>((_resolve, reject) => {
      init.signal!.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')));
    }));
    const result = signedIn(hanging as unknown as typeof fetch, 5_000);
    await vi.advanceTimersByTimeAsync(5_000);
    expect(await result).toBe(false);
  });
});

describe('startLanding', () => {
  it('the landing goes to the schedules when signed in, and only then', async () => {
    document.documentElement.dataset.site = 'landing';
    const go = vi.fn();
    await land(document, vi.fn().mockResolvedValue(answer('{"userId":"u-1"}')), go);
    expect(go).toHaveBeenCalledWith('/schedules');
    go.mockClear();
    await land(document, vi.fn().mockResolvedValue(answer('<html>', { contentType: 'text/html' })), go);
    expect(go).not.toHaveBeenCalled();
  });

  it('[web-check bug 10] a browser known to be signed out is not asked again (that answer was a 401 every visit)', async () => {
    localStorage.clear();
    document.documentElement.dataset.site = 'landing';
    const go = vi.fn();
    const out = vi.fn().mockResolvedValue(new Response('{"code":"UNAUTHENTICATED"}', { status: 401, headers: { 'content-type': 'application/json' } }));
    await land(document, out, go);
    expect(out).toHaveBeenCalledTimes(1);
    await land(document, out, go);
    expect(out, 'learned once: signed out').toHaveBeenCalledTimes(1);
    localStorage.setItem('larmu.session', 'in'); // signed in since (the app wrote it)
    const yes = vi.fn().mockResolvedValue(answer('{"userId":"u-1"}'));
    await land(document, yes, go);
    expect(go).toHaveBeenCalledWith('/schedules');
    localStorage.clear();
  });

  it('a policy page never asks', async () => {
    document.documentElement.dataset.site = 'privacy';
    const fetcher = vi.fn();
    await land(document, fetcher, vi.fn());
    expect(fetcher).not.toHaveBeenCalled();
  });

  it('[Codex H2] an answer that says nothing (no network, a proxy, no answer in time) leaves the hint: the next visit asks again', async () => {
    localStorage.clear();
    document.documentElement.dataset.site = 'landing';
    const go = vi.fn();
    for (const fetcher of [vi.fn().mockRejectedValue(new TypeError('offline')), vi.fn().mockResolvedValue(answer('', { status: 502, contentType: 'text/plain' })),
      vi.fn().mockResolvedValue(answer('<html>', { status: 401, contentType: 'text/html' }))]) {
      await land(document, fetcher, go);
      expect(fetcher).toHaveBeenCalledTimes(1);
      expect(sessionHint()).toBeNull();
    }
    setSessionHint('in');
    await land(document, vi.fn().mockRejectedValue(new TypeError('offline')), go);
    expect(sessionHint(), 'a signed-in browser offline for a moment is not called signed out').toBe('in');
    expect(go).not.toHaveBeenCalled();
  });

  it('[Codex H2] a late 401 does not undo a sign-in another tab made after the probe went out', async () => {
    localStorage.clear();
    document.documentElement.dataset.site = 'landing';
    let reply!: (r: Response) => void;
    const fetcher = vi.fn(() => new Promise<Response>((resolve) => { reply = resolve; }));
    const landing = land(document, fetcher as unknown as typeof fetch, vi.fn());
    await vi.waitFor(() => expect(fetcher).toHaveBeenCalled());
    setSessionHint('in');
    reply(new Response('{"code":"UNAUTHENTICATED","messageKey":"x","requestId":"r"}', { status: 401, headers: { 'content-type': 'application/json' } }));
    await landing;
    expect(sessionHint()).toBe('in');
  });

  it('the landing stays (signed out, known so, or no answer): its Google button may show — once; signed in: never', async () => {
    document.documentElement.dataset.site = 'landing';
    for (const [name, reply, hint, stays] of [
      ['signed out', answer('{"code":"UNAUTHENTICATED"}', { status: 401 }), null, true],
      ['no answer that tells', answer('<html>', { contentType: 'text/html' }), null, true],
      ['known signed out (not asked)', answer('{"userId":"u-1"}'), 'out', true],
      ['signed in', answer('{"userId":"u-1"}'), null, false],
    ] as const) {
      localStorage.clear();
      if (hint) setSessionHint(hint);
      const onStay = vi.fn();
      const go = vi.fn();
      await land(document, vi.fn().mockResolvedValue(reply), go, window, onStay);
      expect(onStay, name).toHaveBeenCalledTimes(stays ? 1 : 0);
      expect(go, name).toHaveBeenCalledTimes(stays ? 0 : 1);
    }
  });

  it('[Codex H2] known signed out, the landing still hears another tab sign in (storage event) and goes on', async () => {
    localStorage.clear();
    setSessionHint('out');
    document.documentElement.dataset.site = 'landing';
    const go = vi.fn();
    const fetcher = vi.fn().mockResolvedValue(answer('{"userId":"u-1"}'));
    await land(document, fetcher, go);
    expect(fetcher, 'known signed out: not asked').not.toHaveBeenCalled();
    window.dispatchEvent(new StorageEvent('storage', { key: 'larmu.lang', newValue: 'en' }));
    window.dispatchEvent(new StorageEvent('storage', { key: SESSION_HINT_KEY, newValue: 'out:1' }));
    expect(fetcher).not.toHaveBeenCalled();
    setSessionHint('in');
    window.dispatchEvent(new StorageEvent('storage', { key: SESSION_HINT_KEY, newValue: localStorage.getItem(SESSION_HINT_KEY) }));
    await vi.waitFor(() => expect(go).toHaveBeenCalledWith('/schedules'));
    expect(fetcher).toHaveBeenCalledTimes(1);
  });

  it.each([['the older 401 first'], ['the newer answer first']])(
    '[Codex H2] another tab signs in while the landing is still asking: asked again at once, only the latest answer counts (%s)', async (order) => {
      localStorage.clear();
      document.documentElement.dataset.site = 'landing';
      const go = vi.fn();
      const replies: ((r: Response) => void)[] = [];
      const fetcher = vi.fn(() => new Promise<Response>((resolve) => { replies.push(resolve); }));
      const landing = land(document, fetcher as unknown as typeof fetch, go);
      await vi.waitFor(() => expect(fetcher).toHaveBeenCalledTimes(1));
      setSessionHint('in'); // another tab signed in; its `in` reaches this one as a storage event
      window.dispatchEvent(new StorageEvent('storage', { key: SESSION_HINT_KEY, newValue: localStorage.getItem(SESSION_HINT_KEY) }));
      await vi.waitFor(() => expect(fetcher).toHaveBeenCalledTimes(2));
      const late401 = () => replies[0](new Response('{"code":"UNAUTHENTICATED","messageKey":"x","requestId":"r"}',
        { status: 401, headers: { 'content-type': 'application/json' } }));
      if (order === 'the older 401 first') late401();
      replies[1](answer('{"userId":"u-1"}'));
      await vi.waitFor(() => expect(go).toHaveBeenCalledWith('/schedules'));
      late401();
      await landing;
      await new Promise((r) => setTimeout(r, 0));
      expect(go).toHaveBeenCalledTimes(1);
      expect(sessionHint()).toBe('in');
    });

  it('[Codex H2] a “signed out” older than a day is asked about once more', async () => {
    localStorage.clear();
    setSessionHint('out', Date.now() - OUT_TRUSTED_MS - 1);
    document.documentElement.dataset.site = 'landing';
    const go = vi.fn();
    await land(document, vi.fn().mockResolvedValue(answer('{"userId":"u-1"}')), go);
    expect(go).toHaveBeenCalledWith('/schedules');
    expect(sessionHint()).toBe('in');
  });
});

describe('probeSession', () => {
  it('in only from the profile, out only from the API\'s own 401, unknown otherwise', async () => {
    expect(await probeSession(vi.fn().mockResolvedValue(answer('{"userId":"u-1"}')))).toBe('in');
    expect(await probeSession(vi.fn().mockResolvedValue(answer('{"code":"UNAUTHENTICATED"}', { status: 401 })))).toBe('out');
    expect(await probeSession(vi.fn().mockResolvedValue(answer('{}', { status: 401 })))).toBe('unknown');
    expect(await probeSession(vi.fn().mockResolvedValue(answer('<html>', { status: 401, contentType: 'text/html' })))).toBe('unknown');
    expect(await probeSession(vi.fn().mockResolvedValue(answer('', { status: 0, type: 'opaqueredirect' })))).toBe('unknown');
    expect(await probeSession(vi.fn().mockResolvedValue(answer('{"code":"x"}', { status: 503 })))).toBe('unknown');
    expect(await probeSession(vi.fn().mockRejectedValue(new TypeError('offline')))).toBe('unknown');
  });
});
