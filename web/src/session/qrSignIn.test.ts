import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiResult, WebSession } from '../api';
import { PAIRING_TTL_MS, QrSignIn, pairingLink, type QrApi, type QrView } from './qrSignIn';

/* web-qr: the browser's QR flow (desktop QrSignIn.kt's rules) against a scripted server, on fake timers. */

type Status = 'PENDING' | 'SCANNED' | 'APPROVED' | 'REJECTED';
const ok = <T>(value: T, status = 200): ApiResult<T> => ({ ok: true, value, status, replayed: false });
const fail = (status: number | null, code: string, retryAfterMs?: number): ApiResult<never> =>
  ({ ok: false, status, kind: 'BACKOFF', code, retryAfterMs });
const SESSION: WebSession = { userId: 'u-1', deviceId: 'd-1', csrfToken: 'c', sessionEpoch: '1', expiresAt: '2026-12-10T00:00:00Z' };

function server() {
  let made = 0;
  const log: string[] = [];
  const s = {
    log,
    state: 'PENDING' as Status,
    create: (): ApiResult<never> | null => null,
    complete: (): ApiResult<WebSession> => ok(SESSION, 201),
    /** Polls in flight: each resolves when the state moves, its wait passes or it is dropped. */
    api: undefined as unknown as QrApi,
    mocks: {
      createPairing: vi.fn(async (name?: string | null) => {
        log.push(`create ${name ?? ''}`);
        const refused = s.create();
        if (refused) return refused;
        made++;
        s.state = 'PENDING';
        return ok({ pairingId: `p-${made}`, qrToken: `${'T'.repeat(42)}${made}`, pollSecret: `secret-${made}-0123456789abcdef`, code: `3${made}`,
          expiresAt: '2026-12-09T00:02:00Z' }, 201);
      }),
      pairingStatus: vi.fn(async (id: string, secret: string, seen: string, wait: number, signal?: AbortSignal) => {
        log.push(`status ${id} ${seen} ${wait}`);
        expect(secret).toBe(`secret-${id.slice(2)}-0123456789abcdef`);
        if (s.state === seen && wait > 0) {
          await new Promise<void>((resolve) => {
            const timer = setTimeout(resolve, wait * 1000);
            signal?.addEventListener('abort', () => { clearTimeout(timer); resolve(); });
          });
        }
        if (signal?.aborted) return fail(null, 'NO_ANSWER');
        return ok({ status: s.state, expiresAt: '2026-12-09T00:02:00Z' });
      }),
      completePairing: vi.fn(async (id: string) => { log.push(`complete ${id}`); return s.complete(); }),
      cancelPairing: vi.fn(async (id: string, _secret: string, options?: { keepalive?: true }) => {
        log.push(`cancel ${id}${options?.keepalive ? ' keepalive' : ''}`);
        return ok(undefined, 204);
      }),
    },
  };
  s.api = s.mocks as unknown as QrApi;
  return s;
}

function flow(s: ReturnType<typeof server>, extra: Partial<ConstructorParameters<typeof QrSignIn>[0]> = {}) {
  const views: QrView[] = [];
  const onSession = vi.fn(async () => true);
  const signedIn = { now: false };
  const qr = new QrSignIn({ api: s.api, deviceName: () => 'Chrome (Windows)', onView: (v) => views.push(v), onSession, signedIn: () => signedIn.now, ...extra });
  return { qr, views, onSession, signedIn, last: () => views[views.length - 1] };
}

const tick = (ms: number) => vi.advanceTimersByTimeAsync(ms);

type Outage = 'offline' | '5xx' | '429';
const refusal = (kind: Outage) => (kind === 'offline' ? fail(null, 'NO_ANSWER') : kind === '5xx' ? fail(503, 'UNAVAILABLE') : fail(429, 'RATE_LIMITED', 30_000));

/**
 * The server out of reach or refusing while [down]: every status and create gets [kind]'s answer. Requests are counted, and one
 * sent inside the last refusal's wait (its Retry-After, or the 2 s every backoff starts from) is noted as early. Past 200 nothing
 * is answered any more: the flood the code before review H made (no wait in its loop) ends there, so that the test can say so.
 */
