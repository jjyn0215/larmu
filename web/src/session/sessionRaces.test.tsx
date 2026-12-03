// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { useRef } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { newIdempotencyKey, REQUEST_TIMEOUT_MS, UNSAID_401 } from '../api';
import { heldInviteToken, holdInviteToken } from '../groups/inviteToken';
import { translate } from '../i18n/strings';
import type { ChannelLike } from '../ringing/leader';
import { backend, errorBody, leftTo, OTHER_USER, pressSignOut, renderApp, tokens, USER_ID } from '../test/backend';
import '../test/dom';
import { resetSignInReturn } from './signInReturn';
import { knownSignedOut, SESSION_HINT_KEY, sessionHint, setSessionHint } from './sessionHint';
import { useSession, type SessionMessage } from './SessionProvider';

/*
 * Codex H2 (4th round): the answers about the session in every order. The cookie is shared by the tabs and asked from many
 * places, so an answer may come long after a newer one — it used to be written over it. Each test holds an answer back (it is
 * what the server said when it was ASKED), lets something newer happen, then lets the old answer through.
 * The first two groups are the orders the third review still found; the rest pin the earlier rounds' and what the one order
 * (sessionCore.ts) rules out besides. The landing's own orders are in site/signedIn.test.ts.
 *
 * 5th round (the fourth review's H, M, M — each marked below): a request is about the session it went out in (its generation),
 * nothing is sent again after a 401, only the cookie's own “no session” — asked after the sign arrived — ends a signed-in page,
 * and a question without an answer changes nothing.
 */
const T = (key: Parameters<typeof translate>[1]) => translate('ko', key);
const admin = () => screen.findByRole('navigation', { name: '관리 메뉴' });
const signInPage = () => screen.findByRole('heading', { level: 1, name: 'Larmu 로그인' });
const signInButton = () => screen.getByRole('button', { name: 'Google로 계속하기' });
const asked = (b: ReturnType<typeof backend>, path: string) => b.seen.filter((r) => r.path === path).length;
const tick = () => new Promise((r) => setTimeout(r, 0));
const settle = () => act(async () => { await tick(); });

/**
 * The fake server behind a gate: a request [hold] picks is answered as the server stands when it is asked, and delivered when
 * the test lets it go ([n]: which request to that path this is, from 1). [slow]: the request itself is slow — it reaches the
 * server only when the test lets it go, and is answered as the server stands then.
 */
function gated(b: ReturnType<typeof backend>, hold: (path: string, n: number, method: string) => boolean, o: { slow?: boolean } = {}) {
  const held: { path: string; go(): Promise<void> }[] = [];
  const counts = new Map<string, number>();
  const fetcher = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const path = new URL(String(input), 'https://larmu.test').pathname.replace(/^\/api\/v1/, '');
    const n = (counts.get(path) ?? 0) + 1;
    counts.set(path, n);
    const wait = () => new Promise<void>((open) => { held.push({ path, go: () => act(async () => { open(); await tick(); }) }); });
    const picked = hold(path, n, init?.method ?? 'GET');
    if (picked && o.slow) await wait();
    const answer = b.fetcher(input, init);
    if (picked && !o.slow) await wait();
    return answer;
  }) as typeof fetch;
  return { fetcher, held };
}

/** This tab's channel, what it sent, and a way to speak as another tab of the same browser. */
function tabs() {
  const sent: SessionMessage[] = [];
  let mine: ChannelLike | null = null;
  const factory = () => (mine = { onmessage: null, postMessage: (m: unknown) => { sent.push(m as SessionMessage); }, close() {} });
  /** The message arrives (no waiting: for a test whose timers are fake). */
  const post = (m: SessionMessage) => { mine?.onmessage?.({ data: m } as MessageEvent); };
  const say = (m: SessionMessage) => act(async () => { post(m); await tick(); });
  return { factory, sent, say, post };
}

/**
 * Another tab signed in as [userId]: the browser's cookie is that session, and the tab wrote `in` as its session answer came
 * (sessionHint.ts). [heard]: this tab gets the storage event — in a browser it does; without it only the stored word is there.
 */
async function otherTabSignedIn(b: ReturnType<typeof backend>, o: { heard: boolean; userId?: string }) {
  b.state.signedIn = true;
  b.state.userId = o.userId ?? USER_ID;
  setSessionHint('in');
  if (o.heard) await act(async () => { window.dispatchEvent(new StorageEvent('storage', { key: SESSION_HINT_KEY, newValue: localStorage.getItem(SESSION_HINT_KEY) })); await tick(); });
}

/** One write through the session's client, as a page makes it. */
const writeKey = newIdempotencyKey();
const participation = {
  alarmId: '7c9e6679-7425-40de-944b-e07fc1f90ae7', userId: USER_ID, optedIn: true, revision: '2', snoozeMinutes: 9, dismissScope: 'SELF_DEVICES',
  snoozeScope: 'SELF_DEVICES', allowRemoteDismiss: false, allowRemoteSnooze: false, dismissConsentEpoch: '2', snoozeConsentEpoch: '1',
};
const WRITE = '/alarms/7c9e6679-7425-40de-944b-e07fc1f90ae7/consents/revoke';
type Done = { ok?: boolean; code?: string; kind?: string };
/**
 * A page of the signed-in account: one write, and an event stream — opened in the session's generation of when the page first
 * showed, as the ring scheduler's is (scheduler.ts `listen`) — that the test has say “revoked”.
 */
function Page({ done }: { done: Done }) {
  const { api, state, sessionEnded, sessionGeneration } = useSession();
  const opened = useRef<number | null>(null);
  if (state.status !== 'signedIn') return null;
  opened.current ??= sessionGeneration();
  return (
    <>
      <button type="button" onClick={async () => {
        const r = await api.revokeConsent('7c9e6679-7425-40de-944b-e07fc1f90ae7', { type: 'DISMISS' }, writeKey);
        done.ok = r.ok;
        done.code = r.ok ? undefined : r.code;
        done.kind = r.ok ? undefined : r.kind;
      }}>write</button>
      <button type="button" onClick={() => sessionEnded(opened.current!)}>stream says revoked</button>
    </>
  );
}
/**
 * The write is answered while signed in — with the session's own CSRF token only, as the server does (403 CSRF_REQUIRED for
 * another's); everything is 401 (the cookie's answer too) while not.
 */
