import { describe, expect, it, vi } from 'vitest';
import { ACCESS_LOGIN, ACCOUNT_MISMATCH, ApiClient, EXPORT_TIMEOUT_MS, NO_ANSWER, REQUEST_TIMEOUT_MS, UNREADABLE_ANSWER, UNSAID_401, newIdempotencyKey, type SessionPort } from './client';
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

/**
 * The page's session as the client sees it ([SessionPort]): the generation and token the test sets, what the client told it,
 * and what it answers — [over]: a 401 means the page says the session ended; [same]: a refused token is still that session's.
 */
function pageSession(o: { generation?: number; csrf?: string | null; over?: boolean; same?: boolean } = {}) {
  const at = { generation: o.generation ?? 1, csrf: o.csrf === undefined ? 'c' : o.csrf, over: o.over ?? true, same: o.same ?? false };
  const told = { unauthorized: [] as { code: string | undefined; reason?: string | null; generation: number }[], refused: [] as number[] };
  const session: SessionPort = {
    now: () => ({ generation: at.generation, csrf: at.csrf }),
    unauthorized: async (e, generation) => { told.unauthorized.push({ code: e?.code, reason: e?.reason, generation }); return at.over; },
    refused: async (generation) => { told.refused.push(generation); return at.same; },
  };
  return { at, told, session };
}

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

  it('on its own (no page session) repeats once with the same key after a CSRF refresh; a 401 is REAUTH and nothing is sent again', async () => {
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

    const expired = fakeFetch((r) => (r.path === '/sessions/csrf' ? { body: { csrfToken: 'c' } } : { status: 401, body: error('SESSION_EXPIRED') }));
    const noSession = new ApiClient({ fetch: expired.fetcher });
    expect(await noSession.revokeConsent(ALARM, { type: 'DISMISS' }, 'revoke-key-5')).toMatchObject({ ok: false, kind: 'REAUTH', code: 'SESSION_EXPIRED', status: 401 });
    expect(expired.seen.filter((r) => r.method === 'POST')).toHaveLength(1);
  });

  it('[5th round] a 401 is never followed by sending the request again: the session is told, with the generation the request went out in', async () => {
    const page = pageSession({ generation: 4, csrf: 't4' });
    let signedIn = false;
    const { fetcher, seen } = fakeFetch((r) => {
      if (r.method !== 'POST') return { body: participation };
      page.at.generation = 5; // the tab moves on to another session while the answer is on its way
      page.at.csrf = 't5';
      return signedIn ? { body: participation } : { status: 401, body: error('SESSION_EXPIRED') };
    });
    const api = new ApiClient({ fetch: fetcher, session: page.session });
    // The page says what became of the session (true): the failure needs no words of its own — REAUTH, as the pages read it.
    expect(await api.revokeConsent(ALARM, { type: 'DISMISS' }, 'revoke-key-6')).toMatchObject({ ok: false, status: 401, kind: 'REAUTH', code: 'SESSION_EXPIRED' });
    expect(page.told.unauthorized).toEqual([{ code: 'SESSION_EXPIRED', reason: undefined, generation: 4 }]);
    signedIn = true; // signed in again since: what was asked of the old session is still not done in the new one
    const posts = seen.filter((r) => r.method === 'POST');
    expect(posts.map((r) => [r.headers['Idempotency-Key'], r.headers['X-CSRF-Token']])).toEqual([['revoke-key-6', 't4']]);
    // Nothing said by the page (false: the cookie did not say the session is over): the failure is the caller's to show.
    signedIn = false;
    page.at.over = false;
    expect(await api.revokeConsent(ALARM, { type: 'DISMISS' }, 'revoke-key-6')).toMatchObject({ ok: false, status: 401, kind: UNSAID_401, code: 'SESSION_EXPIRED' });
    expect(UNSAID_401).not.toBe('REAUTH');
    expect(seen.filter((r) => r.method === 'POST')).toHaveLength(2);
    // Reads too.
    const reads = fakeFetch(() => ({ status: 401, body: error('UNAUTHENTICATED') }));
    expect(await new ApiClient({ fetch: reads.fetcher, session: page.session }).profile()).toMatchObject({ ok: false, status: 401 });
    expect(reads.seen).toHaveLength(1);
  });

  it('[5th round] a refused CSRF token: once more only while the session is still the one the write went out in — another session\'s token is never fetched for it', async () => {
    const page = pageSession({ generation: 2, csrf: 't-a', same: false });
    const { fetcher, seen } = fakeFetch((r) => (r.headers['X-CSRF-Token'] === 't-b' ? { body: participation } : { status: 403, body: error('CSRF_REQUIRED') }));
    const api = new ApiClient({ fetch: fetcher, session: page.session });
    // The cookie's session is another one now (the server refuses this one's token), and the session says so: not sent again.
    expect(await api.revokeConsent(ALARM, { type: 'DISMISS' }, 'revoke-key-7')).toMatchObject({ ok: false, status: 403, kind: 'TERMINAL', code: 'CSRF_REQUIRED' });
    expect(page.told.refused).toEqual([2]);
    expect(seen.map((r) => `${r.method} ${r.path}`), 'no token fetched by the client itself').toEqual([`POST /alarms/${ALARM}/consents/revoke`]);
    // Still that session: once more, the same key, with the token the session has for it by then — and only once.
    page.at.same = true;
    expect(await api.revokeConsent(ALARM, { type: 'DISMISS' }, 'revoke-key-8')).toMatchObject({ ok: false, status: 403 });
    expect(seen.slice(1).map((r) => [r.headers['Idempotency-Key'], r.headers['X-CSRF-Token']])).toEqual([['revoke-key-8', 't-a'], ['revoke-key-8', 't-a']]);
    expect(page.told.refused).toEqual([2, 2]);
  });

  it('[5th round] with a page session the token is that session\'s: read with the generation as each write goes out, never the sign-in answer\'s', async () => {
    const page = pageSession({ generation: 1, csrf: 't1' });
    const signedIn = { userId: USER, deviceId: 'web-1', csrfToken: 'csrf-signin', sessionEpoch: '1', expiresAt: '2026-10-27T00:00:00Z' };
    const { fetcher, seen } = fakeFetch((r) => (r.path === '/sessions/web' ? { status: 201, body: signedIn } : { body: participation }));
    const api = new ApiClient({ fetch: fetcher, session: page.session });
    await api.revokeConsent(ALARM, { type: 'DISMISS' }, 'revoke-key-9');
    // A sign-in made here: until the session has asked the cookie whose it is, a write still carries the old session's token
    // (the server refuses it) — never the new session's under the old account's page.
    expect((await api.signIn('id-token')).ok).toBe(true);
    await api.revokeConsent(ALARM, { type: 'SNOOZE' }, 'revoke-key-10');
    page.at.generation = 2;
    page.at.csrf = 't2';
    await api.revokeConsent(ALARM, { type: 'BOTH' }, 'revoke-key-11');
    page.at.csrf = null; // no session: no token
    await api.revokeConsent(ALARM, { type: 'BOTH' }, 'revoke-key-12');
    expect(seen.filter((r) => r.path.endsWith('/consents/revoke')).map((r) => r.headers['X-CSRF-Token'])).toEqual(['t1', 't1', 't2', undefined]);
    expect(seen.some((r) => r.path === '/sessions/csrf')).toBe(false);
  });

  it('[Codex H1] names the account a write is for on the request and on its repeat; another account’s session is 409 (a client on its own)', async () => {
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
    expect(await api.deleteGroup('g-1', 'delete-key-1')).toMatchObject({ ok: true, status: 204 });
    expect(seen.at(-1)).toMatchObject({ method: 'DELETE', path: '/groups/g-1', headers: { 'Idempotency-Key': 'delete-key-1' } });
  });

  it('W5: a rights 401 (REAUTH_REQUIRED, REAUTH_STALE) is answered by a recent sign-in, never news of the session', async () => {
    const page = pageSession();
    const { fetcher, seen } = fakeFetch((r) => (r.path === '/sessions/reauth' ? { status: 401, body: error('REAUTH_STALE') } : { status: 401, body: error('REAUTH_REQUIRED') }));
    const api = new ApiClient({ fetch: fetcher, session: page.session });
    expect(await api.requestExport('export-key-1')).toMatchObject({ ok: false, status: 401, kind: 'REAUTH', code: 'REAUTH_REQUIRED' });
    expect(await api.reauth('id-token')).toMatchObject({ ok: false, status: 401, code: 'REAUTH_STALE' });
    expect(await api.requestDeletion({ confirm: true }, 'delete-key-1')).toMatchObject({ ok: false, code: 'REAUTH_REQUIRED' });
    expect(page.told.unauthorized).toEqual([]);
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
    const page = pageSession();
    const { fetcher, seen } = fakeFetch((r) => (r.headers['X-Deletion-Token'] === 'st-1'
      ? { body: { jobId: 'j-9', status: 'PENDING', requestedAt: '2026-10-20T00:00:00Z', steps: ['REVOKED'] } } : { status: 404, body: error('NOT_FOUND') }));
    const api = new ApiClient({ fetch: fetcher, session: page.session });
    expect(await api.deletionStatus('j-9', 'st-1')).toMatchObject({ ok: true, value: { steps: ['REVOKED'] } });
    expect(await api.deletionStatus('j-9', 'wrong')).toMatchObject({ ok: false, status: 404 });
    expect(seen.map((r) => r.path)).toEqual(['/account/deletion/j-9', '/account/deletion/j-9']);
    expect(page.told.unauthorized).toEqual([]);
  });

  it('W5 review L2: /sessions/reauth answered 401 UNAUTHENTICATED (the session ended) goes to the session; REAUTH_STALE does not', async () => {
    const page = pageSession();
    let code = 'UNAUTHENTICATED';
    const { fetcher, seen } = fakeFetch(() => ({ status: 401, body: error(code) }));
    const api = new ApiClient({ fetch: fetcher, session: page.session });
    expect(await api.reauth('id-token')).toMatchObject({ ok: false, status: 401, code: 'UNAUTHENTICATED' });
    expect(page.told.unauthorized).toHaveLength(1);
    expect(seen.filter((r) => r.path === '/sessions/reauth'), 'not sent again').toHaveLength(1);
    code = 'REAUTH_STALE';
    expect(await api.reauth('id-token')).toMatchObject({ ok: false, code: 'REAUTH_STALE' });
    expect(page.told.unauthorized).toHaveLength(1);
  });

  it('web sign-up: enroll without CSRF (no session yet); its 401 is the answer, never news of a session (Kotlin LarmuApi.enroll)', async () => {
    const page = pageSession();
    const { fetcher, seen } = fakeFetch((r) => (r.path === '/account/enroll' ? { status: 401, body: error('INVALID_ID_TOKEN') } : { body: { csrfToken: 'c' } }));
    const api = new ApiClient({ fetch: fetcher, session: page.session });
    const body = { idToken: 't', termsVersion: 'draft-2026-10', privacyVersion: 'draft-2026-10',
      displayName: '지민', uiLanguage: 'ko', formatLocale: 'ko-KR', displayZoneId: 'Asia/Seoul', hourCycle: 'H23' as const };
    expect(await api.enroll(body)).toMatchObject({ ok: false, status: 401, code: 'INVALID_ID_TOKEN' });
    expect(seen.map((r) => `${r.method} ${r.path}`)).toEqual(['POST /account/enroll']);
    expect(seen[0].body).toEqual(body);
    expect(seen[0].headers['X-CSRF-Token']).toBeUndefined();
    expect(page.told.unauthorized).toEqual([]);
  });

  it('a 401 hands its body to the session (S1-d: SESSION_REVOKED with its reason)', async () => {
    const page = pageSession({ generation: 3 });
    const { fetcher } = fakeFetch(() => ({ status: 401, body: { ...error('SESSION_REVOKED'), reason: 'REPLACED_BY_NEW_WEB_SESSION' } }));
    const api = new ApiClient({ fetch: fetcher, session: page.session });
    await api.profile();
    expect(page.told.unauthorized).toEqual([{ code: 'SESSION_REVOKED', reason: 'REPLACED_BY_NEW_WEB_SESSION', generation: 3 }]);
  });

  it('S1-d: /sessions/reauth answered 401 SESSION_REVOKED (the session was replaced) goes to the session too', async () => {
    const page = pageSession();
    const { fetcher } = fakeFetch(() => ({ status: 401, body: { ...error('SESSION_REVOKED'), reason: 'REPLACED_BY_NEW_WEB_SESSION' } }));
    const api = new ApiClient({ fetch: fetcher, session: page.session });
    await api.reauth('id-token');
    expect(page.told.unauthorized).toHaveLength(1);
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

describe('asking the cookie (Codex H2, 4th round)', () => {
  it('csrfAnswer: `in` with the token, handed over and not kept; the API\'s own 401 with its body (why); nothing that tells otherwise — csrfSession is its word', async () => {
    let answer: Parameters<typeof fakeFetch>[0] = () => ({ body: { csrfToken: 'c-1' } });
    const { fetcher } = fakeFetch((r) => answer(r));
    const api = new ApiClient({ fetch: fetcher });
    expect(await api.csrfAnswer()).toEqual({ session: 'in', csrf: 'c-1' });
    expect((api as unknown as { csrfToken: string | null }).csrfToken, 'a late answer cannot put an older session\'s token over a newer one\'s').toBeNull();
    expect(await api.refreshCsrf(), 'a client on its own keeps the one it fetches').toBe(true);
    expect((api as unknown as { csrfToken: string | null }).csrfToken).toBe('c-1');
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

describe('web-qr: a browser’s QR sign-in', () => {
  const pairing = { pairingId: 'p-1', qrToken: 'Q'.repeat(43), pollSecret: 'poll-secret-0123456789abcdef', code: '37', expiresAt: '2026-12-09T00:02:00Z' };
  const port = (): SessionPort & { unauthorized: ReturnType<typeof vi.fn> } => ({
    now: () => ({ generation: 1, csrf: null }), unauthorized: vi.fn(async () => true), refused: async () => false,
  });

  it('no session: no CSRF token fetched or sent; the poll secret as `Authorization: Pairing`; a 401 is the answer, not news of a session', async () => {
    const { fetcher, seen } = fakeFetch((r) => {
      if (r.path === '/pairings/web') return { status: 201, body: pairing };
      if (r.path === '/pairings/p-1') return { status: 401, body: error('PAIRING_UNAUTHORIZED') };
      if (r.path === '/pairings/p-1/complete') return { status: 201, body: { userId: USER, deviceId: 'd-1', csrfToken: 'c-1', sessionEpoch: '1', expiresAt: '2026-12-16T00:00:00Z' } };
      return { status: 204 };
    });
    const session = port();
    const api = new ApiClient({ fetch: fetcher, session });
    expect(await api.createPairing('Chrome (Windows)')).toMatchObject({ ok: true, value: pairing });
    expect(await api.pairingStatus('p-1', pairing.pollSecret, 'PENDING', 20)).toMatchObject({ ok: false, status: 401, code: 'PAIRING_UNAUTHORIZED' });
    expect(session.unauthorized).not.toHaveBeenCalled();
    expect(await api.completePairing('p-1', pairing.pollSecret)).toMatchObject({ ok: true, value: { csrfToken: 'c-1' } });
    expect(await api.cancelPairing('p-1', pairing.pollSecret)).toMatchObject({ ok: true });
    expect(seen.map((r) => `${r.method} ${r.path}`)).toEqual(['POST /pairings/web', 'GET /pairings/p-1', 'POST /pairings/p-1/complete', 'POST /pairings/p-1/cancel']);
    expect(seen[0].body).toEqual({ deviceName: 'Chrome (Windows)' });
    expect(seen[1].query).toEqual({ wait: '20', seen: 'PENDING' });
    for (const r of seen) expect(r.headers['X-CSRF-Token']).toBeUndefined();
    for (const r of seen.slice(1)) expect(r.headers.Authorization).toBe(`Pairing ${pairing.pollSecret}`);
    // A client on its own does not ask for a token either.
    const alone = fakeFetch(() => ({ status: 201, body: pairing }));
    await new ApiClient({ fetch: alone.fetcher }).createPairing(null);
    expect(alone.seen.map((r) => r.path)).toEqual(['/pairings/web']);
    expect(alone.seen[0].body).toEqual({});
  });

  it('only its own writes skip the CSRF token and 401 handling: a signed-in phone’s preview and approve keep both (review L2)', async () => {
    const { fetcher, seen } = fakeFetch(() => ({ status: 401, body: error('UNAUTHENTICATED') }));
    const { told, session } = pageSession({ csrf: 'c-9' });
    const api = new ApiClient({ fetch: fetcher, session });
    const write = (path: string) => api.request('POST', path, { body: {}, schema: null });
    for (const path of ['/pairings/preview', '/pairings/approve', '/pairings/p-1/other', '/pairings/p-1/complete/x', '/pairings/web/x']) await write(path);
    expect(seen.map((r) => r.headers['X-CSRF-Token'])).toEqual(['c-9', 'c-9', 'c-9', 'c-9', 'c-9']);
    expect(told.unauthorized).toHaveLength(5); // a 401 there is news of the session
    seen.length = 0;
    told.unauthorized.length = 0;
    for (const path of ['/pairings/web', '/pairings/p-1/complete', '/pairings/p-1/cancel']) await write(path);
    expect(seen.map((r) => r.headers['X-CSRF-Token'])).toEqual([undefined, undefined, undefined]);
    expect(told.unauthorized).toHaveLength(0);
  });

  it('a long-poll waits longer than its wait, and is dropped when its signal aborts (NO_ANSWER)', async () => {
    vi.useFakeTimers();
    try {
      const fetcher = ((_input: RequestInfo | URL, init?: RequestInit) => new Promise<Response>((_resolve, reject) => {
        init?.signal?.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')));
      })) as typeof fetch;
      const api = new ApiClient({ fetch: fetcher });
      const drop = new AbortController();
      let settled = false;
      const poll = api.pairingStatus('p-1', 's'.repeat(43), 'PENDING', 25, drop.signal).then((r) => { settled = true; return r; });
      await vi.advanceTimersByTimeAsync(REQUEST_TIMEOUT_MS + 1_000);
      expect(settled).toBe(false); // 25 s of waiting + 10 s: more than the default 30 s
      drop.abort();
      expect(await poll).toMatchObject({ ok: false, status: null, code: NO_ANSWER });
    } finally {
      vi.useRealTimers();
    }
  });
});