function outage(kind: Outage) {
  const s = server();
  const o = { s, down: false, sent: 0, early: [] as string[], notBefore: 0 };
  const status = s.mocks.pairingStatus.getMockImplementation()!;
  const create = s.mocks.createPairing.getMockImplementation()!;
  const gate = <T>(what: string, real: () => Promise<T>): Promise<T> => {
    o.sent++;
    if (o.sent > 200) return new Promise<T>(() => undefined);
    if (Date.now() < o.notBefore) o.early.push(`${what} ${o.notBefore - Date.now()} ms early`);
    if (!o.down) return real();
    s.log.push(`${what} refused`);
    o.notBefore = Date.now() + (kind === '429' ? 30_000 : 2_000);
    return Promise.resolve(refusal(kind) as T);
  };
  s.mocks.pairingStatus.mockImplementation((...a: Parameters<typeof status>) => gate('status', () => status(...a)));
  s.mocks.createPairing.mockImplementation((...a: Parameters<typeof create>) => gate('create', () => create(...a)));
  return o;
}

describe('QR sign-in (web-qr)', () => {
  beforeEach(() => { vi.useFakeTimers(); vi.setSystemTime(new Date('2026-12-09T00:00:00Z')); });
  afterEach(() => { vi.useRealTimers(); });

  it('shows the QR and its code, follows the phone (scanned, approved) and takes the session; nothing left to cancel', async () => {
    const s = server();
    const f = flow(s);
    f.qr.start();
    await tick(0);
    expect(s.log[0]).toBe('create Chrome (Windows)');
    expect(f.last()).toEqual({ kind: 'showing', link: pairingLink(`${'T'.repeat(42)}1`), code: '31', expiresAt: Date.now() + PAIRING_TTL_MS, scanned: false });
    expect(pairingLink('abc')).toBe('https://larmu.app/pair#abc');
    expect(s.log[1]).toBe('status p-1 PENDING 20'); // a long-poll, up to 20 s
    s.state = 'SCANNED';
    await tick(20_000);
    expect(f.last()).toMatchObject({ kind: 'showing', scanned: true });
    expect(s.log.at(-1)).toBe('status p-1 SCANNED 20'); // asked again at once, now for a change from SCANNED
    s.state = 'APPROVED';
    await tick(20_000);
    expect(f.onSession).toHaveBeenCalledWith(SESSION);
    expect(f.views.map((v) => v.kind).slice(-2)).toEqual(['signingIn', 'done']);
    f.qr.stop();
    await tick(0);
    expect(s.log.filter((l) => l.startsWith('cancel'))).toEqual([]);
    expect(s.log.filter((l) => l.startsWith('complete'))).toEqual(['complete p-1']);
  });

  it('answers that change nothing are 2 s apart', async () => {
    const s = server();
    const f = flow(s, { waitSeconds: 0 });
    f.qr.start();
    await tick(0);
    await tick(5_900);
    expect(s.log.filter((l) => l.startsWith('status')).length).toBe(3); // at 0, 2 and 4 s
    f.qr.stop();
  });

  it('hidden: the waiting poll is dropped and nothing is asked; shown again: the same QR while it has time', async () => {
    const s = server();
    const f = flow(s);
    f.qr.start();
    await tick(1_000);
    const poll = s.mocks.pairingStatus.mock.calls[0][4] as AbortSignal;
    f.qr.setVisible(false);
    expect(poll.aborted).toBe(true);
    const asked = s.log.length;
    await tick(60_000);
    expect(s.log.length).toBe(asked);
    f.qr.setVisible(true);
    await tick(0);
    expect(s.log.slice(asked)).toEqual(['status p-1 PENDING 20']); // 61 s in: 49 s left before the renewal, same pairing
    f.qr.stop();
  });

  it('shown again after its time: a new QR (the old one replaced after one more look)', async () => {
    const s = server();
    const f = flow(s);
    f.qr.start();
    await tick(1_000);
    f.qr.setVisible(false);
    await tick(PAIRING_TTL_MS);
    f.qr.setVisible(true);
    await tick(0);
    expect(s.log.filter((l) => /^(create|cancel)/.test(l))).toEqual(['create Chrome (Windows)', 'cancel p-1 keepalive', 'create Chrome (Windows)']);
    expect(f.last()).toMatchObject({ kind: 'showing', code: '32' });
    f.qr.stop();
  });

  it('a QR nobody scanned gives way 10 s before its end; after three it rests until asked', async () => {
    const s = server();
    const f = flow(s);
    f.qr.start();
    await tick(0);
    await tick(110_000); // the first one's renewal
    expect(s.log.filter((l) => /^(create|cancel)/.test(l))).toEqual(['create Chrome (Windows)', 'cancel p-1 keepalive', 'create Chrome (Windows)']);
    await tick(2 * 110_000);
    expect(f.last()).toEqual({ kind: 'paused' });
    expect(s.mocks.createPairing).toHaveBeenCalledTimes(3);
    await tick(10 * 60_000);
    expect(s.mocks.createPairing).toHaveBeenCalledTimes(3); // a forgotten page makes no more
    f.qr.renew();
    await tick(0);
    expect(s.mocks.createPairing).toHaveBeenCalledTimes(4);
    expect(f.last()).toMatchObject({ kind: 'showing', code: '34' });
    f.qr.stop();
  });

  it('a scanned QR is never cancelled under the phone: it holds to its end', async () => {
    const s = server();
    const f = flow(s);
    f.qr.start();
    await tick(0);
    s.state = 'SCANNED';
    await tick(20_000);
    await tick(100_000); // past the renewal point
    expect(s.log.filter((l) => l.startsWith('cancel'))).toEqual([]);
    expect(s.mocks.createPairing).toHaveBeenCalledTimes(1);
    f.qr.stop();
  });

  it('refused, mismatched or used: a new QR', async () => {
    const s = server();
    const f = flow(s);
    f.qr.start();
    await tick(0);
    s.state = 'REJECTED';
    await tick(20_000);
    expect(s.mocks.createPairing).toHaveBeenCalledTimes(2);
    expect(f.last()).toMatchObject({ kind: 'showing', code: '32' });
    f.qr.stop();
  });

  it('no pairing could be made: waiting, then again after the server’s Retry-After', async () => {
    const s = server();
    let refusals = 1;
    s.create = () => (refusals-- > 0 ? fail(429, 'RATE_LIMITED', 30_000) : null);
    const f = flow(s);
    f.qr.start();
    await tick(0);
    expect(f.last()).toEqual({ kind: 'waiting' });
    await tick(29_000);
    expect(s.mocks.createPairing).toHaveBeenCalledTimes(1);
    await tick(1_000);
    expect(s.mocks.createPairing).toHaveBeenCalledTimes(2);
    expect(f.last()).toMatchObject({ kind: 'showing' });
    f.qr.stop();
  });

  it('an approval is kept while the completion gets no answer; a 410 gives a new QR', async () => {
    const s = server();
    const answers: ApiResult<WebSession>[] = [fail(null, 'NO_ANSWER'), fail(503, 'UNAVAILABLE'), ok(SESSION, 201)];
    s.complete = () => answers.shift()!;
    const f = flow(s);
    f.qr.start();
    await tick(0);
    s.state = 'APPROVED';
    await tick(20_000);
    await tick(10_000);
    expect(s.log.filter((l) => l.startsWith('complete'))).toEqual(['complete p-1', 'complete p-1', 'complete p-1']);
    expect(f.onSession).toHaveBeenCalledTimes(1);

    const t = server();
    t.complete = () => fail(410, 'PAIRING_EXPIRED');
    const g = flow(t);
    g.qr.start();
    await tick(0);
    t.state = 'APPROVED';
    await tick(20_000);
    expect(t.mocks.createPairing).toHaveBeenCalledTimes(2);
    expect(g.onSession).not.toHaveBeenCalled();
    g.qr.stop();
  });

  it('a backoff is not skipped by switching tabs: only its time, the pairing’s expiry or a stop ends it (review L1)', async () => {
    // The status poll: 429 with Retry-After 30 s, the tab hidden and shown again meanwhile.
    const s = server();
    s.mocks.pairingStatus.mockImplementationOnce(async (id: string, _secret: string, seen: string, wait: number) => {
      s.log.push(`status ${id} ${seen} ${wait}`);
      return fail(429, 'RATE_LIMITED', 30_000);
    });
    const f = flow(s);
    f.qr.start();
    await tick(0);
    expect(s.log).toEqual(['create Chrome (Windows)', 'status p-1 PENDING 20']);
    f.qr.setVisible(false);
    await tick(1_000);
    f.qr.setVisible(true);
    await tick(28_000);
    expect(s.log).toHaveLength(2); // nothing asked inside the 30 s
    await tick(1_000);
    expect(s.log.slice(2)).toEqual(['status p-1 PENDING 20']);
    f.qr.stop();

    // No pairing could be made (429, 30 s): the tab switched meanwhile does not make one sooner.
    const c = server();
    let refusals = 1;
    c.create = () => (refusals-- > 0 ? fail(429, 'RATE_LIMITED', 30_000) : null);
    const h = flow(c);
    h.qr.start();
    await tick(0);
    h.qr.setVisible(false);
    h.qr.setVisible(true);
    await tick(29_000);
    expect(c.mocks.createPairing).toHaveBeenCalledTimes(1);
    await tick(1_000);
    expect(c.mocks.createPairing).toHaveBeenCalledTimes(2);
    h.qr.stop();

    // The completion: 429 with Retry-After 20 s; hidden, the completion is not asked again sooner either.
    const t = server();
    const answers: ApiResult<WebSession>[] = [fail(429, 'RATE_LIMITED', 20_000), ok(SESSION, 201)];
    t.complete = () => answers.shift()!;
    const g = flow(t);
    g.qr.start();
    await tick(0);
    t.state = 'APPROVED';
    await tick(20_000);
    expect(t.log.filter((l) => l.startsWith('complete'))).toEqual(['complete p-1']);
    g.qr.setVisible(false);
    await tick(5_000);
    g.qr.setVisible(true);
    await tick(14_000);
    expect(t.log.filter((l) => l.startsWith('complete'))).toEqual(['complete p-1']);
    await tick(1_000);
    expect(t.log.filter((l) => l.startsWith('complete'))).toEqual(['complete p-1', 'complete p-1']);
    expect(g.onSession).toHaveBeenCalledTimes(1);
  });

  it('a completion backing off past the pairing’s end: closed at its end without asking again; a stop ends the wait', async () => {
    const s = server();
    s.complete = () => fail(429, 'RATE_LIMITED', 5 * 60_000);
    const f = flow(s);
    f.qr.start();
    await tick(0);
    await tick(100_000); // 100 s of its 120 s gone before the approval is seen
    s.state = 'APPROVED';
    await tick(10_000);
    expect(s.log.filter((l) => l.startsWith('complete'))).toEqual(['complete p-1']);
    s.state = 'PENDING';
    await tick(11_000); // its end: closed, no second completion
    expect(s.log.filter((l) => l.startsWith('complete'))).toEqual(['complete p-1']);
    // Nor a new QR inside the 429's Retry-After (asked at 110 s, 5 min): the expiry ended the pairing, not the wait (review H).
    expect(s.mocks.createPairing).toHaveBeenCalledTimes(1);
    expect(f.last()).toEqual({ kind: 'waiting' });
    await tick(410_000 - 121_000 - 1);
    expect(s.mocks.createPairing).toHaveBeenCalledTimes(1);
    await tick(1);
    expect(s.mocks.createPairing).toHaveBeenCalledTimes(2);
    expect(f.last()).toMatchObject({ kind: 'showing', code: '32' });
    f.qr.stop();

    const t = server();
    t.complete = () => fail(503, 'UNAVAILABLE', 60_000);
    const g = flow(t);
    g.qr.start();
    await tick(0);
    t.state = 'APPROVED';
    await tick(20_000);
    g.qr.stop();
    await tick(0);
    const asked = t.log.length;
    await tick(5 * 60_000);
    expect(t.log.length).toBe(asked);
    expect(t.log.filter((l) => l.startsWith('complete'))).toEqual(['complete p-1']);
  });

  describe.each<Outage>(['offline', '5xx', '429'])('the server %s as the pairing runs out (review H)', (kind) => {
    it('backing off at its end: closed there, not asked about again; the next one only after the rest of the wait', async () => {
      const o = outage(kind);
      const f = flow(o.s);
      f.qr.start();
      await tick(0);
      o.down = true; // from the first long-poll's answer (20 s) on
      await tick(PAIRING_TTL_MS);
      expect(o.sent).toBeLessThan(12); // was: no wait once its end was reached — the same request again and again, the page stuck
      expect(f.last()).toEqual({ kind: 'waiting' }); // not the QR that ran out
      const atEnd = o.sent;
      await tick(10 * 60_000);
      expect(o.sent - atEnd).toBeLessThanOrEqual(11); // a new pairing tried once a minute at most (the backoff's top)
      expect(o.s.log.slice(atEnd).every((l) => l === 'create refused')).toBe(true); // the old one is never asked about again
      expect(o.early).toEqual([]); // every wait kept: the backoff and the Retry-After across the expiry included
      o.down = false;
      await tick(60_000);
      expect(f.last()).toMatchObject({ kind: 'showing', code: '32' });
      f.qr.stop();
    });

    it('the tab shown again after its end: one more look, closed, and the next one only after that answer’s wait', async () => {
      const o = outage(kind);
      const f = flow(o.s);
      f.qr.start();
      await tick(1_000);
      f.qr.setVisible(false); // the long-poll dropped
      o.down = true;
      await tick(PAIRING_TTL_MS + 30_000);
      expect(o.sent).toBe(2); // the create and the dropped poll: nothing while hidden
      f.qr.setVisible(true);
      await tick(0);
      expect(o.sent).toBe(3); // was: the one look again and again with no wait (the page stuck)
      expect(o.s.log.at(-1)).toBe('status refused');
      expect(f.last()).toEqual({ kind: 'waiting' });
      const wait = kind === '429' ? 30_000 : 2_000;
      await tick(wait - 1);
      expect(o.sent).toBe(3);
      await tick(1);
      expect(o.s.log.at(-1)).toBe('create refused');
      await tick(10 * 60_000);
      expect(o.sent).toBeLessThan(20); // the backoff doubling from 2 s to a minute: some fourteen in 10 minutes
      expect(o.early).toEqual([]);
      o.down = false;
      await tick(60_000);
      expect(f.last()).toMatchObject({ kind: 'showing', code: '32' });
      f.qr.stop();
    });
  });

  it('a backstop on every path: whatever the rules say, four requests at once at most, then one a second (review H)', async () => {
    // A server whose answer changes each time (a change is asked about again at once).
    const s = server();
    let flip = false;
    s.mocks.pairingStatus.mockImplementation(async (id: string, _secret: string, seen: string, wait: number) => {
      s.log.push(`status ${id} ${seen} ${wait}`);
      if (s.log.length > 200) return new Promise<never>(() => undefined);
      flip = !flip;
      return ok({ status: flip ? 'SCANNED' : 'PENDING', expiresAt: '2026-12-09T00:02:00Z' });
    });
    const f = flow(s);
    f.qr.start();
    await tick(0);
    expect(s.log).toHaveLength(4); // the create and three looks at once
    await tick(10_000);
    expect(s.log).toHaveLength(14); // then one a second
    f.qr.stop();

    // No waits of its own at all (none between answers, no backoff) and a server that is always 503 without a Retry-After.
    const t = server();
    t.mocks.createPairing.mockImplementation(async () => {
      t.log.push('create');
      return t.log.length > 200 ? new Promise<never>(() => undefined) : fail(503, 'UNAVAILABLE');
    });
    const g = flow(t, { retryAfterMs: 0, maxBackoffMs: 0 });
    g.qr.start();
    await tick(0);
    expect(t.mocks.createPairing).toHaveBeenCalledTimes(4);
    await tick(10_000);
    expect(t.mocks.createPairing).toHaveBeenCalledTimes(14);
    g.qr.stop();
  });

  it('one sign-in at a time: the completion is held from before it is asked until its session is taken; another under way is waited for (review L3)', async () => {
    const s = server();
    const held: string[] = [];
    let other = true; // a Google press under way
    s.complete = () => { held.push(`complete while ${f.claims.at(-1)?.released ? 'released' : 'held'}`); return ok(SESSION, 201); };
    const f = {
      claims: [] as { released: boolean }[],
      ...flow(s, {
        claim: () => {
          if (other) return null;
          const c = { released: false };
          f.claims.push(c);
          return () => { c.released = true; };
        },
      }),
    };
    f.onSession.mockImplementation(async () => { held.push(`session while ${f.claims.at(-1)!.released ? 'released' : 'held'}`); return true; });
    f.qr.start();
    await tick(0);
    s.state = 'APPROVED';
    await tick(20_000);
    await tick(10_000);
    expect(s.mocks.completePairing).not.toHaveBeenCalled(); // the press is still under way
    expect(f.last()).toMatchObject({ kind: 'showing' });
    other = false; // it failed (closed, refused): this approval goes on
    await tick(2_000);
    expect(held).toEqual(['complete while held', 'session while held']);
    expect(f.claims).toEqual([{ released: true }]);
    expect(f.last()).toEqual({ kind: 'done' });

    // The press signed in meanwhile: the approval is cancelled, never completed.
    const t = server();
    const g = flow(t, { claim: () => null });
    g.qr.start();
    await tick(0);
    t.state = 'APPROVED';
    await tick(20_000);
    g.signedIn.now = true;
    await tick(2_000);
    expect(t.mocks.completePairing).not.toHaveBeenCalled();
    expect(t.log.at(-1)).toBe('cancel p-1 keepalive');
    expect(g.last()).toEqual({ kind: 'done' });

    // A completion that fails still releases it.
    const u = server();
    u.complete = () => fail(410, 'PAIRING_EXPIRED');
    const released: boolean[] = [];
    const h = flow(u, { claim: () => { released.push(false); const i = released.length - 1; return () => { released[i] = true; }; } });
    h.qr.start();
    await tick(0);
    u.state = 'APPROVED';
    await tick(20_000);
    expect(released).toEqual([true]);
    expect(u.mocks.createPairing).toHaveBeenCalledTimes(2);
    h.qr.stop();
  });

  it('signed in another way meanwhile: the approval is cancelled, not used', async () => {
    const s = server();
    const f = flow(s);
    f.qr.start();
    await tick(0);
    f.signedIn.now = true;
    s.state = 'APPROVED';
    await tick(20_000);
    expect(s.mocks.completePairing).not.toHaveBeenCalled();
    expect(s.log.at(-1)).toBe('cancel p-1 keepalive');
    expect(f.last()).toEqual({ kind: 'done' });
  });

  it('stopped (the page leaves): the unused pairing is cancelled, even as the tab closes; nothing more is shown or asked', async () => {
    const s = server();
    const f = flow(s);
    f.qr.start();
    await tick(1_000);
    const shown = f.views.length;
    f.qr.stop();
    await tick(60_000);
    expect(s.log.filter((l) => l.startsWith('cancel'))).toEqual(['cancel p-1 keepalive']);
    expect(f.views.length).toBe(shown);
    expect(s.mocks.createPairing).toHaveBeenCalledTimes(1);
  });

  it('stopped while the first pairing was being made: that one is cancelled as it arrives (stopped before: none is made)', async () => {
    const s = server();
    const create = s.mocks.createPairing.getMockImplementation()!;
    s.mocks.createPairing.mockImplementation(async (name?: string | null) => { await new Promise((r) => setTimeout(r, 500)); return create(name); });
    const f = flow(s);
    f.qr.start();
    await tick(100);
    f.qr.stop();
    await tick(1_000);
    expect(s.log).toEqual(['create Chrome (Windows)', 'cancel p-1 keepalive']);
    expect(f.views).toEqual([{ kind: 'starting' }]);

    const t = server();
    const g = flow(t);
    g.qr.start();
    g.qr.stop();
    await tick(1_000);
    expect(t.log).toEqual([]);
  });
});