const withWrites = (o: Parameters<typeof backend>[0] = {}) => {
  const b = backend({ ...o, handle: (s) => o.handle?.(s) ?? (s.path !== WRITE || !b.state.signedIn ? undefined
    : s.headers['X-CSRF-Token'] === `csrf-${b.state.session}` ? { body: participation } : { status: 403, body: errorBody('CSRF_REQUIRED') }) });
  return b;
};
const writes = (b: ReturnType<typeof backend>) => b.seen.filter((r) => r.path === WRITE);
const pressWrite = () => act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); await tick(); });

beforeEach(() => {
  sessionStorage.clear();
  resetSignInReturn();
  window.history.replaceState(null, '', '/schedules');
});

describe('[3rd review 1] the first check\'s late 401 against a sign-in in another tab that sent no message', () => {
  // The other tab's sign-in made the session (the cookie is set, `in` written) but its profile read failed: no message came.
  it('`in` only stored (no event heard): told “no session”, this tab asks the cookie again instead of showing the sign-in page', async () => {
    const b = backend({ signedIn: false });
    const g = gated(b, (path, n) => path === '/sessions/csrf' && n === 1);
    renderApp({ fetcher: g.fetcher, tokenSource: tokens() });
    await waitFor(() => expect(g.held).toHaveLength(1)); // asked while signed out: its answer is 401
    await otherTabSignedIn(b, { heard: false });
    await g.held[0].go();
    await admin();
    expect(screen.queryByRole('heading', { level: 1, name: 'Larmu 로그인' })).toBeNull();
    expect(asked(b, '/sessions/csrf'), 'asked once more').toBe(2);
    expect(asked(b, '/sessions/web'), 'that session, no new one').toBe(0);
    expect(sessionHint(), 'the late 401 was asked before that sign-in').toBe('in');
  });

  it('`in` heard while the first check is out: asked again at once, and the late 401 changes nothing', async () => {
    const b = backend({ signedIn: false });
    const g = gated(b, (path, n) => path === '/sessions/csrf' && n === 1);
    renderApp({ fetcher: g.fetcher, tokenSource: tokens() });
    await waitFor(() => expect(g.held).toHaveLength(1));
    await otherTabSignedIn(b, { heard: true });
    await admin(); // the newer question decided, before the first is answered
    await g.held[0].go();
    await settle();
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
    expect(screen.queryByRole('heading', { level: 1, name: 'Larmu 로그인' })).toBeNull();
    expect(sessionHint()).toBe('in');
  });

  it('already told “no session” (the sign-in page): an `in` heard afterwards has the cookie asked again', async () => {
    const b = backend({ signedIn: false });
    renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
    await signInPage();
    await waitFor(() => expect(sessionHint()).toBe('out'));
    await otherTabSignedIn(b, { heard: true });
    await admin();
    expect(asked(b, '/sessions/web')).toBe(0);
    expect(sessionHint()).toBe('in');
  });

  it('an `in` with no session behind it (it ended again): asked once more, not for ever — signed out, and the hint says so', async () => {
    const b = backend({ signedIn: false });
    const g = gated(b, (path, n) => path === '/sessions/csrf' && n === 1);
    renderApp({ fetcher: g.fetcher, tokenSource: tokens() });
    await waitFor(() => expect(g.held).toHaveLength(1));
    setSessionHint('in', Date.now() + 5); // written after the question went out; the server has no session
    await new Promise((r) => setTimeout(r, 20));
    await g.held[0].go();
    await signInPage();
    await settle();
    expect(asked(b, '/sessions/csrf')).toBe(2);
    expect(sessionHint()).toBe('out');
  });

  it('an `in` dated ahead of this clock is asked about once per question, never in a loop', async () => {
    const b = backend({ signedIn: false });
    const g = gated(b, (path, n) => path === '/sessions/csrf' && n === 1);
    renderApp({ fetcher: g.fetcher, tokenSource: tokens() });
    await waitFor(() => expect(g.held).toHaveLength(1));
    setSessionHint('in', Date.now() + 3_600_000);
    await g.held[0].go();
    await signInPage();
    await settle();
    expect(asked(b, '/sessions/csrf')).toBe(2);
    expect(sessionHint(), 'asked about, and not so: `out` replaces it').toBe('out');
  });
});

describe('[3rd review 2] the check before a sign-in answered late, after another tab signed in as someone else', () => {
  /** Leaves for Google when it can (redirect.test.tsx). */
  function google() {
    const source = Object.assign(tokens(), { left: 0, canRedirect: () => true, async redirect() { source.left++; }, async redirectResult() { return null; } });
    return source;
  }

  it.each([
    ['before leaving for Google', () => google()],
    ['before making a session (the popup)', () => Object.assign(tokens(), { left: 0 })],
  ])('%s: account A\'s late profile does not put the page back to A', async (_name, makeSource) => {
    window.history.replaceState(null, '', '/login');
    const b = backend({ signedIn: false });
    const g = gated(b, (path, n) => path === '/account/profile' && n === 1);
    const t = tabs();
    const source = makeSource();
    renderApp({ fetcher: g.fetcher, tokenSource: source, sessionChannel: t.factory });
    await signInPage();
    // Signed in as A elsewhere without this tab hearing of it; the press asks the cookie: a session — and A's profile is slow.
    b.state.signedIn = true;
    await act(async () => { fireEvent.click(signInButton()); await tick(); });
    expect(g.held.map((h) => h.path)).toEqual(['/account/profile']);
    // Meanwhile another tab signs in as B, and this tab follows it.
    b.state.userId = OTHER_USER;
    await t.say({ type: 'signedIn', userId: OTHER_USER });
    expect(await screen.findByText('태오')).toBeTruthy();
    await g.held[0].go(); // A's answer, at last
    await settle();
    expect(screen.getByText('태오')).toBeTruthy();
    expect(screen.queryByText('지민')).toBeNull();
    expect(source.left, 'signed in: nowhere to go').toBe(0);
    expect(asked(b, '/sessions/web'), 'and no session of its own').toBe(0);
  });
});

