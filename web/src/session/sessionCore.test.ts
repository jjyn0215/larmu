// @vitest-environment jsdom
import { describe, expect, it } from 'vitest';
import type { ApiErrorBody, ApiResult, Profile } from '../api';
import { profile as profileOf, OTHER_USER, USER_ID } from '../test/backend';
import '../test/dom';
import { askCookie, SessionCore, type SessionAnswer, type SessionChange } from './sessionCore';
import { sessionHint, sessionHintRecord, setSessionHint } from './sessionHint';

/*
 * The session's one order (Codex H2, 4th round): the state is what the newest question to the cookie was told, whatever order
 * the answers come in; an end is newest when it is made; “no session” never stands against a sign-in learned after its question.
 */
const A = profileOf(USER_ID, '지민') as Profile;
const B = profileOf(OTHER_USER, '태오') as Profile;
/** A session of [profile]'s account; [csrf]: which one (the server's token for it). */
const IN = (profile: Profile, csrf = `csrf-${profile.userId}`): SessionAnswer => ({ session: 'in', profile, csrf });
const OUT: SessionAnswer = { session: 'out', error: { code: 'UNAUTHENTICATED', messageKey: 'error.UNAUTHENTICATED', requestId: 'r' } as ApiErrorBody };
const UNKNOWN: SessionAnswer = { session: 'unknown' };
const tick = () => new Promise((r) => setTimeout(r, 0));

/** A cookie whose answers the test gives, one per question, in any order. */
function cookie() {
  const questions: ((answer: SessionAnswer) => void)[] = [];
  let clock = 1_000;
  const changes: SessionChange[] = [];
  const core = new SessionCore(() => new Promise<SessionAnswer>((resolve) => { questions.push(resolve); }), () => clock);
  core.listen((change) => { changes.push(change); });
  const answer = async (n: number, said: SessionAnswer) => { questions[n](said); await tick(); };
  return { core, questions, changes, answer, at: (ms: number) => { clock = ms; } };
}

describe('SessionCore: one question, one order', () => {
  it('starts checking; the first answer decides: a session → signed in, none or nothing that tells → signed out', async () => {
    for (const [said, status] of [[IN(A), 'signedIn'], [OUT, 'signedOut'], [UNKNOWN, 'signedOut']] as const) {
      localStorage.clear();
      const c = cookie();
      expect(c.core.state.status).toBe('checking');
      const asked = c.core.ask();
      await c.answer(0, said);
      expect((await asked).status).toBe(status);
      expect(c.core.said).toBe(said);
    }
  });

  it('asked again while a question is out: only the newest answer is applied — in either order', async () => {
    for (const lateFirst of [true, false]) {
      localStorage.clear();
      const c = cookie();
      const first = c.core.ask();
      const second = c.core.ask();
      if (lateFirst) await c.answer(0, OUT); // the older question's “no session”: old news
      expect(c.core.state.status).toBe('checking');
      await c.answer(1, IN(A));
      expect(c.core.state).toEqual({ status: 'signedIn', profile: A });
      if (!lateFirst) await c.answer(0, OUT);
      expect(c.core.state).toEqual({ status: 'signedIn', profile: A });
      // Whoever asked is told what the newest question was told.
      expect(await first).toEqual({ status: 'signedIn', profile: A });
      expect(await second).toEqual({ status: 'signedIn', profile: A });
      expect(c.changes).toHaveLength(1);
      expect(sessionHint(), 'a dropped answer writes nothing').toBe('in');
    }
  });

  it('account A answered late, after a newer question said account B: B stays', async () => {
    const c = cookie();
    void c.core.ask();
    void c.core.ask();
    await c.answer(1, IN(B));
    await c.answer(0, IN(A));
    expect(c.core.state).toEqual({ status: 'signedIn', profile: B });
  });

  it('signed in and told “no session” or nothing: the state stays for the page to end (why, in a dialog); the listener is told', async () => {
    const c = cookie();
    void c.core.ask();
    await c.answer(0, IN(A));
    void c.core.ask();
    await c.answer(1, OUT);
    expect(c.core.state.status).toBe('signedIn');
    expect(c.changes.at(-1)).toMatchObject({ answer: OUT, before: { status: 'signedIn' } });
    void c.core.ask();
    await c.answer(2, UNKNOWN);
    expect(c.core.state.status).toBe('signedIn');
  });

  it('the same account again: the same state object (pages keep what they made of the profile); another profile: a new one', async () => {
    const c = cookie();
    void c.core.ask();
    await c.answer(0, IN(A));
    const before = c.core.state;
    void c.core.ask();
    await c.answer(1, IN({ ...A }));
    expect(c.core.state).toBe(before);
    void c.core.ask();
    await c.answer(2, IN({ ...A, displayName: '지민 김' }));
    expect(c.core.state).not.toBe(before);
  });

  it('a read that throws is “nothing that tells”', async () => {
    const core = new SessionCore(() => Promise.reject(new Error('boom')));
    expect((await core.ask()).status).toBe('signedOut');
    expect(core.said).toEqual(UNKNOWN);
  });
});

