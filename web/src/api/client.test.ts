import { describe, expect, it, vi } from 'vitest';
import { ACCESS_LOGIN, ACCOUNT_MISMATCH, ApiClient, EXPORT_TIMEOUT_MS, NO_ANSWER, REQUEST_TIMEOUT_MS, UNREADABLE_ANSWER, newIdempotencyKey } from './client';
import { classifyStatus } from './status';
import { ALARM, USER, error, fakeFetch } from './testing';

const participation = {
  alarmId: ALARM, userId: USER, optedIn: true, revision: '9007199254740993', snoozeMinutes: 5, dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES',
  allowRemoteDismiss: false, allowRemoteSnooze: true, dismissConsentEpoch: '3', snoozeConsentEpoch: '2',
};

describe('W6 every request has a deadline (release blocker, W9·W10 review)', () => {
  /** A server that never answers; the request ends only when its signal aborts. */
  const silent = (seen: string[]) => ((input: RequestInfo | URL, init?: RequestInit) => {
    seen.push(String(input));
    return new Promise<Response>((_resolve, reject) => {
      init?.signal?.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')));
    });
  }) as typeof fetch;

  it('no answer within 30 s: NO_ANSWER (same as a dropped connection; the same key may be sent again)', async () => {
    vi.useFakeTimers();
    try {
      const seen: string[] = [];
      const api = new ApiClient({ fetch: silent(seen) });
      const result = api.profile();
      await vi.advanceTimersByTimeAsync(REQUEST_TIMEOUT_MS - 1);
      let settled = false;
      void result.then(() => { settled = true; });
      await vi.advanceTimersByTimeAsync(0);
      expect(settled).toBe(false);
      await vi.advanceTimersByTimeAsync(1);
      expect(await result).toMatchObject({ ok: false, status: null, code: NO_ANSWER, kind: 'BACKOFF' });
      // The CSRF check too: no session found rather than waiting forever.
      const csrf = api.refreshCsrf();
      await vi.advanceTimersByTimeAsync(REQUEST_TIMEOUT_MS);
      expect(await csrf).toBe(false);
    } finally {
      vi.useRealTimers();
    }
  });

  it('the export file gets longer (2 minutes); an answer in time clears the deadline', async () => {
    vi.useFakeTimers();
    try {
      const api = new ApiClient({ fetch: silent([]) });
      const file = api.exportFile('job-1');
      await vi.advanceTimersByTimeAsync(REQUEST_TIMEOUT_MS + 1_000);
      let settled = false;
      void file.then(() => { settled = true; });
      await vi.advanceTimersByTimeAsync(0);
      expect(settled).toBe(false);
      await vi.advanceTimersByTimeAsync(EXPORT_TIMEOUT_MS);
      expect(await file).toMatchObject({ ok: false, code: NO_ANSWER });
      const { fetcher } = fakeFetch(() => ({ body: { csrfToken: 'c' } }));
      const fast = new ApiClient({ fetch: fetcher });
      expect(await fast.refreshCsrf()).toBe(true);
      expect(vi.getTimerCount()).toBe(0); // no deadline left behind
    } finally {
      vi.useRealTimers();
    }
  });
});