describe('[earlier rounds] the orders fixed before stay fixed', () => {
  it('a sign-in whose profile read never answers (30 s): `in` from the session answer on, and the next press finds that session', async () => {
    setSessionHint('out');
    let hangs = true;
    const b = backend({ signedIn: false });
    const fetcher = ((input: RequestInfo | URL, init?: RequestInit) => (hangs && String(input).endsWith('/account/profile')
      ? new Promise<Response>((_resolve, reject) => { init!.signal!.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError'))); })
      : b.fetcher(input, init))) as typeof fetch;
    renderApp({ fetcher, tokenSource: tokens() });
    await signInPage();
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
    try {
      await act(async () => { fireEvent.click(signInButton()); await vi.advanceTimersByTimeAsync(0); });
      expect(asked(b, '/sessions/web')).toBe(1);
      expect(screen.queryByRole('alert'), 'still waiting for the profile').toBeNull();
      expect(sessionHint(), 'the session answer set the cookie').toBe('in');
      await act(async () => { await vi.advanceTimersByTimeAsync(REQUEST_TIMEOUT_MS); });
      expect(screen.getByRole('alert').textContent).toBe('로그인하지 못했어요. 잠시 뒤 다시 시도하세요.');
      expect(sessionHint()).toBe('in');
      expect(knownSignedOut(), 'so the landing asks').toBe(false);
    } finally {
      vi.useRealTimers();
    }
    hangs = false;
    await act(async () => { fireEvent.click(signInButton()); });
    await admin();
    expect(asked(b, '/sessions/web'), 'the session made before, not a second one').toBe(1);
    // The next page load at /schedules (from the landing, or typed in): the cookie is asked — even under a stale `out` — and found.
    cleanup();
    setSessionHint('out');
    renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
    await admin();
    expect(sessionHint()).toBe('in');
  });

  it('the first check\'s late 401 does not undo another tab\'s sign-in this tab followed meanwhile (its message)', async () => {
    const b = backend({ signedIn: false });
    const g = gated(b, (path, n) => path === '/sessions/csrf' && n === 1);
    const t = tabs();
    renderApp({ fetcher: g.fetcher, tokenSource: tokens(), sessionChannel: t.factory });
    await waitFor(() => expect(g.held).toHaveLength(1));
    b.state.signedIn = true; // another tab signed in, and tells this one (W13)
    await t.say({ type: 'signedIn', userId: USER_ID });
    await admin();
    await g.held[0].go();
    await settle();
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
    expect(screen.queryByRole('heading', { level: 1, name: 'Larmu 로그인' })).toBeNull();
    expect(sessionHint()).toBe('in');
  });

});

describe('a 401 is about the session its request went out in — and nothing is sent again after it', () => {
  it.each([
    ['this tab already followed the sign-in: old news, the cookie is not even asked', true],
    ['this tab has not heard of it yet: the cookie, asked anew, has a session', false],
  ])('a request\'s 401 older than another tab\'s new sign-in (%s) — no “sign in again”, nothing ends, and the write is not done in the new session', async (_name, heard) => {
    const done: Done = {};
    const b = withWrites();
    const g = gated(b, (path, n) => path === WRITE && n === 1);
    const t = tabs();
    renderApp({ fetcher: g.fetcher, sessionChannel: t.factory, children: <Page done={done} /> });
    await admin();
    b.state.signedIn = false; // the session ran out
    await pressWrite();
    expect(g.held).toHaveLength(1); // 401, on its way
    b.state.signedIn = true; // another tab signed in again: a new session
    if (heard) await t.say({ type: 'signedIn', userId: USER_ID });
    const before = asked(b, '/sessions/csrf');
    await g.held[0].go();
    await waitFor(() => expect(done.ok).toBe(false));
    await settle();
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
    expect(leftTo).toEqual([]);
    expect(asked(b, '/sessions/csrf') - before).toBe(heard ? 0 : 1);
    expect(writes(b), 'not sent again').toHaveLength(1);
    // Nobody else says so: the failure is the page's to show (not REAUTH, which the pages leave to the session's dialog).
    expect([done.code, done.kind]).toEqual(['UNAUTHENTICATED', UNSAID_401]);
    // Pressed again, it is made in the session the browser has now.
    await pressWrite();
    await waitFor(() => expect(done.ok).toBe(true));
    expect(writes(b).map((w) => [w.headers['Idempotency-Key'], w.headers['X-CSRF-Token']])).toEqual([[writeKey, 'csrf-1'], [writeKey, 'csrf-2']]);
  });

  // [4th review H] The write of account A, told 401 after the tab took up another tab's sign-in as B: the 401 used to be read as
  // B's (the account was looked up when it arrived), the cookie “had a session of the same account”, and A's write went out again
  // with B's CSRF token.
  it.each([
    ['the tab follows B before the 401 arrives', true],
    ['the 401 arrives first: the cookie, asked anew, is B\'s', false],
  ])('[H] account A\'s write told 401 late, the browser now B\'s (%s): never sent again — not as B — and B\'s session is not touched', async (_name, followed) => {
    const done: Done = {};
    const b = withWrites();
    const g = gated(b, (path, n) => path === WRITE && n === 1);
    const t = tabs();
    renderApp({ fetcher: g.fetcher, sessionChannel: t.factory, children: <Page done={done} /> });
    await screen.findByText('지민');
    b.state.signedIn = false; // A's session ended…
    await pressWrite();
    expect(g.held).toHaveLength(1); // …and its write is told so, slowly
    b.state.userId = OTHER_USER; // meanwhile another tab signs in as B
    b.state.signedIn = true;
    if (followed) {
      await t.say({ type: 'signedIn', userId: OTHER_USER });
      expect(await screen.findByText('태오')).toBeTruthy();
    }
    const before = asked(b, '/sessions/csrf');
    await g.held[0].go();
    await waitFor(() => expect(done.ok).toBe(false));
    expect(await screen.findByText('태오')).toBeTruthy();
    await settle();
    expect(writes(b), 'A\'s write is not made in B\'s session').toHaveLength(1);
    expect(writes(b)[0].headers['X-CSRF-Token']).toBe('csrf-1');
    expect(asked(b, '/sessions/csrf') - before, followed ? 'old news: not even asked' : 'asked once').toBe(followed ? 0 : 1);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(leftTo).toEqual([]);
    expect(sessionHint()).toBe('in');
    expect(done.kind, 'the page that asked is A\'s and gone: nothing to say').toBe('REAUTH');
  });

  it('[H] account A\'s write refused for its CSRF token — the cookie is B\'s by then: B\'s token is never fetched for it, and it is not sent again', async () => {
    const done: Done = {};
    const b = withWrites();
    renderApp({ fetcher: b.fetcher, children: <Page done={done} /> });
    await screen.findByText('지민');
    b.state.userId = OTHER_USER; // another tab signed in as B, and this one has not heard
    await pressWrite();
    await waitFor(() => expect(done.ok).toBe(false));
    expect(done.code).toBe('CSRF_REQUIRED');
    expect(await screen.findByText('태오'), 'the cookie was asked: the tab is B\'s now').toBeTruthy();
    await settle();
    expect(writes(b).map((w) => w.headers['X-CSRF-Token']), 'once, with A\'s token — which B\'s session refuses').toEqual(['csrf-1']);
  });

  it('a refused CSRF token while the cookie still holds the same session: once more, the same key (the one repeat there is)', async () => {
    const done: Done = {};
    let refuse = true;
    const b = withWrites({ handle: (s) => (s.path === WRITE && refuse ? ((refuse = false), { status: 403, body: errorBody('CSRF_REQUIRED') }) : undefined) });
    renderApp({ fetcher: b.fetcher, children: <Page done={done} /> });
    await admin();
    await pressWrite();
    await waitFor(() => expect(done.ok).toBe(true));
    expect(writes(b).map((w) => [w.headers['Idempotency-Key'], w.headers['X-CSRF-Token']])).toEqual([[writeKey, 'csrf-1'], [writeKey, 'csrf-1']]);
  });

  it('a refused CSRF token and the same account signed in again elsewhere (another session): not sent again there — the next press is', async () => {
    const done: Done = {};
    const b = withWrites();
    renderApp({ fetcher: b.fetcher, children: <Page done={done} /> });
    await admin();
    b.state.signedIn = false;
    b.state.signedIn = true; // the same account, a new session — and this tab has not heard
    await pressWrite();
    await waitFor(() => expect(done.ok).toBe(false));
    expect([done.code, writes(b).length]).toEqual(['CSRF_REQUIRED', 1]);
    expect(screen.queryByRole('dialog')).toBeNull();
    await pressWrite(); // the cookie was asked: this tab works in the new session now
    await waitFor(() => expect(done.ok).toBe(true));
    expect(writes(b).map((w) => w.headers['X-CSRF-Token'])).toEqual(['csrf-1', 'csrf-2']);
  });

  it('a refused CSRF token and the cookie cannot be asked: not sent again (nothing says it is still the same session), and nothing ends', async () => {
    const done: Done = {};
    let down = false;
    const b = withWrites({ handle: (s) => (down && s.path === '/sessions/csrf' ? 'offline' : down && s.path === WRITE ? { status: 403, body: errorBody('CSRF_REQUIRED') } : undefined) });
    renderApp({ fetcher: b.fetcher, children: <Page done={done} /> });
    await admin();
    down = true;
    await pressWrite();
    await waitFor(() => expect(done.ok).toBe(false));
    await settle();
    expect([done.code, writes(b).length]).toEqual(['CSRF_REQUIRED', 1]);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
  });

  it('“replaced by another browser”, said of a session this browser no longer uses: no dialog, no landing, nothing forgotten, no tab told', async () => {
    localStorage.setItem('larmu.ring.on.' + USER_ID, 'row-1');
    const done: Done = {};
    let replaced = false;
    const b = withWrites({ handle: (s) => (replaced && s.path === WRITE ? { status: 401, body: errorBody('SESSION_REVOKED', { reason: 'REPLACED_BY_NEW_WEB_SESSION' }) } : undefined) });
    const g = gated(b, (path, n) => path === WRITE && n === 1);
    const t = tabs();
    renderApp({ fetcher: g.fetcher, sessionChannel: t.factory, children: <Page done={done} /> });
    await admin();
    replaced = true; // the old session's answer to a write already on its way…
    await pressWrite();
    replaced = false; // …while the cookie is the new session's (this browser's own new sign-in, another tab)
    await g.held[0].go();
    await waitFor(() => expect(done.ok).toBe(false));
    await settle();
    expect(writes(b), 'not sent again').toHaveLength(1);
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(leftTo).toEqual([]);
    expect(localStorage.getItem('larmu.ring.on.' + USER_ID)).toBe('row-1');
    expect(t.sent).toEqual([]);
    expect(sessionHint()).toBe('in');
  });

  it('the cookie has no session either: the 401 is news — why, in one dialog (the cookie\'s own word), as before', async () => {
    const done: Done = {};
    let replaced = false;
    const b = withWrites({ handle: () => (replaced ? { status: 401, body: errorBody('SESSION_REVOKED', { reason: 'REPLACED_BY_NEW_WEB_SESSION' }) } : undefined) });
    renderApp({ fetcher: b.fetcher, children: <Page done={done} /> });
    await admin();
    replaced = true;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); });
    expect(await screen.findByRole('alertdialog', { name: T('web.end.replaced') })).toBeTruthy();
    await waitFor(() => expect(done.ok).toBe(false));
    expect(done.kind, 'the dialog says it').toBe('REAUTH');
    expect(writes(b), 'not repeated').toHaveLength(1);
    expect(sessionHint()).toBe('out');
  });

  // [4th review M] A check that found the session a moment before it ran out used to answer the 401 that came after it (it was
  // “asked since the request went out”): no dialog — and the request, sent again, was told 401 once more and given up quietly.
  it('[M] the session runs out right after a check found it, a slow request is told 401: asked anew, “sign in again” at once — and nothing sent twice', async () => {
    const done: Done = {};
    const b = withWrites();
    const g = gated(b, (path, n) => path === WRITE && n === 1, { slow: true });
    const t = tabs();
    renderApp({ fetcher: g.fetcher, sessionChannel: t.factory, children: <Page done={done} /> });
    await admin();
    await pressWrite();
    expect(g.held).toHaveLength(1); // on its way to the server
    await t.say({ type: 'signedIn', userId: USER_ID }); // the cookie is asked meanwhile: a session, still
    const before = asked(b, '/sessions/csrf');
    b.state.signedIn = false; // it runs out…
    await g.held[0].go(); // …and the write arrives: 401
    const again = await screen.findByRole('dialog', { name: '다시 로그인해 주세요' });
    // Signing in again is a web sign-in too (FR-031): the limit is said before the button, as on the sign-in page.
    expect(again.textContent).toContain(translate('ko', 'web.login.limit', { n: 1 }));
    await waitFor(() => expect(done.ok).toBe(false));
    expect(asked(b, '/sessions/csrf') - before, 'the answer from before the 401 is not taken for news of it').toBe(1);
    expect(writes(b)).toHaveLength(1);
    expect(sessionHint()).toBe('out');
  });

  it('the cookie cannot be asked (no answer): nothing ends — the write is the page\'s failure; the next 401 asks again, and then it ends', async () => {
    const done: Done = {};
    let down = false;
    const b = withWrites({ handle: (s) => (down && s.path === '/sessions/csrf' ? 'offline' : undefined) });
    renderApp({ fetcher: b.fetcher, children: <Page done={done} /> });
    await admin();
    b.state.signedIn = false;
    down = true;
    await pressWrite();
    await waitFor(() => expect(done.ok).toBe(false));
    await settle();
    expect(screen.queryByRole('dialog'), 'a 401 the cookie did not confirm ends nothing').toBeNull();
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
    expect(done.kind, 'said by nobody else: the page shows it').toBe(UNSAID_401);
    expect(sessionHint(), 'nothing learned about the session').toBe('in');
    down = false;
    await pressWrite();
    expect(await screen.findByRole('dialog', { name: '다시 로그인해 주세요' })).toBeTruthy();
    expect(writes(b), 'each press once').toHaveLength(2);
  });

  it('every 401 of requests sent before it shares one question to the cookie', async () => {
    const b = backend();
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher });
    await admin();
    const before = asked(b, '/sessions/csrf');
    b.state.signedIn = false;
    // The devices page reads several things at once: each is told 401.
    fireEvent.click(screen.getByRole('link', { name: '기기' }));
    await screen.findByRole('dialog', { name: '다시 로그인해 주세요' });
    await settle();
    const told = b.seen.filter((r) => r.path !== '/sessions/csrf' && r.path !== '/account/profile');
    expect(told.length).toBeGreaterThan(1);
    expect(new Set(told.map((r) => `${r.method} ${r.path}`)).size, 'each once').toBe(told.length);
    expect(asked(b, '/sessions/csrf') - before).toBe(1);
  });
});

