// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest';
import { PROFILE, signedIn, startLanding } from './signedIn';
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

afterEach(() => { vi.useRealTimers(); document.documentElement.removeAttribute('data-site'); });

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
    await startLanding(document, vi.fn().mockResolvedValue(answer('{"userId":"u-1"}')), go);
    expect(go).toHaveBeenCalledWith('/schedules');
    go.mockClear();
    await startLanding(document, vi.fn().mockResolvedValue(answer('<html>', { contentType: 'text/html' })), go);
    expect(go).not.toHaveBeenCalled();
  });

  it('[web-check bug 10] a browser known to be signed out is not asked again (that answer was a 401 every visit)', async () => {
    localStorage.clear();
    document.documentElement.dataset.site = 'landing';
    const go = vi.fn();
    const out = vi.fn().mockResolvedValue(new Response('{"code":"UNAUTHENTICATED"}', { status: 401, headers: { 'content-type': 'application/json' } }));
    await startLanding(document, out, go);
    expect(out).toHaveBeenCalledTimes(1);
    await startLanding(document, out, go);
    expect(out, 'learned once: signed out').toHaveBeenCalledTimes(1);
    localStorage.setItem('larmu.session', 'in'); // signed in since (the app wrote it)
    const yes = vi.fn().mockResolvedValue(answer('{"userId":"u-1"}'));
    await startLanding(document, yes, go);
    expect(go).toHaveBeenCalledWith('/schedules');
    localStorage.clear();
  });

  it('a policy page never asks', async () => {
    document.documentElement.dataset.site = 'privacy';
    const fetcher = vi.fn();
    await startLanding(document, fetcher, vi.fn());
    expect(fetcher).not.toHaveBeenCalled();
  });
});