describe('ApiClient', () => {
  it('sends the cookie session, the CSRF token from memory and the caller’s key on writes', async () => {
    const { fetcher, seen } = fakeFetch((r) => (r.path === '/sessions/csrf' ? { body: { csrfToken: 'csrf-1' } } : { body: participation }));
    const api = new ApiClient({ fetch: fetcher });
    const result = await api.revokeConsent(ALARM, { type: 'DISMISS' }, 'revoke-key-1');
    expect(result.ok && result.value.revision).toBe('9007199254740993'); // 64-bit values stay exact decimal strings
    expect(seen.map((r) => `${r.method} ${r.path}`)).toEqual(['GET /sessions/csrf', `POST /alarms/${ALARM}/consents/revoke`]);
    const post = seen[1];
    expect(post.headers).toMatchObject({ 'X-CSRF-Token': 'csrf-1', 'Idempotency-Key': 'revoke-key-1', 'Content-Type': 'application/json' });
    expect(post.credentials).toBe('same-origin');
    expect(post.body).toEqual({ type: 'DISMISS' });
    // Reads carry neither; the token is fetched once and kept in memory only.
    await api.profile();
    expect(seen[2].headers['X-CSRF-Token']).toBeUndefined();
    expect(seen[2].headers['Idempotency-Key']).toBeUndefined();
    await api.revokeConsent(ALARM, { type: 'SNOOZE' }, 'revoke-key-2');
    expect(seen.filter((r) => r.path === '/sessions/csrf')).toHaveLength(1);
    await expect(api.revokeConsent(ALARM, { type: 'SNOOZE' }, 'short')).rejects.toThrow();
    expect(newIdempotencyKey()).not.toBe(newIdempotencyKey());
  });

  it('signs in without CSRF and keeps the token it gets', async () => {
    const session = { userId: USER, deviceId: 'web-1', csrfToken: 'csrf-signin', sessionEpoch: '1', expiresAt: '2026-10-27T00:00:00Z' };
    const { fetcher, seen } = fakeFetch((r) => (r.path === '/sessions/web' ? { status: 201, body: session } : { body: participation }));
    const api = new ApiClient({ fetch: fetcher });
    expect((await api.signIn('id-token')).ok).toBe(true);
    expect(seen[0].headers['X-CSRF-Token']).toBeUndefined();
    await api.revokeConsent(ALARM, { type: 'BOTH' }, 'revoke-key-3');
    expect(seen.map((r) => r.path)).toEqual(['/sessions/web', `/alarms/${ALARM}/consents/revoke`]);
    expect(seen[1].headers['X-CSRF-Token']).toBe('csrf-signin');
  });

  it('repeats once with the same key after a CSRF refresh or a re-login', async () => {
    let csrf = 'stale';
    const { fetcher, seen } = fakeFetch((r) => {
      if (r.path === '/sessions/csrf') return { body: { csrfToken: (csrf = 'fresh') } };
      return r.headers['X-CSRF-Token'] === 'fresh' ? { body: participation } : { status: 403, body: error('CSRF_REQUIRED') };
    });
    const api = new ApiClient({ fetch: fetcher });
    (api as unknown as { csrfToken: string }).csrfToken = csrf;
    expect((await api.revokeConsent(ALARM, { type: 'DISMISS' }, 'revoke-key-4')).ok).toBe(true);
    expect(seen.filter((r) => r.method === 'POST').map((r) => [r.headers['X-CSRF-Token'], r.headers['Idempotency-Key']]))
      .toEqual([['stale', 'revoke-key-4'], ['fresh', 'revoke-key-4']]);

    let signedIn = false;
    const relogin = fakeFetch((r) => (r.path === '/sessions/csrf' ? { body: { csrfToken: 'c' } } : signedIn ? { body: participation } : { status: 401, body: error('SESSION_EXPIRED') }));
    const reauthed = new ApiClient({ fetch: relogin.fetcher, reauthenticate: async () => (signedIn = true) });
    expect((await reauthed.revokeConsent(ALARM, { type: 'DISMISS' }, 'revoke-key-5')).ok).toBe(true);
    expect(relogin.seen.filter((r) => r.method === 'POST').map((r) => r.headers['Idempotency-Key'])).toEqual(['revoke-key-5', 'revoke-key-5']);
    const noReauth = new ApiClient({ fetch: fakeFetch(() => ({ status: 401, body: error('SESSION_EXPIRED') })).fetcher });
    expect(await noReauth.profile()).toMatchObject({ ok: false, kind: 'REAUTH', code: 'SESSION_EXPIRED', status: 401 });
  });

  it('[Codex H1] names the account a write is for on the request and on every repeat; another account’s session is 409', async () => {
    // The browser's cookie becomes another account's after the page asked: the old CSRF token is refused, the renewed one is the
    // other account's — the repeat still names the first, and the server (faked) makes nothing.
    let who = 'ann';
    const { fetcher, seen } = fakeFetch((r) => {
      if (r.path === '/sessions/csrf') return { body: { csrfToken: `csrf-${who}` } };
      if (r.headers['X-CSRF-Token'] !== `csrf-${who}`) return { status: 403, body: error('CSRF_REQUIRED') };
      return r.headers['X-Expected-User'] === who ? { status: 201, body: participation } : { status: 409, body: error(ACCOUNT_MISMATCH) };
    });
    const api = new ApiClient({ fetch: fetcher });
    (api as unknown as { csrfToken: string }).csrfToken = 'csrf-ann';
    who = 'bob';
    const body = { scope: 'PERSONAL' as const, title: 'x', schedule: { localTime: '07:00', weekdays: 31, zoneId: 'Asia/Seoul', startDate: '2026-10-01' } };
    expect(await api.createAlarm(body, 'undo-key-1', { expectUser: 'ann' })).toMatchObject({ ok: false, status: 409, kind: 'REJECTED', code: ACCOUNT_MISMATCH });
    expect(seen.filter((r) => r.method === 'POST').map((r) => [r.headers['X-CSRF-Token'], r.headers['X-Expected-User'], r.headers['Idempotency-Key']]))
      .toEqual([['csrf-ann', 'ann', 'undo-key-1'], ['csrf-bob', 'ann', 'undo-key-1']]);
    // Without it the request is as before (no header).
    await api.createAlarm(body, 'new-key-1');
    expect(seen.at(-1)?.headers['X-Expected-User']).toBeUndefined();
  });

  it('after a re-login fetches the new session’s CSRF token before repeating (review alt2 5)', async () => {
    // The server: the old session expired; after the re-login only the new session's token is accepted.
    let session = 'old';
    const { fetcher, seen } = fakeFetch((r) => {
      if (r.path === '/sessions/csrf') return { body: { csrfToken: `csrf-${session}` } };
      if (session === 'old') return { status: 401, body: error('SESSION_EXPIRED') };
      return r.headers['X-CSRF-Token'] === 'csrf-new' ? { body: participation } : { status: 403, body: error('CSRF_REQUIRED') };
    });
    const api = new ApiClient({ fetch: fetcher, reauthenticate: async () => { session = 'new'; return true; } });
    expect(await api.revokeConsent(ALARM, { type: 'DISMISS' }, 'revoke-key-7')).toMatchObject({ ok: true });
    const posts = seen.filter((r) => r.method === 'POST');
    expect(posts.map((r) => r.headers['Idempotency-Key'])).toEqual(['revoke-key-7', 'revoke-key-7']);
    expect(posts.at(-1)?.headers['X-CSRF-Token']).toBe('csrf-new');
  });

  it('sets participation with PUT, the whole body, CSRF and the key; a 409 brings the server’s participation (W4, D6)', async () => {
    const body = { optedIn: false, snoozeMinutes: 5, dismissScope: 'SELF_DEVICES' as const, snoozeScope: 'SELF_DEVICES' as const,
      allowRemoteDismiss: false, allowRemoteSnooze: false, baseRevision: '9007199254740993' };
    let conflict = false;
    const { fetcher, seen } = fakeFetch((r) => {
      if (r.path === '/sessions/csrf') return { body: { csrfToken: 'csrf-1' } };
      if (conflict) return { status: 409, body: { ...error('REVISION_CONFLICT'), currentRevision: '14', participation: { ...participation, revision: '14' } } };
      return { body: { ...participation, optedIn: false, allowRemoteSnooze: false } };
    });
    const api = new ApiClient({ fetch: fetcher });
    const ok = await api.setParticipation(ALARM, body, 'part-key-1');
    expect(ok.ok && ok.value.optedIn).toBe(false);
    const put = seen[1];
    expect(`${put.method} ${put.path}`).toBe(`PUT /alarms/${ALARM}/participation`);
    expect(put.body).toEqual(body);
    expect(put.headers).toMatchObject({ 'X-CSRF-Token': 'csrf-1', 'Idempotency-Key': 'part-key-1' });
    conflict = true;
    const stale = await api.setParticipation(ALARM, body, 'part-key-2');
    expect(stale.ok).toBe(false);
    if (!stale.ok) {
      expect(stale.kind).toBe('REJECTED');
      expect(stale.error?.participation?.revision).toBe('14');
    }
  });

  it('reads every failure with the shared rule', async () => {
    const cases: [number, string][] = [[400, 'REJECTED'], [401, 'REAUTH'], [403, 'TERMINAL'], [404, 'TERMINAL'], [408, 'BACKOFF'], [409, 'REJECTED'],
      [410, 'TERMINAL'], [422, 'REJECTED'], [429, 'BACKOFF'], [500, 'BACKOFF'], [503, 'BACKOFF']];
    for (const [status, kind] of cases) {
      const api = new ApiClient({ fetch: fakeFetch(() => ({ status, body: { ...error(`C${status}`), currentRevision: '7' }, headers: { 'Retry-After': '30' } })).fetcher });
      const result = await api.groups();
      expect(result, String(status)).toMatchObject({ ok: false, status, kind, code: `C${status}`, retryAfterMs: 30_000 });
      expect(!result.ok && result.error?.currentRevision).toBe('7');
      expect(classifyStatus(status)).toBe(kind);
    }
    const proxy = new ApiClient({ fetch: fakeFetch(() => ({ status: 502, body: '<html>bad gateway</html>' })).fetcher });
    expect(await proxy.groups()).toMatchObject({ ok: false, kind: 'BACKOFF', code: 'HTTP_502' });
    const offline = new ApiClient({ fetch: fakeFetch(() => 'offline').fetcher });
    expect(await offline.groups()).toMatchObject({ ok: false, status: null, kind: 'BACKOFF', code: NO_ANSWER });
    const wrongType = new ApiClient({ fetch: fakeFetch(() => ({ body: { groups: 'nope', groupLimit: 10 } })).fetcher });
    expect(await wrongType.groups()).toMatchObject({ ok: false, status: null, kind: 'BACKOFF', code: UNREADABLE_ANSWER });
    const decimalAsNumber = new ApiClient({ fetch: fakeFetch(() => ({ body: { ...participation, revision: 13 } })).fetcher });
    expect(await decimalAsNumber.revokeConsent(ALARM, { type: 'BOTH' }, 'revoke-key-6')).toMatchObject({ ok: false, code: UNREADABLE_ANSWER });
  });

  it('tolerates new fields, reports a replayed receipt and handles 204', async () => {
    const { fetcher, seen } = fakeFetch((r) => r.method === 'DELETE' ? { status: 204 } : r.path === '/sessions/csrf' ? { body: { csrfToken: 'c' } }
      : { body: { groups: [], groupLimit: 10, futureField: 1 }, headers: { 'Idempotency-Replayed': 'true' } });
    const api = new ApiClient({ fetch: fetcher });
    const groups = await api.groups();
    expect(groups.ok && groups.replayed).toBe(true);
    expect(groups.ok && 'futureField' in groups.value).toBe(false);
    expect(await api.leaveGroup('g-1', 'leave-key-1', { archive: true })).toMatchObject({ ok: true, status: 204 });
    expect(seen.at(-1)).toMatchObject({ method: 'DELETE', path: '/groups/g-1/members/me', query: { archive: 'true' } });
  });

  it('W5: a rights 401 (REAUTH_REQUIRED, REAUTH_STALE) is answered by a recent sign-in, never by signing in again', async () => {
    let relogins = 0;
    const { fetcher, seen } = fakeFetch((r) => (r.path === '/sessions/csrf' ? { body: { csrfToken: 'c' } }
      : r.path === '/sessions/reauth' ? { status: 401, body: error('REAUTH_STALE') } : { status: 401, body: error('REAUTH_REQUIRED') }));
    const api = new ApiClient({ fetch: fetcher, reauthenticate: async () => { relogins++; return true; } });
    expect(await api.requestExport('export-key-1')).toMatchObject({ ok: false, status: 401, kind: 'REAUTH', code: 'REAUTH_REQUIRED' });
    expect(await api.reauth('id-token')).toMatchObject({ ok: false, status: 401, code: 'REAUTH_STALE' });
    expect(await api.requestDeletion({ confirm: true }, 'delete-key-1')).toMatchObject({ ok: false, code: 'REAUTH_REQUIRED' });
    expect(relogins).toBe(0);
    expect(seen.filter((r) => r.method === 'POST').map((r) => r.path)).toEqual(['/account/export', '/sessions/reauth', '/account/deletion']);
  });

  it('W5: resync (G12) is a POST with CSRF and the key, no body, 204', async () => {
    const { fetcher, seen } = fakeFetch((r) => (r.path === '/sessions/csrf' ? { body: { csrfToken: 'c' } } : { status: 204 }));
    const api = new ApiClient({ fetch: fetcher });
    expect(await api.resyncDevice('d-1', 'resync-key-1')).toMatchObject({ ok: true, status: 204 });
    expect(seen.at(-1)).toMatchObject({ method: 'POST', path: '/devices/d-1/resync', body: undefined });
    expect(seen.at(-1)!.headers).toMatchObject({ 'X-CSRF-Token': 'c', 'Idempotency-Key': 'resync-key-1' });
  });

  it('W5: the export file is saved as the server sent it (200); 202 is the job status', async () => {
    const file = '{\n  "exportVersion": 1,\n  "profile": {"displayName": "지민"}\n}';
    let ready = false;
    const { fetcher, seen } = fakeFetch(() => (ready ? { body: file }
      : { status: 202, body: { jobId: 'j-1', status: 'PENDING', requestedAt: '2026-10-20T00:00:00Z', steps: [] } }));
    const api = new ApiClient({ fetch: fetcher });
    expect(await api.exportFile('j-1')).toMatchObject({ ok: true, status: 202, value: { ready: false, job: { status: 'PENDING' } } });
    ready = true;
    expect(await api.exportFile('j-1')).toEqual({ ok: true, status: 200, replayed: false, value: { ready: true, json: file } });
    expect(seen.map((r) => `${r.method} ${r.path}`)).toEqual(['GET /account/export/j-1', 'GET /account/export/j-1']);
  });

  it('W5: deletion status carries the one-time status token, and a 401/404 there is the answer', async () => {
    let relogins = 0;
    const { fetcher, seen } = fakeFetch((r) => (r.headers['X-Deletion-Token'] === 'st-1'
      ? { body: { jobId: 'j-9', status: 'PENDING', requestedAt: '2026-10-20T00:00:00Z', steps: ['REVOKED'] } } : { status: 404, body: error('NOT_FOUND') }));
    const api = new ApiClient({ fetch: fetcher, reauthenticate: async () => { relogins++; return true; } });
    expect(await api.deletionStatus('j-9', 'st-1')).toMatchObject({ ok: true, value: { steps: ['REVOKED'] } });
    expect(await api.deletionStatus('j-9', 'wrong')).toMatchObject({ ok: false, status: 404 });
    expect(seen.map((r) => r.path)).toEqual(['/account/deletion/j-9', '/account/deletion/j-9']);
    expect(relogins).toBe(0);
  });

  it('W5 review L2: /sessions/reauth answered 401 UNAUTHENTICATED (the session ended) goes to the session re-login; REAUTH_STALE does not', async () => {
    let relogins = 0;
    let code = 'UNAUTHENTICATED';
    const { fetcher, seen } = fakeFetch((r) => (r.path === '/sessions/csrf' ? { body: { csrfToken: 'c' } }
      : relogins > 0 && code === 'UNAUTHENTICATED' ? { body: { validUntil: '2026-10-20T00:10:00Z' } } : { status: 401, body: error(code) }));
    const api = new ApiClient({ fetch: fetcher, reauthenticate: async () => { relogins++; return true; } });
    expect(await api.reauth('id-token')).toMatchObject({ ok: true });
    expect(relogins).toBe(1);
    expect(seen.filter((r) => r.path === '/sessions/reauth')).toHaveLength(2);
    code = 'REAUTH_STALE';
    expect(await api.reauth('id-token')).toMatchObject({ ok: false, code: 'REAUTH_STALE' });
    expect(relogins).toBe(1);
  });

  it('web sign-up: enroll without CSRF (no session yet); its 401 is the answer, never a re-login (Kotlin LarmuApi.enroll)', async () => {
    let relogins = 0;
    const { fetcher, seen } = fakeFetch((r) => (r.path === '/account/enroll' ? { status: 401, body: error('INVALID_ID_TOKEN') } : { body: { csrfToken: 'c' } }));
    const api = new ApiClient({ fetch: fetcher, reauthenticate: async () => { relogins++; return true; } });
    const body = { idToken: 't', termsVersion: 'draft-2026-10', privacyVersion: 'draft-2026-10',
      displayName: '지민', uiLanguage: 'ko', formatLocale: 'ko-KR', displayZoneId: 'Asia/Seoul', hourCycle: 'H23' as const };
    expect(await api.enroll(body)).toMatchObject({ ok: false, status: 401, code: 'INVALID_ID_TOKEN' });
    expect(seen.map((r) => `${r.method} ${r.path}`)).toEqual(['POST /account/enroll']);
    expect(seen[0].body).toEqual(body);
    expect(seen[0].headers['X-CSRF-Token']).toBeUndefined();
    expect(relogins).toBe(0);
  });

  it('a 401 hands its body to the re-login hook (S1-d: SESSION_REVOKED with a reason is not signed in again by the session)', async () => {
    const bodies: unknown[] = [];
    const { fetcher } = fakeFetch(() => ({ status: 401, body: { ...error('SESSION_REVOKED'), reason: 'REPLACED_BY_NEW_WEB_SESSION' } }));
    const api = new ApiClient({ fetch: fetcher, reauthenticate: async (e) => { bodies.push(e); return false; } });
    await api.profile();
    expect(bodies).toEqual([expect.objectContaining({ code: 'SESSION_REVOKED', reason: 'REPLACED_BY_NEW_WEB_SESSION' })]);
  });

  it('S1-d: /sessions/reauth answered 401 SESSION_REVOKED (the session was replaced) goes to the session hook too', async () => {
    const bodies: unknown[] = [];
    const { fetcher } = fakeFetch((r) => (r.path === '/sessions/csrf' ? { body: { csrfToken: 'c' } }
      : { status: 401, body: { ...error('SESSION_REVOKED'), reason: 'REPLACED_BY_NEW_WEB_SESSION' } }));
    const api = new ApiClient({ fetch: fetcher, reauthenticate: async (e) => { bodies.push(e); return false; } });
    await api.reauth('id-token');
    expect(bodies).toHaveLength(1);
  });
});