describe('the event stream\'s “revoked” is about the session the stream was opened in', () => {
  it('with a session in the cookie nothing ends; without, the cookie says why', async () => {
    const done: Done = {};
    let replaced = false;
    const b = withWrites({ handle: () => (replaced ? { status: 401, body: errorBody('SESSION_REVOKED', { reason: 'REPLACED_BY_NEW_WEB_SESSION' }) } : undefined) });
    renderApp({ fetcher: b.fetcher, children: <Page done={done} /> });
    await admin();
    const before = asked(b, '/sessions/csrf');
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'stream says revoked' })); await tick(); });
    await settle();
    expect(asked(b, '/sessions/csrf') - before, 'the cookie is asked anew').toBe(1);
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
    replaced = true;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'stream says revoked' })); });
    expect(await screen.findByRole('alertdialog', { name: T('web.end.replaced') })).toBeTruthy();
  });

  it('said by a stream opened in an older generation (the tab is in a newer session since): old news — the cookie is not asked', async () => {
    const done: Done = {};
    const b = withWrites();
    const t = tabs();
    renderApp({ fetcher: b.fetcher, sessionChannel: t.factory, children: <Page done={done} /> });
    await admin();
    b.state.signedIn = false;
    b.state.signedIn = true; // signed in again in another tab: a new session, which this tab takes up
    await t.say({ type: 'signedIn', userId: USER_ID });
    const before = asked(b, '/sessions/csrf');
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'stream says revoked' })); await tick(); });
    await settle();
    expect(asked(b, '/sessions/csrf') - before).toBe(0);
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
  });

  it('the cookie cannot be asked: what the stream said is not the answer — nothing ends until the cookie says so itself', async () => {
    const done: Done = {};
    let down = false;
    let replaced = false;
    const b = withWrites({ handle: (s) => (down && s.path === '/sessions/csrf' ? 'offline'
      : replaced ? { status: 401, body: errorBody('SESSION_REVOKED', { reason: 'REPLACED_BY_NEW_WEB_SESSION' }) } : undefined) });
    renderApp({ fetcher: b.fetcher, children: <Page done={done} /> });
    await admin();
    down = true;
    replaced = true;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'stream says revoked' })); await tick(); });
    await settle();
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
    expect(leftTo).toEqual([]);
    down = false; // asked again (the next 401): the cookie's own word
    await pressWrite();
    expect(await screen.findByRole('alertdialog', { name: T('web.end.replaced') })).toBeTruthy();
  });
});

