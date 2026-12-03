// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { newIdempotencyKey } from '../api';
import { backend, errorBody, leftTo, OTHER_USER, renderApp, tokens, USER_ID } from '../test/backend';
import '../test/dom';
import { SignInError } from './googleSignIn';
import { useSession } from './SessionProvider';
import type { ChannelLike } from '../ringing/leader';
import { knownSignedOut, sessionHint, setSessionHint } from './sessionHint';

const signInButton = () => screen.getByRole('button', { name: 'Google로 계속하기' });

async function signInPage() {
  return screen.findByRole('heading', { level: 1, name: 'Larmu 로그인' });
}

describe('W1 sign-in', () => {
  it('without a cookie session shows sign-in; 16+ first, then Google → POST /sessions/web → the app', async () => {
    window.history.replaceState(null, '', '/schedules?view=calendar');
    const { fetcher, seen } = backend({ signedIn: false });
    const source = tokens();
    renderApp({ fetcher, tokenSource: source });
    await signInPage();
    expect(document.title).toBe('Larmu 로그인');
    expect(screen.queryByRole('navigation', { name: '관리 메뉴' })).toBeNull(); // only the public footer's links
    // PRD rev 9 (user decision 2026-11-29): no age check — Google at once.
    expect(screen.queryByRole('checkbox')).toBeNull();
    expect(screen.queryByText(/16/)).toBeNull();
    expect(signInButton()).toHaveProperty('disabled', false);
    await act(async () => { fireEvent.click(signInButton()); });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(source.calls).toBe(1);
    const post = seen.find((r) => r.path === '/sessions/web')!;
    expect(post.body).toEqual({ idToken: 'id-token' }); // jsdom's user agent names no browser: no deviceName
    expect(post.headers['X-CSRF-Token']).toBeUndefined();
    // The page and its query survive signing in; focus goes to the page heading.
    expect(window.location.pathname + window.location.search).toBe('/schedules?view=calendar');
    await waitFor(() => expect(document.activeElement).toBe(screen.getByRole('heading', { level: 1, name: '일정' })));
    // The web keeps no token: nothing in web storage but the one-word hint that this browser is signed in (web-check bug 10),
    // no readable cookie set by the web.
    expect(Object.keys(localStorage)).toEqual(['larmu.session']);
    expect(sessionHint()).toBe('in');
    expect(sessionStorage.length).toBe(0);
    expect(document.cookie).toBe('');
  });

  it('[Codex H2] the app asks the cookie at start and before making a session, whatever the hint says (it is the landing\'s)', async () => {
    setSessionHint('out'); // fresh: the landing would not ask
    window.history.replaceState(null, '', '/schedules');
    const { fetcher, seen } = backend({ signedIn: false });
    renderApp({ fetcher, tokenSource: tokens() });
    await signInPage();
    expect(seen.filter((r) => r.path === '/sessions/csrf'), 'asked at start').toHaveLength(1);
    await act(async () => { fireEvent.click(signInButton()); });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(seen.filter((r) => r.path === '/sessions/csrf').length, 'and right before making a session').toBeGreaterThanOrEqual(2);
    expect(sessionHint()).toBe('in');
    // Signed out here: known again.
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '로그아웃' })); });
    await waitFor(() => expect(sessionHint()).toBe('out'));
  });

  it('[Codex H2] a sign-in whose profile read got no answer still leaves `in` (the cookie is set): the landing asks, the app finds it', async () => {
    setSessionHint('out');
    window.history.replaceState(null, '', '/schedules');
    let profileDown = true;
    const b = backend({ signedIn: false, handle: (s) => (s.path === '/account/profile' && profileDown ? 'offline' : undefined) });
    renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
    await signInPage();
    await act(async () => { fireEvent.click(signInButton()); });
    expect(await screen.findByText('로그인하지 못했어요. 잠시 뒤 다시 시도하세요.')).toBeTruthy();
    expect(b.seen.filter((r) => r.path === '/sessions/web')).toHaveLength(1);
    expect(sessionHint(), 'the session answer set the cookie').toBe('in');
    expect(knownSignedOut(), 'so the landing asks').toBe(false);
    // The next page load at /schedules (from the landing, or typed in): the cookie is asked — even under a stale `out` — and found.
    cleanup();
    profileDown = false;
    setSessionHint('out');
    renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(sessionHint()).toBe('in');
  });

  it('[Codex H2] the first check\'s late 401 does not undo another tab\'s sign-in this tab followed meanwhile', async () => {
    window.history.replaceState(null, '', '/schedules');
    const b = backend({ signedIn: false });
    let release!: () => void;
    const gate = new Promise<void>((r) => { release = r; });
    let held = false;
    const fetcher = (async (input: RequestInfo | URL, init?: RequestInit) => {
      const answer = b.fetcher(input, init); // answered as the server is when asked: no session yet
      if (!held && String(input).endsWith('/sessions/csrf')) { held = true; await gate; }
      return answer;
    }) as typeof fetch;
    let channel: ChannelLike | null = null;
    renderApp({ fetcher, tokenSource: tokens(), sessionChannel: () => (channel = { onmessage: null, postMessage: () => {}, close() {} }) });
    await waitFor(() => expect(held && channel?.onmessage).toBeTruthy());
    b.state.signedIn = true; // another tab signed in, and tells this one (W13)
    await act(async () => {
      channel!.onmessage?.({ data: { type: 'signedIn', userId: USER_ID } } as MessageEvent);
      await new Promise((r) => setTimeout(r, 0));
    });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    await act(async () => { release(); await gate; await new Promise((r) => setTimeout(r, 0)); });
    expect(screen.getByRole('navigation', { name: '관리 메뉴' })).toBeTruthy();
    expect(screen.queryByRole('heading', { level: 1, name: 'Larmu 로그인' })).toBeNull();
    expect(sessionHint()).toBe('in');
  });

  it.each([
    ['no network', () => 'offline' as const],
    ['a proxy\'s 502 page', () => ({ status: 502, body: '<html>bad gateway</html>', headers: { 'Content-Type': 'text/html' } })],
    ['a 401 that is not the API\'s (HTML)', () => ({ status: 401, body: '<html>who?</html>', headers: { 'Content-Type': 'text/html' } })],
    ['a 503 from the API', () => ({ status: 503, body: errorBody('UNAVAILABLE') })],
  ])('[Codex H2] %s at start says nothing about the session: the hint stays as it was', async (_name, answer) => {
    setSessionHint('in');
    window.history.replaceState(null, '', '/schedules');
    const { fetcher, seen } = backend({ handle: (s) => (s.path === '/sessions/csrf' ? answer() : undefined) });
    renderApp({ fetcher, tokenSource: tokens() });
    await signInPage();
    expect(seen.filter((r) => r.path === '/sessions/csrf').length).toBeGreaterThanOrEqual(1);
    expect(sessionHint()).toBe('in');
  });

  it('[Codex H2] the API\'s own 401 is “signed out”, but not over a sign-in another tab made after the probe went out', async () => {
    window.history.replaceState(null, '', '/schedules');
    const plain = backend({ signedIn: false });
    renderApp({ fetcher: plain.fetcher, tokenSource: tokens() });
    await signInPage();
    await waitFor(() => expect(sessionHint()).toBe('out'));
    cleanup();
    localStorage.clear();

    const b = backend({ signedIn: false });
    let release!: () => void;
    const gate = new Promise<void>((r) => { release = r; });
    let asked = false;
    const fetcher = (async (input: RequestInfo | URL, init?: RequestInit) => {
      if (String(input).endsWith('/sessions/csrf') && !asked) { asked = true; await gate; }
      return b.fetcher(input, init);
    }) as typeof fetch;
    renderApp({ fetcher, tokenSource: tokens() });
    await waitFor(() => expect(asked).toBe(true));
    setSessionHint('in'); // another tab signed in while this probe was on its way
    await act(async () => { release(); await gate; });
    await signInPage();
    await act(async () => { await new Promise((r) => setTimeout(r, 0)); });
    expect(sessionHint(), 'the late 401 was asked before that sign-in').toBe('in');
  });

  it('without the hint (an older version, storage cleared) the cookie session is asked about as before', async () => {
    window.history.replaceState(null, '', '/schedules');
    const { fetcher, seen } = backend();
    renderApp({ fetcher, tokenSource: tokens() });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(seen.filter((r) => r.path === '/sessions/csrf')).toHaveLength(1);
    expect(sessionHint()).toBe('in');
  });

  it('names this browser’s device row at sign-in (S1-d3 deviceName, made from the user agent each time)', async () => {
    const real = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(navigator), 'userAgent')!;
    Object.defineProperty(navigator, 'userAgent', { configurable: true,
      get: () => 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36' });
    try {
      window.history.replaceState(null, '', '/schedules');
      const { fetcher, seen } = backend({ signedIn: false });
      renderApp({ fetcher, tokenSource: tokens() });
      await signInPage();
      await act(async () => { fireEvent.click(signInButton()); });
      await screen.findByRole('navigation', { name: '관리 메뉴' });
      expect(seen.find((r) => r.path === '/sessions/web')!.body).toEqual({ idToken: 'id-token', deviceName: 'Chrome (Windows)' });
      expect(Object.keys(localStorage), 'not stored (only the signed-in hint)').toEqual(['larmu.session']);
    } finally {
      delete (navigator as { userAgent?: string }).userAgent;
      Object.defineProperty(Object.getPrototypeOf(navigator), 'userAgent', real);
    }
  });

  it('an existing cookie session goes straight in (csrf + profile)', async () => {
    window.history.replaceState(null, '', '/devices');
    const { fetcher, seen } = backend({ signedIn: true });
    const source = tokens();
    renderApp({ fetcher, tokenSource: source });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    expect(seen.slice(0, 2).map((r) => r.path)).toEqual(['/sessions/csrf', '/account/profile']);
    expect(source.calls).toBe(0);
    expect(screen.getByText('지민')).toBeTruthy();
    expect(screen.getByText('ji•••@example.com')).toBeTruthy();
  });

  type Case = [string, () => string | SignInError, { status: number; body: unknown } | undefined, string];
  const failures: Case[] = [
    ['account being deleted', () => 'id-token', { status: 403, body: errorBody('ACCOUNT_DELETION_PENDING') }, '삭제 중이라'],
    ['popup blocked', () => new SignInError('popupBlocked'), undefined, '팝업을 허용하고'],
    ['Firebase not configured', () => new SignInError('unavailable'), undefined, '로그인 설정이 없어'],
    ['server error', () => 'id-token', { status: 500, body: errorBody('INTERNAL') }, '로그인하지 못했어요'],
  ];
  it.each(failures)('%s → explained on the page, still signed out', async (_name, token, answer, text) => {
    const { fetcher } = backend({ signedIn: false, handle: (s) => (answer && s.path === '/sessions/web' ? answer : undefined) });
    renderApp({ fetcher, tokenSource: tokens(token) });
    await signInPage();
    await act(async () => { fireEvent.click(signInButton()); });
    expect((await screen.findByRole('alert')).textContent).toContain(text);
    expect(screen.queryByRole('navigation', { name: '관리 메뉴' })).toBeNull(); // only the public footer's links
  });

  it('closing the Google window is not an error; offline never opens it', async () => {
    const { fetcher, seen } = backend({ signedIn: false });
    const source = tokens(() => new SignInError('cancelled'));
    renderApp({ fetcher, tokenSource: source });
    await signInPage();
    await act(async () => { fireEvent.click(signInButton()); });
    expect(screen.queryByRole('alert')).toBeNull();
    expect(seen.some((r) => r.path === '/sessions/web')).toBe(false);

    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    try {
      await act(async () => { fireEvent.click(signInButton()); });
      expect((await screen.findByRole('alert')).textContent).toBe('로그인하려면 연결이 필요해요');
      expect(source.calls).toBe(1);
    } finally {
      Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
    }
  });

  it('sign out → POST /sessions/revoke, then the landing (web-simple: not the sign-in page)', async () => {
    const { fetcher, seen } = backend();
    renderApp({ fetcher });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '로그아웃' })); });
    await waitFor(() => expect(leftTo).toEqual(['/']));
    expect(seen.find((r) => r.path === '/sessions/revoke')?.method).toBe('POST');
    expect(screen.queryByRole('alertdialog')).toBeNull();
  });
});