describe('Access login redirect (web v2 step 6)', () => {
  it('a redirect instead of an answer is ACCESS_LOGIN (no answer: the same key repeats later), told to the page once per request', async () => {
    const told = vi.fn();
    const inits: (RequestInit | undefined)[] = [];
    const api = new ApiClient({
      onAccessLogin: told,
      fetch: (async (_input: RequestInfo | URL, init?: RequestInit) => {
        inits.push(init);
        return { type: 'opaqueredirect', status: 0, ok: false, headers: new Headers(), text: async () => '' } as unknown as Response;
      }) as typeof fetch,
    });
    const r = await api.groups();
    expect(r).toMatchObject({ ok: false, status: null, kind: 'BACKOFF', code: ACCESS_LOGIN });
    expect(inits[0]?.redirect).toBe('manual');
    expect(told).toHaveBeenCalledTimes(1);
  });
});

describe('Access login redirect when checking the session (step 6 review)', () => {
  it('refreshCsrf asks without following redirects; Access’s redirect is told to the page (not just “no session”)', async () => {
    const told = vi.fn();
    const inits: (RequestInit | undefined)[] = [];
    const api = new ApiClient({
      onAccessLogin: told,
      fetch: (async (_input: RequestInfo | URL, init?: RequestInit) => {
        inits.push(init);
        return { type: 'opaqueredirect', status: 0, ok: false, headers: new Headers(), text: async () => '' } as unknown as Response;
      }) as typeof fetch,
    });
    expect(await api.refreshCsrf()).toBe(false);
    expect(inits[0]?.redirect).toBe('manual');
    expect(told).toHaveBeenCalledTimes(1);
  });
});