describe('a signed-in tab looked at again asks the cookie (no signal needed)', () => {
  it('another account signed in elsewhere and nothing of it was heard: the tab is that account\'s once it is looked at', async () => {
    const b = backend();
    vi.useFakeTimers({ toFake: ['Date'] });
    try {
      renderApp({ fetcher: b.fetcher });
      await screen.findByText('지민');
      b.state.userId = OTHER_USER; // the browser's cookie is another account's now
      vi.setSystemTime(Date.now() + 20_000);
      await act(async () => { window.dispatchEvent(new Event('focus')); });
      expect(await screen.findByText('태오')).toBeTruthy();
      expect(screen.queryByText('지민')).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });
});

describe('an end and a sign-in that cross', () => {
  it('signed out here while a question is out: its late “signed in” does not bring the page back', async () => {
    const b = backend();
    const g = gated(b, (path, n) => path === '/account/profile' && n === 2);
    const t = tabs();
    renderApp({ fetcher: g.fetcher, sessionChannel: t.factory });
    await admin();
    await t.say({ type: 'signedIn', userId: USER_ID }); // asks the cookie: a session, and the profile is slow
    expect(g.held).toHaveLength(1);
    await pressSignOut();
    await waitFor(() => expect(leftTo).toEqual(['/']));
    await g.held[0].go();
    await settle();
    expect(screen.queryByRole('navigation', { name: '관리 메뉴' })).toBeNull();
    expect(leftTo).toEqual(['/']);
    expect(sessionHint()).toBe('out');
  });

  it.each([
    ['its question still out', true],
    ['already followed', false],
  ])('another tab\'s “signed out” arrives after a newer sign-in was heard (%s): the cookie has a session — the page stays', async (_name, out) => {
    const b = backend();
    const g = gated(b, (path, n) => out && path === '/sessions/csrf' && n === 2);
    const t = tabs();
    renderApp({ fetcher: g.fetcher, sessionChannel: t.factory });
    await admin();
    await otherTabSignedIn(b, { heard: true }); // a tab signed in again: this one asks the cookie…
    expect(g.held).toHaveLength(out ? 1 : 0);
    await t.say({ type: 'signedOut', userId: USER_ID, notice: 'web.sessionReplaced' }); // …and only now hears of the sign-out before it
    if (out) await g.held[0].go();
    await new Promise((r) => setTimeout(r, 30)); // the clean-up's own wait: nothing sends this tab away
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(leftTo).toEqual([]);
    expect(sessionHint()).toBe('in');
  });

  // [4th review M] Another tab's “signed out” used to be followed after 3 s whatever the cookie said — also when it could not be
  // asked: a signed-in page closed, and what the tab held (an invite on its way) given up, for a message alone.
  it('[M] another tab\'s “signed out” and the cookie cannot be asked (offline): nothing changes — the page and what the tab holds stay, the band says offline; once the cookie says “no session”, followed with that tab\'s word', async () => {
    localStorage.setItem('larmu.ring.on.' + USER_ID, 'row-1');
    const done: Done = {};
    let down = false;
    const b = withWrites({ handle: (s) => (down ? 'offline' : undefined) });
    const t = tabs();
    renderApp({ fetcher: b.fetcher, sessionChannel: t.factory, children: <Page done={done} /> });
    await admin();
    holdInviteToken('tok_ABCDEFGHIJKLMNOPQRSTUV');
    down = true;
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    try {
      await act(async () => { window.dispatchEvent(new Event('offline')); });
      vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
      try {
        await act(async () => { t.post({ type: 'signedOut', userId: USER_ID, notice: 'web.sessionReplaced' }); await vi.advanceTimersByTimeAsync(5_000); });
      } finally {
        vi.useRealTimers();
      }
      expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
      expect(screen.queryByRole('alertdialog')).toBeNull();
      expect(leftTo).toEqual([]);
      expect(heldInviteToken(), 'the tab keeps what it held').toBe('tok_ABCDEFGHIJKLMNOPQRSTUV');
      expect(localStorage.getItem('larmu.ring.on.' + USER_ID)).toBe('row-1');
      // The connection band, as for any request offline — in the stack of bands (layout/Bands BANDS `offline`), shown.
      const band = document.querySelector<HTMLElement>('.band-slot[data-band="offline"]');
      expect([band?.hidden, band?.textContent]).toEqual([false, T('web.conn.offlineB')]);
      expect(t.sent).toEqual([]);
    } finally {
      Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
    }
    // Back online, and the session did end: the next thing asked of the server is told so, the cookie agrees — followed.
    await act(async () => { window.dispatchEvent(new Event('online')); });
    down = false;
    b.state.signedIn = false;
    await pressWrite();
    expect(await screen.findByRole('alertdialog', { name: T('web.end.replaced') })).toBeTruthy();
    expect(screen.queryByRole('dialog', { name: '다시 로그인해 주세요' }), 'that tab\'s word, not “sign in again”').toBeNull();
    expect(t.sent, 'it does not echo').toEqual([]);
  });

  it('[M] another tab\'s “signed out” and the cookie\'s answer does not come (a hung request): the page stays past 3 s and past the request\'s deadline — only an answer ends it', async () => {
    let hangs = false;
    const b = backend();
    const fetcher = ((input: RequestInfo | URL, init?: RequestInit) => (hangs && String(input).endsWith('/sessions/csrf')
      ? new Promise<Response>((_resolve, reject) => { init!.signal!.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError'))); })
      : b.fetcher(input, init))) as typeof fetch;
    const t = tabs();
    renderApp({ fetcher, sessionChannel: t.factory });
    await admin();
    holdInviteToken('tok_ABCDEFGHIJKLMNOPQRSTUV');
    hangs = true;
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
    try {
      await act(async () => { t.post({ type: 'signedOut', userId: USER_ID, notice: null }); await vi.advanceTimersByTimeAsync(3_500); });
      expect(screen.getByRole('navigation', { name: '관리 메뉴' }), 'no 3 s fallback').toBeTruthy();
      await act(async () => { await vi.advanceTimersByTimeAsync(REQUEST_TIMEOUT_MS); }); // the question gives up: nothing that tells
      expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
      expect(heldInviteToken()).toBe('tok_ABCDEFGHIJKLMNOPQRSTUV');
      expect(leftTo).toEqual([]);
      // The session did end, and the cookie can be asked again (another tab's message has it asked): followed — to the landing.
      hangs = false;
      b.state.signedIn = false;
      await act(async () => { t.post({ type: 'signedOut', userId: USER_ID, notice: null }); await vi.advanceTimersByTimeAsync(0); });
      expect(screen.queryByRole('navigation', { name: '관리 메뉴' })).toBeNull();
      await act(async () => { await vi.advanceTimersByTimeAsync(3_000); });
      expect(leftTo).toEqual(['/']);
      expect(heldInviteToken()).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });

  it('a sign-out whose answer comes after another tab\'s sign-in does not leave `out` behind: the cookie is asked, the page stays', async () => {
    const b = backend();
    const g = gated(b, (path) => path === '/sessions/revoke');
    renderApp({ fetcher: g.fetcher });
    await admin();
    await pressSignOut();
    await waitFor(() => expect(g.held).toHaveLength(1)); // the server ended the session; its answer is on its way
    await new Promise((r) => setTimeout(r, 5));
    await otherTabSignedIn(b, { heard: false }); // signed in again elsewhere before it arrives
    await g.held[0].go();
    await admin();
    await new Promise((r) => setTimeout(r, 30));
    expect(leftTo).toEqual([]);
    expect(sessionHint()).toBe('in');
  });
});

/*
 * 6th round (the fifth review's M, M): a question about the session that gets no answer while the browser says it is online
 * says so in the connection band; another tab's “signed out” is about the session this tab was in as it heard it, and the
 * cookie's own word for why comes first.
 */
describe('[5th review M1] the server out of reach while the browser is online', () => {
  const slot = (kind: string) => document.querySelector<HTMLElement>(`.band-slot[data-band="${kind}"]`);

  it('a question that fails (network error, navigator.onLine true) shows the band; the next one answered takes it away — the page stays', async () => {
    let down = false;
    const b = backend({ handle: (s) => (down && s.path === '/sessions/csrf' ? 'offline' : undefined) });
    renderApp({ fetcher: b.fetcher, children: <Page done={{}} /> });
    await admin();
    expect(navigator.onLine).toBe(true);
    expect(slot('unreachable')).toBeNull();
    down = true;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'stream says revoked' })); await tick(); });
    await waitFor(() => expect([slot('unreachable')?.hidden, slot('unreachable')?.textContent]).toEqual([false, T('web.conn.unreachableB')]));
    expect(slot('offline')).toBeNull();
    expect(screen.getByRole('navigation', { name: '관리 메뉴' }), 'nothing ends for a question without an answer').toBeTruthy();
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.queryByRole('alertdialog')).toBeNull();
    down = false;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'stream says revoked' })); await tick(); });
    await waitFor(() => expect(slot('unreachable')).toBeNull());
    expect(screen.queryByText(T('web.conn.unreachableB'))).toBeNull();
  });

  it('a question that gets no answer in time (a hung request) shows it too', async () => {
    let hangs = false;
    const b = backend();
    const fetcher = ((input: RequestInfo | URL, init?: RequestInit) => (hangs && String(input).endsWith('/sessions/csrf')
      ? new Promise<Response>((_resolve, reject) => { init!.signal!.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError'))); })
      : b.fetcher(input, init))) as typeof fetch;
    const t = tabs();
    renderApp({ fetcher, sessionChannel: t.factory });
    await admin();
    hangs = true;
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
    try {
      await act(async () => { t.post({ type: 'signedIn', userId: USER_ID }); await vi.advanceTimersByTimeAsync(0); });
      expect(screen.queryByText(T('web.conn.unreachableB')), 'not while the question is still out').toBeNull();
      await act(async () => { await vi.advanceTimersByTimeAsync(REQUEST_TIMEOUT_MS); });
    } finally {
      vi.useRealTimers();
    }
    expect([slot('unreachable')?.hidden, slot('unreachable')?.textContent]).toEqual([false, T('web.conn.unreachableB')]);
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
  });

  it('failed while offline: the offline band, and back online the cookie is asked at once — no band says the server is out of reach', async () => {
    let down = false;
    const b = backend({ handle: (s) => (down ? 'offline' : undefined) });
    const t = tabs();
    renderApp({ fetcher: b.fetcher, sessionChannel: t.factory });
    await admin();
    down = true;
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    try {
      await act(async () => { window.dispatchEvent(new Event('offline')); });
      await t.say({ type: 'signedIn', userId: USER_ID }); // asked while offline: no answer
      await waitFor(() => expect(slot('offline')?.textContent).toBe(T('web.conn.offlineB')));
      expect(slot('unreachable'), 'offline says it all').toBeNull();
    } finally {
      Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
    }
    const before = asked(b, '/sessions/csrf');
    down = false;
    await act(async () => { window.dispatchEvent(new Event('online')); await tick(); });
    await waitFor(() => expect(asked(b, '/sessions/csrf')).toBe(before + 1));
    await waitFor(() => expect(document.querySelector('.band-slot')).toBeNull());
  });
});