describe('SessionCore: an end', () => {
  it('is the newest when made: an answer asked before it is dropped — and that question is asked again', async () => {
    const c = cookie();
    void c.core.ask();
    await c.answer(0, IN(A));
    const waiting = c.core.ask(); // e.g. another tab's sign-in was heard
    c.core.end({ told: true });
    expect(c.core.state.status).toBe('leaving');
    expect(c.core.said).toBeNull();
    expect(c.questions).toHaveLength(3); // asked again
    await c.answer(1, IN(A)); // the one asked before the end
    expect(c.core.state.status).toBe('leaving');
    await c.answer(2, OUT);
    expect((await waiting).status).toBe('leaving');
  });

  it('…and a sign-in found by the question asked again brings the page back', async () => {
    const c = cookie();
    void c.core.ask();
    await c.answer(0, IN(A));
    void c.core.ask();
    c.core.end({ told: true });
    await c.answer(2, IN(A));
    expect(c.core.state).toEqual({ status: 'signedIn', profile: A });
  });

  it('with nothing out asks nothing; writes `out` unless another tab ended it (which wrote it)', async () => {
    const c = cookie();
    void c.core.ask();
    await c.answer(0, IN(A));
    expect(sessionHint()).toBe('in');
    c.core.end({ told: true });
    expect(sessionHint()).toBe('in');
    expect(c.questions).toHaveLength(1);
    const d = cookie();
    void d.core.ask();
    await d.answer(0, IN(A));
    d.at(2_000);
    d.core.end();
    expect(sessionHint()).toBe('out');
    expect(d.questions).toHaveLength(1);
    expect(d.core.asking).toBe(false);
  });

  it('shown by a request sent before a sign-in elsewhere ([askedAt]): `in` stays, and the cookie is asked', async () => {
    const c = cookie();
    void c.core.ask();
    await c.answer(0, IN(A));
    setSessionHint('in', 1_500); // another tab signed in at 1500
    c.at(1_600);
    c.core.end({ askedAt: 1_400 }); // the sign-out here went out at 1400, its answer came now
    expect(sessionHint()).toBe('in');
    expect(c.core.asking).toBe(true);
    await c.answer(1, IN(A));
    expect(c.core.state.status).toBe('signedIn');
  });
});

describe('SessionCore: “no session” against a sign-in learned after the question went out', () => {
  it('asks the cookie again instead of deciding; the sign-in found: signed in', async () => {
    const c = cookie();
    const asked = c.core.ask(); // at 1000
    setSessionHint('in', 1_200); // another tab's sign-in, no event heard
    c.at(1_300);
    await c.answer(0, OUT);
    expect(c.core.state.status).toBe('checking');
    expect(c.questions).toHaveLength(2);
    await c.answer(1, IN(A));
    expect((await asked).status).toBe('signedIn');
    expect(sessionHint()).toBe('in');
  });

  it('nothing behind that `in`: signed out, `out` written — asked once more only', async () => {
    const c = cookie();
    void c.core.ask();
    setSessionHint('in', 1_200);
    c.at(1_300);
    await c.answer(0, OUT);
    await c.answer(1, OUT);
    expect(c.core.state.status).toBe('signedOut');
    expect(c.questions).toHaveLength(2);
    expect(sessionHintRecord()).toEqual({ hint: 'out', at: 1_300 });
  });

  it('an `in` the question already knew of is not news — also one dated ahead of this clock: no loop, and `out` replaces it', async () => {
    setSessionHint('in', 9_999_999);
    const c = cookie();
    void c.core.ask();
    await c.answer(0, OUT);
    expect(c.core.state.status).toBe('signedOut');
    expect(c.questions).toHaveLength(1);
    expect(sessionHintRecord()).toEqual({ hint: 'out', at: 1_000 });
    // Written while the question is out, still ahead of the clock: asked about once.
    const d = cookie();
    void d.core.ask();
    setSessionHint('in', 8_888_888);
    await d.answer(0, OUT);
    expect(sessionHintRecord(), 'kept until the cookie has been asked about it').toEqual({ hint: 'in', at: 8_888_888 });
    await d.answer(1, OUT);
    await tick();
    expect(d.questions).toHaveLength(2);
    expect(d.core.state.status).toBe('signedOut');
    expect(sessionHint()).toBe('out');
  });

  it('which `in` it is tells, not the clocks: one written since the question went out is news even dated before it', async () => {
    const c = cookie(); // asks at 1000
    void c.core.ask();
    setSessionHint('in', 400); // the other tab's clock read earlier
    await c.answer(0, OUT);
    expect(c.questions).toHaveLength(2);
    await c.answer(1, IN(A));
    expect(c.core.state.status).toBe('signedIn');
  });

  it('a session found is written as `in` only when that is news (every tab hears a new `in` and asks)', async () => {
    const c = cookie();
    void c.core.ask();
    await c.answer(0, IN(A));
    expect(sessionHintRecord()).toEqual({ hint: 'in', at: 1_000 });
    c.at(5_000);
    void c.core.ask();
    await c.answer(1, IN(A));
    expect(sessionHintRecord()).toEqual({ hint: 'in', at: 1_000 });
  });

  it('nothing that tells leaves the hint as it was', async () => {
    setSessionHint('in', 500);
    const c = cookie();
    void c.core.ask();
    await c.answer(0, UNKNOWN);
    expect(sessionHintRecord()).toEqual({ hint: 'in', at: 500 });
  });
});