describe('the session\'s order on requests (Codex H2, 4th round)', () => {
  it('a 401 reaches the re-login hook with what the session clock said as its request went out — after a CSRF token it had to fetch first', async () => {
    let turn = 5;
    const sents: number[] = [];
    let signedIn = false;
    const { fetcher, seen } = fakeFetch((r) => {
      if (r.path === '/sessions/csrf') { turn = 7; return { body: { csrfToken: 'c' } }; } // something asked the cookie meanwhile
      return signedIn ? { body: participation } : { status: 401, body: error('UNAUTHENTICATED') };
    });
    const api = new ApiClient({ fetch: fetcher, sessionClock: () => turn, reauthenticate: async (_error, sent) => { sents.push(sent); turn = 9; signedIn = true; return true; } });
    expect((await api.revokeConsent(ALARM, { type: 'DISMISS' }, 'clock-key-1')).ok).toBe(true);
    expect(sents, 'read when the write itself went out, not before its token was fetched').toEqual([7]);
    expect(seen.filter((r) => r.method === 'POST')).toHaveLength(2);
    // A read: no token to fetch. Its repeat is a request of its own (told 401 again, it is not signed in again a second time).
    signedIn = false;
    turn = 11;
    const again: number[] = [];
    const reads = new ApiClient({ fetch: fetcher, sessionClock: () => turn, reauthenticate: async (_error, sent) => { again.push(sent); turn = 12; return true; } });
    expect(await reads.profile()).toMatchObject({ ok: false, status: 401 });
    expect(again).toEqual([11]);
  });

  it('without a session clock the hook is told 0, and works as before', async () => {
    const sents: number[] = [];
    const { fetcher } = fakeFetch(() => ({ status: 401, body: error('UNAUTHENTICATED') }));
    const api = new ApiClient({ fetch: fetcher, reauthenticate: async (_error, sent) => { sents.push(sent); return false; } });
    await api.profile();
    expect(sents).toEqual([0]);
  });

  it('csrfAnswer: the token kept and `in`; the API\'s own 401 with its body (why); nothing that tells otherwise — csrfSession is its word', async () => {
    let answer: Parameters<typeof fakeFetch>[0] = () => ({ body: { csrfToken: 'c-1' } });
    const { fetcher } = fakeFetch((r) => answer(r));
    const api = new ApiClient({ fetch: fetcher });
    expect(await api.csrfAnswer()).toEqual({ session: 'in' });
    expect((api as unknown as { csrfToken: string }).csrfToken).toBe('c-1');
    answer = () => ({ status: 401, body: { ...error('SESSION_REVOKED'), reason: 'DEVICE_REMOVED' } });
    expect(await api.csrfAnswer()).toEqual({ session: 'out', error: expect.objectContaining({ code: 'SESSION_REVOKED', reason: 'DEVICE_REMOVED' }) });
    expect(await api.csrfSession()).toBe('out');
    for (const other of [() => ({ status: 401, body: '<html>who?</html>' }), () => ({ status: 503, body: error('UNAVAILABLE') }), () => 'offline' as const,
      () => ({ body: { nothing: true } })]) {
      answer = other;
      expect(await api.csrfAnswer()).toEqual({ session: 'unknown' });
      expect(await api.csrfSession()).toBe('unknown');
    }
  });
});