describe('[6th review] the band out of reach is never left for good', () => {
  const slot = (kind: string) => document.querySelector<HTMLElement>(`.band-slot[data-band="${kind}"]`);
  const band = () => screen.queryByText(T('web.conn.unreachableB'));
  const setOnline = (on: boolean) => Object.defineProperty(navigator, 'onLine', { value: on, configurable: true });

  it('back online while the question asked offline still waits for its time-out: asked again at once, no band once it has timed out', async () => {
    let hangs = false;
    const b = backend();
    const fetcher = ((input: RequestInfo | URL, init?: RequestInit) => (hangs && String(input).endsWith('/sessions/csrf')
      ? new Promise<Response>((_resolve, reject) => { init!.signal!.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError'))); })
      : b.fetcher(input, init))) as typeof fetch;
    const t = tabs();
    renderApp({ fetcher, sessionChannel: t.factory });
    await admin();
    hangs = true;
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
    try {
      setOnline(false);
      await act(async () => { window.dispatchEvent(new Event('offline')); await vi.advanceTimersByTimeAsync(0); });
      await act(async () => { t.post({ type: 'signedIn', userId: USER_ID }); await vi.advanceTimersByTimeAsync(0); }); // out, hanging
      const before = asked(b, '/sessions/csrf');
      hangs = false;
      setOnline(true);
      await act(async () => { window.dispatchEvent(new Event('online')); await vi.advanceTimersByTimeAsync(0); });
      expect(asked(b, '/sessions/csrf'), 'asked again as the connection came back').toBe(before + 1);
      await act(async () => { await vi.advanceTimersByTimeAsync(REQUEST_TIMEOUT_MS); }); // the old question times out: old news
    } finally {
      setOnline(true);
      vi.useRealTimers();
    }
    await settle();
    expect(slot('unreachable')).toBeNull();
    expect(slot('offline')).toBeNull();
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
  });

  it('before signing in (no minute\'s check): a shown tab asks again every half minute while out of reach, a hidden one does not', async () => {
    let down = true;
    const b = backend({ signedIn: false, handle: (s) => (down && s.path === '/sessions/csrf' ? 'offline' : undefined) });
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'Date'] });
    const hidden = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState');
    try {
      renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
      await act(async () => { await vi.advanceTimersByTimeAsync(0); });
      expect(band(), 'the sign-in frame has no stack: the band in place').not.toBeNull();
      const first = asked(b, '/sessions/csrf');
      Object.defineProperty(document, 'visibilityState', { value: 'hidden', configurable: true });
      await act(async () => { await vi.advanceTimersByTimeAsync(30_000); });
      expect(asked(b, '/sessions/csrf'), 'not while hidden').toBe(first);
      Object.defineProperty(document, 'visibilityState', { value: 'visible', configurable: true });
      await act(async () => { await vi.advanceTimersByTimeAsync(30_000); });
      expect(asked(b, '/sessions/csrf'), 'still out of reach: asked, the band stays').toBe(first + 1);
      expect(band()).not.toBeNull();
      down = false;
      await act(async () => { await vi.advanceTimersByTimeAsync(30_000); });
      expect(asked(b, '/sessions/csrf')).toBe(first + 2);
    } finally {
      delete (document as { visibilityState?: unknown }).visibilityState;
      if (hidden) Object.defineProperty(Document.prototype, 'visibilityState', hidden);
      vi.useRealTimers();
    }
    await signInPage();
    expect(band()).toBeNull();
    const settledAt = asked(b, '/sessions/csrf');
    await new Promise((r) => setTimeout(r, 20));
    expect(asked(b, '/sessions/csrf'), 'answered: no more half-minute questions').toBe(settledAt);
  });

  it('the minute\'s check and the half-minute retry overlapping: one question goes out, the one still out is not dropped', async () => {
    let mode: 'ok' | 'offline' | 'hang' = 'ok';
    const b = backend({ handle: (s) => (mode === 'offline' && s.path === '/sessions/csrf' ? 'offline' : undefined) });
    let questions = 0;
    const fetcher = ((input: RequestInfo | URL, init?: RequestInit) => {
      if (!String(input).endsWith('/sessions/csrf')) return b.fetcher(input, init);
      questions += 1;
      return mode === 'hang'
        ? new Promise<Response>((_resolve, reject) => { init!.signal!.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError'))); })
        : b.fetcher(input, init);
    }) as typeof fetch;
    const t = tabs();
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'Date'] });
    try {
      renderApp({ fetcher, sessionChannel: t.factory });
      await act(async () => { await vi.advanceTimersByTimeAsync(0); });
      expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
      await act(async () => { await vi.advanceTimersByTimeAsync(20_000); });
      mode = 'offline';
      await act(async () => { t.post({ type: 'signedIn', userId: USER_ID }); await vi.advanceTimersByTimeAsync(0); });
      expect(band(), 'out of reach at 20s: the half-minute retry runs (50s, 80s)').not.toBeNull();
      mode = 'hang';
      const before = questions;
      await act(async () => { await vi.advanceTimersByTimeAsync(30_000); }); // 50s: the retry asks, no answer yet
      expect(questions, 'the half-minute retry asked').toBe(before + 1);
      await act(async () => { await vi.advanceTimersByTimeAsync(11_000); }); // 60s: the minute's check, the retry's question still out
      expect(questions, 'the minute\'s check waits for the question still out').toBe(before + 1);
    } finally {
      vi.useRealTimers();
    }
  });
});

