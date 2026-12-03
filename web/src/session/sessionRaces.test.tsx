// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { newIdempotencyKey, REQUEST_TIMEOUT_MS } from '../api';
import { translate } from '../i18n/strings';
import type { ChannelLike } from '../ringing/leader';
import { backend, errorBody, leftTo, OTHER_USER, renderApp, tokens, USER_ID } from '../test/backend';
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
 * the test lets it go ([n]: which request to that path this is, from 1).
 */
function gated(b: ReturnType<typeof backend>, hold: (path: string, n: number, method: string) => boolean) {
  const held: { path: string; go(): Promise<void> }[] = [];
  const counts = new Map<string, number>();
  const fetcher = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const path = new URL(String(input), 'https://larmu.test').pathname.replace(/^\/api\/v1/, '');
    const n = (counts.get(path) ?? 0) + 1;
    counts.set(path, n);
    const answer = b.fetcher(input, init);
    if (hold(path, n, init?.method ?? 'GET')) {
      await new Promise<void>((open) => { held.push({ path, go: () => act(async () => { open(); await tick(); }) }); });
    }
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
function Page({ done }: { done: { ok?: boolean; code?: string } }) {
  const { api, state, sessionEnded } = useSession();
  if (state.status !== 'signedIn') return null;
  return (
    <>
      <button type="button" onClick={async () => {
        const r = await api.revokeConsent('7c9e6679-7425-40de-944b-e07fc1f90ae7', { type: 'DISMISS' }, writeKey);
        done.ok = r.ok;
        done.code = r.ok ? undefined : r.code;
      }}>write</button>
      <button type="button" onClick={() => sessionEnded('REPLACED_BY_NEW_WEB_SESSION')}>stream says replaced</button>
    </>
  );
}
/** The write is answered while signed in; everything is 401 (the cookie's answer too) while not. */
const withWrites = (o: Parameters<typeof backend>[0] = {}) => {
  const b = backend({ ...o, handle: (s) => o.handle?.(s) ?? (s.path === WRITE && b.state.signedIn ? { body: participation } : undefined) });
  return b;
};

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

describe('a 401 is about the session its request carried', () => {
  it.each([
    ['this tab already followed the sign-in', true],
    ['this tab has not heard of it yet', false],
  ])('a request\'s 401 older than another tab\'s new sign-in (%s): no “sign in again”, it repeats once in the session the browser has now', async (_name, heard) => {
    const done: { ok?: boolean; code?: string } = {};
    const b = withWrites();
    const g = gated(b, (path, n) => path === WRITE && n === 1);
    const t = tabs();
    renderApp({ fetcher: g.fetcher, sessionChannel: t.factory, children: <Page done={done} /> });
    await admin();
    b.state.signedIn = false; // the session ran out
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); await tick(); });
    expect(g.held).toHaveLength(1); // 401, on its way
    b.state.signedIn = true; // another tab signed in again
    if (heard) await t.say({ type: 'signedIn', userId: USER_ID });
    await g.held[0].go();
    await waitFor(() => expect(done.ok).toBe(true));
    expect(screen.queryByRole('dialog')).toBeNull();
    const writes = b.seen.filter((r) => r.path === WRITE);
    expect(writes.map((w) => w.headers['Idempotency-Key'])).toEqual([writeKey, writeKey]);
    expect(leftTo).toEqual([]);
  });

  it('“replaced by another browser”, said of a session this browser no longer uses: no dialog, no landing, nothing forgotten, no tab told', async () => {
    localStorage.setItem('larmu.ring.on.' + USER_ID, 'row-1');
    const done: { ok?: boolean; code?: string } = {};
    let replaced = false;
    const b = withWrites({ handle: (s) => (replaced && s.path === WRITE ? { status: 401, body: errorBody('SESSION_REVOKED', { reason: 'REPLACED_BY_NEW_WEB_SESSION' }) } : undefined) });
    const g = gated(b, (path, n) => path === WRITE && n === 1);
    const t = tabs();
    renderApp({ fetcher: g.fetcher, sessionChannel: t.factory, children: <Page done={done} /> });
    await admin();
    replaced = true; // the old session's answer to a write already on its way…
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); await tick(); });
    replaced = false; // …while the cookie is the new session's (this browser's own new sign-in, another tab)
    await g.held[0].go();
    await waitFor(() => expect(done.ok).toBe(true));
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(leftTo).toEqual([]);
    expect(localStorage.getItem('larmu.ring.on.' + USER_ID)).toBe('row-1');
    expect(t.sent).toEqual([]);
    expect(sessionHint()).toBe('in');
  });

  it('the cookie has no session either: the 401 is news — why, in one dialog (the cookie\'s own word), as before', async () => {
    const done: { ok?: boolean; code?: string } = {};
    let replaced = false;
    const b = withWrites({ handle: () => (replaced ? { status: 401, body: errorBody('SESSION_REVOKED', { reason: 'REPLACED_BY_NEW_WEB_SESSION' }) } : undefined) });
    renderApp({ fetcher: b.fetcher, children: <Page done={done} /> });
    await admin();
    replaced = true;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); });
    expect(await screen.findByRole('alertdialog', { name: T('web.end.replaced') })).toBeTruthy();
    await waitFor(() => expect(done.ok).toBe(false));
    expect(b.seen.filter((r) => r.path === WRITE), 'not repeated').toHaveLength(1);
    expect(sessionHint()).toBe('out');
  });

  it('the cookie cannot be asked (no answer): the 401 stands as it came', async () => {
    const done: { ok?: boolean; code?: string } = {};
    let down = false;
    const b = withWrites({ handle: (s) => (down && s.path === '/sessions/csrf' ? 'offline' : undefined) });
    renderApp({ fetcher: b.fetcher, children: <Page done={done} /> });
    await admin();
    b.state.signedIn = false;
    down = true;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); });
    expect(await screen.findByRole('dialog', { name: '다시 로그인해 주세요' })).toBeTruthy();
    expect(sessionHint(), 'nothing learned about the session').toBe('in');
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
    expect(b.seen.filter((r) => r.path !== '/sessions/csrf' && r.path !== '/account/profile').length).toBeGreaterThan(1);
    expect(asked(b, '/sessions/csrf') - before).toBe(1);
  });

  it('the event stream\'s “revoked” is about the session it was opened with: with a session in the cookie nothing ends; without, the cookie says why', async () => {
    const done: { ok?: boolean; code?: string } = {};
    let replaced = false;
    const b = withWrites({ handle: () => (replaced ? { status: 401, body: errorBody('SESSION_REVOKED', { reason: 'REPLACED_BY_NEW_WEB_SESSION' }) } : undefined) });
    renderApp({ fetcher: b.fetcher, children: <Page done={done} /> });
    await admin();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'stream says replaced' })); await tick(); });
    await settle();
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
    replaced = true;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'stream says replaced' })); });
    expect(await screen.findByRole('alertdialog', { name: T('web.end.replaced') })).toBeTruthy();
  });

  it('the stream said why and the cookie cannot be asked: what the stream said stands', async () => {
    const done: { ok?: boolean; code?: string } = {};
    let down = false;
    const b = withWrites({ handle: (s) => (down && s.path === '/sessions/csrf' ? 'offline' : undefined) });
    renderApp({ fetcher: b.fetcher, children: <Page done={done} /> });
    await admin();
    down = true;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'stream says replaced' })); });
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
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '로그아웃' })); });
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

  it('another tab\'s “signed out” and the cookie cannot be asked: followed, with that tab\'s word', async () => {
    let down = false;
    const b = backend({ handle: (s) => (down && s.path === '/sessions/csrf' ? 'offline' : undefined) });
    const t = tabs();
    renderApp({ fetcher: b.fetcher, sessionChannel: t.factory });
    await admin();
    down = true;
    await t.say({ type: 'signedOut', userId: USER_ID, notice: 'web.sessionReplaced' });
    expect(await screen.findByRole('alertdialog', { name: T('web.end.replaced') })).toBeTruthy();
    expect(t.sent, 'it does not echo').toEqual([]);
  });

  it('another tab\'s “signed out” and the cookie\'s answer does not come: followed after 3 s, not kept signed in by a hung request', async () => {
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
      await act(async () => { t.post({ type: 'signedOut', userId: USER_ID, notice: null }); await vi.advanceTimersByTimeAsync(2_900); });
      expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
      await act(async () => { await vi.advanceTimersByTimeAsync(200); });
      expect(screen.queryByRole('navigation', { name: '관리 메뉴' })).toBeNull();
      await act(async () => { await vi.advanceTimersByTimeAsync(3_000); }); // the landing waits as long again for the question the end asked again
      expect(leftTo).toEqual(['/']);
    } finally {
      vi.useRealTimers();
    }
  });

  it('a sign-out whose answer comes after another tab\'s sign-in does not leave `out` behind: the cookie is asked, the page stays', async () => {
    const b = backend();
    const g = gated(b, (path) => path === '/sessions/revoke');
    renderApp({ fetcher: g.fetcher });
    await admin();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '로그아웃' })); await tick(); });
    expect(g.held).toHaveLength(1); // the server ended the session; its answer is on its way
    await new Promise((r) => setTimeout(r, 5));
    await otherTabSignedIn(b, { heard: false }); // signed in again elsewhere before it arrives
    await g.held[0].go();
    await admin();
    await new Promise((r) => setTimeout(r, 30));
    expect(leftTo).toEqual([]);
    expect(sessionHint()).toBe('in');
  });
});