describe('SessionCore.fresh: a sign that just arrived (a 401, a refused token, “revoked”) asks the cookie anew', () => {
  it('the question goes out after the call, and every sign that arrived before it goes shares it', async () => {
    const c = cookie();
    void c.core.ask();
    await c.answer(0, IN(A));
    const first = c.core.fresh(); // two requests are told 401…
    const second = c.core.fresh();
    expect(c.questions, 'not sent yet').toHaveLength(1);
    await tick();
    expect(c.questions, '…and share one question').toHaveLength(2);
    await c.answer(1, OUT);
    expect(await first).toBe(await second);
    expect(c.core.said).toBe(OUT);
  });

  it('[5th round] an answer from before the sign is never taken for news of it — answered just before: asked again', async () => {
    const c = cookie();
    void c.core.ask();
    await c.answer(0, IN(A));
    void c.core.ask(); // the tab was looked at: a session, a moment before it ran out…
    await c.answer(1, IN(A));
    const waiting = c.core.fresh(); // …and a request is told 401
    await tick();
    expect(c.questions, 'what was said before the 401 does not answer it').toHaveLength(3);
    await c.answer(2, OUT);
    await waiting;
    expect(c.core.said).toBe(OUT);
  });

  it('[5th round] a question already out when the sign arrives is not enough either: asked again, and that answer is the one followed', async () => {
    const c = cookie();
    void c.core.ask();
    await c.answer(0, IN(A));
    void c.core.ask(); // out…
    const waiting = c.core.fresh(); // …when the 401 arrives
    await tick();
    expect(c.questions).toHaveLength(3);
    await c.answer(1, IN(A)); // dropped: a newer question is out
    expect(c.core.asking).toBe(true);
    await c.answer(2, OUT);
    await waiting;
    expect(c.core.said).toBe(OUT);
  });

  it('a sign that arrives after the question went out asks once more', async () => {
    const c = cookie();
    void c.core.ask();
    await c.answer(0, IN(A));
    void c.core.fresh();
    await tick();
    void c.core.fresh();
    await tick();
    expect(c.questions).toHaveLength(3);
  });
});

describe('SessionCore: the session\'s generations', () => {
  it('a new one for each session this tab has not known: the first, the same account\'s under another token, another account\'s — and at an end', async () => {
    const c = cookie();
    expect([c.core.generation, c.core.csrf, c.core.accountOf(0)]).toEqual([0, null, null]);
    void c.core.ask();
    await c.answer(0, IN(A, 't1'));
    expect([c.core.generation, c.core.csrf]).toEqual([1, 't1']);
    const state = c.core.state;
    void c.core.ask();
    await c.answer(1, IN(A, 't1')); // the same session: nothing new
    expect([c.core.generation, c.core.csrf]).toEqual([1, 't1']);
    void c.core.ask();
    await c.answer(2, IN(A, 't2')); // signed in again elsewhere as the same account: another session
    expect([c.core.generation, c.core.csrf]).toEqual([2, 't2']);
    expect(c.core.state, 'the same account: the pages keep what they made of it').toBe(state);
    void c.core.ask();
    await c.answer(3, IN(B, 't3'));
    expect([c.core.generation, c.core.csrf]).toEqual([3, 't3']);
    c.core.end({ told: true });
    expect([c.core.generation, c.core.csrf]).toEqual([4, null]);
    expect([0, 1, 2, 3, 4, 5].map((g) => c.core.accountOf(g))).toEqual([null, USER_ID, USER_ID, OTHER_USER, null, undefined]);
  });

  it('“no session”, or nothing that tells, while signed in: the generation and its token stay — the page decides, and ends it', async () => {
    const c = cookie();
    void c.core.ask();
    await c.answer(0, IN(A, 't1'));
    void c.core.ask();
    await c.answer(1, OUT);
    expect([c.core.generation, c.core.csrf, c.core.state.status]).toEqual([1, 't1', 'signedIn']);
    void c.core.ask();
    await c.answer(2, UNKNOWN);
    expect([c.core.generation, c.core.csrf, c.core.state.status]).toEqual([1, 't1', 'signedIn']);
  });

  it('an answer that is dropped (asked again since) begins nothing: its token is never the session\'s', async () => {
    const c = cookie();
    void c.core.ask();
    void c.core.ask();
    await c.answer(1, IN(B, 'tb'));
    await c.answer(0, IN(A, 'ta')); // the older question's, late
    expect([c.core.generation, c.core.csrf, c.core.accountOf(1)]).toEqual([1, 'tb', OTHER_USER]);
  });

  it('signed in again after an end: a generation of its own, with the new session\'s token', async () => {
    const c = cookie();
    void c.core.ask();
    await c.answer(0, IN(A, 't1'));
    c.core.end({ told: true });
    void c.core.ask();
    await c.answer(1, IN(A, 't1b'));
    expect([c.core.generation, c.core.csrf]).toEqual([3, 't1b']);
  });
});