describe('[5th review M2] another tab\'s “signed out” is about the session this tab was in as it heard it', () => {
  /** Another tab signed out (a plain sign-out: no word, the landing at once), heard while the cookie cannot be asked. */
  async function signOutHeardUnanswered() {
    let down = false;
    let revoked: string | null = null;
    const done: Done = {};
    const b = withWrites({ handle: (s) => (down && s.path === '/sessions/csrf' ? 'offline'
      : revoked && s.path !== '/sessions/web' ? { status: 401, body: { ...errorBody('SESSION_REVOKED'), reason: revoked } } : undefined) });
    const t = tabs();
    renderApp({ fetcher: b.fetcher, sessionChannel: t.factory, children: <Page done={done} /> });
    await admin();
    down = true;
    await t.say({ type: 'signedOut', userId: USER_ID, notice: null });
    await screen.findByText(T('web.conn.unreachableB'));
    expect(screen.getByRole('navigation', { name: '관리 메뉴' }), 'not followed on the message alone').toBeTruthy();
    return { b, t, up: () => { down = false; }, revoke: (reason: string) => { revoked = reason; } };
  }

  it('the same account signed in again elsewhere, unseen here, and that session removed from the phone: the cookie\'s word (removed), not the old message\'s quiet landing', async () => {
    const s = await signOutHeardUnanswered();
    // Signed in again in another tab, which this one did not get to see (no answer); that session was then removed from the phone.
    s.b.state.signedIn = true;
    s.revoke('DEVICE_REMOVED');
    s.up();
    await pressWrite(); // the next request is told 401, the cookie asked anew: SESSION_REVOKED DEVICE_REMOVED
    expect(await screen.findByRole('alertdialog', { name: T('web.end.removed') })).toBeTruthy();
    await new Promise((r) => setTimeout(r, 30));
    expect(leftTo, 'the dialog first, then the landing').toEqual([]);
    expect(s.t.sent, 'the other tabs are told why').toEqual([{ type: 'signedOut', userId: USER_ID, notice: 'web.end.removed' }]);
    fireEvent.click(screen.getByRole('button', { name: T('common.ok') }));
    await waitFor(() => expect(leftTo).toEqual(['/']));
  });

  it('another tab signed in after that message (heard, not answered): the message is dropped — a later plain “no session” asks to sign in again, it does not leave', async () => {
    const s = await signOutHeardUnanswered();
    s.b.state.signedIn = true; // the newer session…
    await s.t.say({ type: 'signedIn', userId: USER_ID }); // …heard, but the cookie still cannot be asked
    s.b.state.signedIn = false; // …and it ran out
    s.up();
    await pressWrite();
    expect(await screen.findByRole('dialog', { name: '다시 로그인해 주세요' })).toBeTruthy();
    await new Promise((r) => setTimeout(r, 30));
    expect(leftTo).toEqual([]);
    expect(screen.queryByRole('alertdialog')).toBeNull();
  });

  it('the cookie then shows a session (the message was older): dropped — a later plain “no session” asks to sign in again', async () => {
    const s = await signOutHeardUnanswered();
    s.up();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'stream says revoked' })); await tick(); });
    await waitFor(() => expect(screen.queryByText(T('web.conn.unreachableB'))).toBeNull());
    s.b.state.signedIn = false;
    await pressWrite();
    expect(await screen.findByRole('dialog', { name: '다시 로그인해 주세요' })).toBeTruthy();
    await new Promise((r) => setTimeout(r, 30));
    expect(leftTo).toEqual([]);
  });

  it('the session it was about, and the cookie gives no word of its own: followed with that tab\'s (a plain sign-out — the landing at once)', async () => {
    const s = await signOutHeardUnanswered();
    s.b.state.signedIn = false;
    s.up();
    await pressWrite();
    await waitFor(() => expect(leftTo).toEqual(['/']));
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(screen.queryByRole('dialog', { name: '다시 로그인해 주세요' })).toBeNull();
    expect(s.t.sent, 'it does not echo').toEqual([]);
  });
});