/** Fires one write through the session's client (as a page would) and exposes its answer. */
function Writer({ onDone }: { onDone(ok: boolean, code?: string): void }) {
  const { api, state } = useSession();
  if (state.status !== 'signedIn') return null;
  return (
    <button type="button" onClick={async () => {
      const r = await api.revokeConsent('7c9e6679-7425-40de-944b-e07fc1f90ae7', { type: 'DISMISS' }, writeKey);
      onDone(r.ok, r.ok ? undefined : r.code);
    }}>write</button>
  );
}
const writeKey = newIdempotencyKey();
const participationAnswer = {
  alarmId: '7c9e6679-7425-40de-944b-e07fc1f90ae7', userId: USER_ID, optedIn: true, revision: '2', snoozeMinutes: 9, dismissScope: 'SELF_DEVICES',
  snoozeScope: 'SELF_DEVICES', allowRemoteDismiss: false, allowRemoteSnooze: false, dismissConsentEpoch: '2', snoozeConsentEpoch: '1',
};

describe('W1 401 → sign in again', () => {
  function setup(signInAs = () => USER_ID) {
    let expired = true;
    const done: { ok?: boolean; code?: string } = {};
    const b = backend({
      signInAs,
      handle: (s) => {
        if (s.path.endsWith('/consents/revoke')) {
          if (expired) return { status: 401, body: errorBody('UNAUTHENTICATED') };
          return { body: participationAnswer };
        }
        if (s.path === '/sessions/web') { expired = false; return undefined; }
        return undefined;
      },
    });
    renderApp({ fetcher: b.fetcher, children: <Writer onDone={(ok, code) => { done.ok = ok; done.code = code; }} /> });
    return { ...b, done };
  }

  it('asks in a dialog; the same account repeats the write once with the same key', async () => {
    const { seen, done } = setup();
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); });
    const dialog = await screen.findByRole('dialog', { name: '다시 로그인해 주세요' });
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: 'Google로 다시 로그인' })); });
    await waitFor(() => expect(done.ok).toBe(true));
    const writes = seen.filter((r) => r.path.endsWith('/consents/revoke'));
    expect(writes).toHaveLength(2);
    expect(writes.map((w) => w.headers['Idempotency-Key'])).toEqual([writeKey, writeKey]);
    // The repeat carries the new session's CSRF token, not the old one.
    expect(writes[1].headers['X-CSRF-Token']).toBe('csrf-1');
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  });

  it('another account: the write is not repeated and the page starts over for that account', async () => {
    const { seen, done } = setup(() => OTHER_USER);
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); });
    const dialog = await screen.findByRole('dialog');
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: 'Google로 다시 로그인' })); });
    await waitFor(() => expect(done.ok).toBe(false));
    expect(done.code).toBe('UNAUTHENTICATED');
    expect(seen.filter((r) => r.path.endsWith('/consents/revoke'))).toHaveLength(1);
    expect(await screen.findByText('태오')).toBeTruthy();
    expect(screen.getByText('다른 계정으로 로그인했어요. 그 계정으로 처음부터 불러와요.')).toBeTruthy();
  });

  it('“later” ends the session: the landing', async () => {
    const { done } = setup();
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); });
    const dialog = await screen.findByRole('dialog');
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '나중에 할게요' })); });
    await waitFor(() => expect(done.ok).toBe(false));
    await waitFor(() => expect(leftTo).toEqual(['/'])); // web-simple: the landing, never the sign-in page on the way
    expect(screen.queryByRole('heading', { name: 'Larmu 로그인' })).toBeNull();
  });
});