describe('SessionCore: the page going', () => {
  it('after the listener stops, an answer on its way is neither applied nor written', async () => {
    const questions: ((answer: SessionAnswer) => void)[] = [];
    const core = new SessionCore(() => new Promise<SessionAnswer>((resolve) => { questions.push(resolve); }));
    const stop = core.listen(() => {});
    void core.ask();
    stop();
    questions[0](IN(A));
    await tick();
    expect(core.state.status).toBe('checking');
    expect(sessionHint()).toBeNull();
    // StrictMode mounts again: a new listener, a new question — which decides, for everyone waiting.
    const changes: SessionChange[] = [];
    core.listen((change) => { changes.push(change); });
    const asked = core.ask();
    questions[1](IN(A));
    expect((await asked).status).toBe('signedIn');
    expect(changes).toHaveLength(1);
  });
});

describe('askCookie: the one question', () => {
  const reads = (csrf: Awaited<ReturnType<Parameters<typeof askCookie>[0]['csrfAnswer']>>, profile?: ApiResult<Profile>) => {
    const asked: string[] = [];
    return {
      asked,
      csrfAnswer: async () => { asked.push('csrf'); return csrf; },
      profile: async (o: { relogin: false }) => { asked.push(`profile relogin=${String(o.relogin)}`); return profile!; },
    };
  };
  const error = (code: string, reason?: string) => ({ code, messageKey: `error.${code}`, requestId: 'r', ...(reason ? { reason } : {}) }) as ApiErrorBody;

  it('the token, then whose: a session', async () => {
    const r = reads({ session: 'in', csrf: 't1' }, { ok: true, value: A, status: 200, replayed: false });
    expect(await askCookie(r), 'the token is the one read before the profile').toEqual({ session: 'in', profile: A, csrf: 't1' });
    expect(r.asked).toEqual(['csrf', 'profile relogin=false']);
  });

  it('no session (the API\'s own 401, with why) or nothing that tells: the profile is not asked', async () => {
    const out = reads({ session: 'out', error: error('SESSION_REVOKED', 'REPLACED_BY_NEW_WEB_SESSION') });
    expect(await askCookie(out)).toMatchObject({ session: 'out', error: { code: 'SESSION_REVOKED', reason: 'REPLACED_BY_NEW_WEB_SESSION' } });
    expect(out.asked).toEqual(['csrf']);
    expect(await askCookie(reads({ session: 'unknown' }))).toEqual({ session: 'unknown' });
  });

  it('the profile\'s own 401 is “no session” too (it ended in between); anything else there says nothing', async () => {
    const gone = error('SESSION_REVOKED', 'DEVICE_REMOVED');
    expect(await askCookie(reads({ session: 'in', csrf: 't1' }, { ok: false, status: 401, kind: 'REAUTH', code: 'SESSION_REVOKED', error: gone })))
      .toEqual({ session: 'out', error: gone });
    expect(await askCookie(reads({ session: 'in', csrf: 't1' }, { ok: false, status: 401, kind: 'REAUTH', code: 'HTTP_401' }))).toEqual({ session: 'unknown' });
    expect(await askCookie(reads({ session: 'in', csrf: 't1' }, { ok: false, status: null, kind: 'BACKOFF', code: 'NO_ANSWER' }))).toEqual({ session: 'unknown' });
    expect(await askCookie(reads({ session: 'in', csrf: 't1' }, { ok: false, status: 503, kind: 'BACKOFF', code: 'UNAVAILABLE', error: error('UNAVAILABLE') }))).toEqual({ session: 'unknown' });
  });
});