describe('review alt2 [M1] — no re-login loop on the session endpoints', () => {
  it('during “sign in again” a 401 INVALID_ID_TOKEN from /sessions/web is reported, the dialog stays usable', async () => {
    const done: { ok?: boolean } = {};
    const b = backend({
      handle: (s) => {
        if (s.path.endsWith('/consents/revoke')) return { status: 401, body: errorBody('UNAUTHENTICATED') };
        if (s.path === '/sessions/web') return { status: 401, body: errorBody('INVALID_ID_TOKEN') };
        return undefined;
      },
    });
    renderApp({ fetcher: b.fetcher, children: <Writer onDone={(ok) => { done.ok = ok; }} /> });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); });
    const dialog = await screen.findByRole('dialog', { name: '다시 로그인해 주세요' });
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: 'Google로 다시 로그인' })); });
    expect((await within(dialog).findByRole('alert')).textContent).toBe('로그인하지 못했어요. 잠시 뒤 다시 시도하세요.');
    expect(b.seen.filter((r) => r.path === '/sessions/web')).toHaveLength(1);
    const later = within(dialog).getByRole('button', { name: '나중에 할게요' }) as HTMLButtonElement;
    expect(later.disabled).toBe(false);
    expect((within(dialog).getByRole('button', { name: 'Google로 다시 로그인' }) as HTMLButtonElement).disabled).toBe(false);
    await act(async () => { fireEvent.click(later); });
    await waitFor(() => expect(done.ok).toBe(false));
    await waitFor(() => expect(leftTo).toEqual(['/']));
  });

  it('during “sign in again” a 401 on the profile after the session answer does not wait on itself', async () => {
    let signedInAgain = false;
    const b = backend({
      handle: (s) => {
        if (s.path.endsWith('/consents/revoke')) return { status: 401, body: errorBody('UNAUTHENTICATED') };
        if (s.path === '/sessions/web') { signedInAgain = true; return undefined; }
        if (s.path === '/account/profile' && signedInAgain) return { status: 401, body: errorBody('UNAUTHENTICATED') };
        return undefined;
      },
    });
    renderApp({ fetcher: b.fetcher, children: <Writer onDone={() => {}} /> });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'write' })); });
    const dialog = await screen.findByRole('dialog');
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: 'Google로 다시 로그인' })); });
    expect((await within(dialog).findByRole('alert')).textContent).toBe('로그인하지 못했어요. 잠시 뒤 다시 시도하세요.');
    expect((within(dialog).getByRole('button', { name: '나중에 할게요' }) as HTMLButtonElement).disabled).toBe(false);
  });

  it('signing out after the session already ended goes to the landing without asking to sign in again', async () => {
    const b = backend({ handle: (s) => (s.path === '/sessions/revoke' ? { status: 401, body: errorBody('UNAUTHENTICATED') } : undefined) });
    renderApp({ fetcher: b.fetcher });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '로그아웃' })); });
    await waitFor(() => expect(leftTo).toEqual(['/']));
    expect(screen.queryByRole('dialog')).toBeNull();
  });
});
