// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { backend, errorBody, leftTo, renderApp, tokens } from '../test/backend';
import '../test/dom';
import { translate } from '../i18n/strings';
import { PRIVACY_VERSION, TERMS_VERSION } from './policy';
import { suggestedDisplayName } from './displayName';

const signIn = async () => {
  await screen.findByRole('heading', { level: 1, name: 'Larmu 로그인' });
  await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Google로 계속하기' })); });
};

describe('web sign-up (user decision 2026-10-23): Google → enroll → session (no age check, PRD rev 9)', () => {
  it('a Google account without Larmu: create it here with the Google name, then the session; one Google sign-in', async () => {
    window.history.replaceState(null, '', '/schedules');
    const b = backend({ signedIn: false, enrolled: false });
    const source = tokens(() => 'id-token', '  김지민\n ');
    renderApp({ fetcher: b.fetcher, tokenSource: source });
    await signIn();
    const panel = (await screen.findByRole('heading', { name: '계정 만들기' })).closest('section')!;
    // web-simple: the name field, the terms line with its links, and the buttons — no plan line or explanations.
    expect(within(panel).queryByText(translate('ko', 'plan.freeLine', { devices: 3, ringers: 1, sessions: 1 }))).toBeNull();
    expect(within(panel).getByRole('link', { name: '이용약관' }).getAttribute('href')).toBe('/terms/');
    expect(within(panel).getByRole('link', { name: '개인정보처리방침' }).getAttribute('href')).toBe('/privacy/');
    // In a new tab: leaving would lose the Google sign-in, the name typed here and an invite token kept only in memory (review 2).
    for (const name of ['이용약관', '개인정보처리방침']) {
      const link = within(panel).getByRole('link', { name });
      expect(link.getAttribute('target')).toBe('_blank');
      expect(link.getAttribute('rel')?.split(' ').sort()).toEqual(['noopener', 'noreferrer']);
    }
    expect(within(panel).getByRole('link', { name: '개인정보처리방침' }).compareDocumentPosition(within(panel).getByRole('button', { name: '계정 만들기' }))
      & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    const name = within(panel).getByRole('textbox', { name: '표시 이름' }) as HTMLInputElement;
    expect(name.value).toBe('김지민'); // Google's name, made to fit the server rule
    expect(b.seen.some((r) => r.path === '/account/enroll')).toBe(false); // nothing created before the person says so
    await act(async () => { fireEvent.click(within(panel).getByRole('button', { name: '계정 만들기' })); });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    const enroll = b.seen.find((r) => r.path === '/account/enroll')!;
    expect(enroll.body).toEqual({
      idToken: 'id-token', termsVersion: TERMS_VERSION, privacyVersion: PRIVACY_VERSION, // no age field (PRD rev 9)
      displayName: '김지민', uiLanguage: 'ko', formatLocale: expect.any(String), displayZoneId: expect.any(String), hourCycle: expect.stringMatching(/^H(12|23)$/),
    });
    expect(enroll.headers['X-CSRF-Token']).toBeUndefined();
    expect(b.seen.filter((r) => r.path === '/sessions/web').map((r) => r.body)).toEqual([{ idToken: 'id-token' }, { idToken: 'id-token' }]);
    expect(source.calls).toBe(1);
    expect(await screen.findByText('계정을 만들었어요')).toBeTruthy();
    expect(Object.keys(localStorage), 'the token was kept in memory only, for this step (the signed-in hint only)').toEqual(['larmu.session']);
  });

  it('no usable Google name: the field asks for one; the server rule is checked first', async () => {
    const b = backend({ signedIn: false, enrolled: false });
    renderApp({ fetcher: b.fetcher, tokenSource: tokens(() => 'id-token', null) });
    await signIn();
    const panel = (await screen.findByRole('heading', { name: '계정 만들기' })).closest('section')!;
    const create = within(panel).getByRole('button', { name: '계정 만들기' });
    fireEvent.click(create);
    expect(await within(panel).findByText('표시 이름을 입력해 주세요')).toBeTruthy();
    fireEvent.change(within(panel).getByRole('textbox'), { target: { value: 'a\u0007b' } });
    fireEvent.click(create);
    expect(await within(panel).findByText('1~40자로, 줄바꿈 같은 제어 문자 없이 입력해 주세요.')).toBeTruthy();
    expect(b.seen.some((r) => r.path === '/account/enroll')).toBe(false);
    fireEvent.change(within(panel).getByRole('textbox'), { target: { value: ' 지윤 ' } });
    await act(async () => { fireEvent.click(create); });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    expect((b.seen.find((r) => r.path === '/account/enroll')!.body as { displayName: string }).displayName).toBe('지윤');
  });

  it('cancel: back to sign-in, nothing created', async () => {
    const b = backend({ signedIn: false, enrolled: false });
    renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
    await signIn();
    const panel = (await screen.findByRole('heading', { name: '계정 만들기' })).closest('section')!;
    fireEvent.click(within(panel).getByRole('button', { name: '취소' }));
    expect(await screen.findByRole('button', { name: 'Google로 계속하기' })).toBeTruthy();
    expect(b.seen.some((r) => r.path === '/account/enroll')).toBe(false);
  });

  it('the Google token got old meanwhile (401): sign in again; an account being deleted: said so', async () => {
    let code = 'INVALID_ID_TOKEN';
    const b = backend({ signedIn: false, enrolled: false,
      handle: (s) => (s.path === '/account/enroll' ? { status: code === 'INVALID_ID_TOKEN' ? 401 : 403, body: errorBody(code) } : undefined) });
    renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
    await signIn();
    { const b = await screen.findByRole('button', { name: '계정 만들기' }); await act(async () => { fireEvent.click(b); }); }
    expect((await screen.findByRole('alert')).textContent).toBe('Google 확인이 오래됐어요. 다시 로그인해 주세요.');
    expect(screen.getByRole('button', { name: 'Google로 계속하기' })).toBeTruthy();
    code = 'ACCOUNT_DELETION_PENDING';
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Google로 계속하기' })); });
    { const b = await screen.findByRole('button', { name: '계정 만들기' }); await act(async () => { fireEvent.click(b); }); }
    expect((await screen.findByRole('alert')).textContent).toBe('이 계정은 삭제 중이라 로그인할 수 없어요.');
  });

  it('Google names are made to fit the server rule (trim, spaces, 40 code points, no control characters)', () => {
    expect(suggestedDisplayName('  Kim   Ji\tmin \n')).toBe('Kim Ji min');
    expect(suggestedDisplayName('😀'.repeat(45))).toBe('😀'.repeat(40));
    expect(suggestedDisplayName('\u0000\u0001')).toBe('');
    expect(suggestedDisplayName(null)).toBe('');
  });
});

describe('session ended in another browser (S1-d connection point, code name confirmed when S1-d merges)', () => {
  it('a 401 saying the session was replaced: no “sign in again” dialog; one dialog says why, then the landing (web-simple)', async () => {
    let replaced = false;
    const b = backend({ handle: (s) => (replaced && s.path !== '/sessions/csrf' ? { status: 401, body: errorBody('SESSION_REVOKED', { reason: 'REPLACED_BY_NEW_WEB_SESSION' }) } : undefined) });
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    replaced = true;
    fireEvent.click(screen.getByRole('link', { name: '기기' }));
    const said = await screen.findByRole('alertdialog', { name: '다른 브라우저에서 로그인해 로그아웃됐어요' });
    expect(screen.queryByRole('dialog', { name: '다시 로그인해 주세요' })).toBeNull();
    await waitFor(() => expect(screen.queryByRole('navigation', { name: '관리 메뉴' })).toBeNull());
    expect(leftTo).toEqual([]); // not before it was read
    await act(async () => { fireEvent.click(within(said).getByRole('button', { name: '확인' })); });
    await waitFor(() => expect(leftTo).toEqual(['/']));
  });

  it.each([
    ['DEVICE_REMOVED', '다른 기기에서 이 브라우저를 로그아웃했어요'],
    ['REMOTE_SIGN_OUT', '모든 기기에서 로그아웃됐어요'],
    ['ACCOUNT_DELETED', '계정 삭제를 시작했어요'],
  ])('[web-check bug 9] %s from another device: why, in one dialog — not “sign in again” over a page left loading', async (reason, title) => {
    let ended = false;
    const b = backend({ handle: (s) => (ended && s.path !== '/sessions/csrf' ? { status: 401, body: errorBody('SESSION_REVOKED', { reason }) } : undefined) });
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher });
    await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
    ended = true;
    fireEvent.click(screen.getByRole('link', { name: '일정' }));
    const said = await screen.findByRole('alertdialog', { name: title });
    expect(screen.queryByRole('dialog', { name: '다시 로그인해 주세요' })).toBeNull();
    await waitFor(() => expect(screen.queryByRole('navigation', { name: '관리 메뉴' })).toBeNull());
    await act(async () => { fireEvent.click(within(said).getByRole('button', { name: '확인' })); });
    await waitFor(() => expect(leftTo).toEqual(['/']));
  });

  it('[web-check bug 9] an idle tab looks at its session when it is shown again', async () => {
    let replaced = false;
    const b = backend({ handle: (s) => (replaced && s.path !== '/sessions/csrf' ? { status: 401, body: errorBody('SESSION_REVOKED', { reason: 'REPLACED_BY_NEW_WEB_SESSION' }) } : undefined) });
    window.history.replaceState(null, '', '/groups');
    vi.useFakeTimers({ toFake: ['Date'] });
    try {
      renderApp({ fetcher: b.fetcher });
      await screen.findByRole('navigation', { name: /^(관리 메뉴|Admin menu)$/ });
      replaced = true;
      vi.setSystemTime(Date.now() + 20_000);
      await act(async () => { window.dispatchEvent(new Event('focus')); });
      await screen.findByRole('alertdialog', { name: '다른 브라우저에서 로그인해 로그아웃됐어요' });
    } finally {
      vi.useRealTimers();
    }
  });
});

describe('FR-031 the signing-in side (PRD revision 8: sign-in limit note, `replaced[]` band)', () => {
  // Matched by key (the wording may change): the free plan's one web sign-in before signing in.
  const NOTE = translate('ko', 'web.login.limit', { n: 1 });
  it('the note names the free plan and what happens past it (FR-031)', () => {
    expect(NOTE).toContain('무료 플랜');
    expect(NOTE).toContain('넘으면');
    expect(translate('en', 'web.login.limit', { n: 1 })).toMatch(/free plan.*1 web sign-in;/);
  });
  const NAMED = translate('ko', 'wso.replaced', { name: '회사 PC' });
  function signInWith(replaced: unknown) {
    const b = backend({ signedIn: false, webSession: { replaced } });
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher });
  }
  async function signInHere() {
    await screen.findByRole('heading', { level: 1, name: 'Larmu 로그인' });
    expect(screen.getByText(NOTE)).toBeTruthy(); // before signing in
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Google로 계속하기' })); });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
  }

  it('the previous browser by name, and that its backup ringing is off; “확인” closes it, it stays across pages until then', async () => {
    signInWith([{ deviceName: '회사 PC', lastSeenAt: '2026-10-23T09:00:00Z', wasRinging: true }]);
    await signInHere();
    const band = await screen.findByText(NAMED);
    expect(band.closest('[role="status"]')!.textContent).toContain(translate('ko', 'wso.replacedRinger'));
    fireEvent.click(screen.getByRole('link', { name: '기기' }));
    await screen.findByRole('heading', { level: 1, name: '기기' });
    expect(screen.getByText(NAMED)).toBeTruthy();
    fireEvent.click(within(band.closest('[role="status"]') as HTMLElement).getByRole('button', { name: '확인' }));
    await waitFor(() => expect(screen.queryByText(NAMED)).toBeNull());
  });

  it('[Codex fix2 M2] none named: “다른 브라우저”; not ringing: nothing about ringing — still a band that stays until “확인”, not a toast', async () => {
    signInWith([{ wasRinging: false }, { wasRinging: false }]);
    await signInHere();
    const text = translate('ko', 'wso.replacedAnon');
    const band = (await screen.findByText(text)).closest('.wband') as HTMLElement;
    expect(band.closest('.band-slot')).toBeTruthy();
    expect(band.textContent).not.toContain(translate('ko', 'wso.replacedRinger'));
    fireEvent.click(screen.getByRole('link', { name: '기기' }));
    await screen.findByRole('heading', { level: 1, name: '기기' });
    await act(async () => { await new Promise((r) => setTimeout(r, 50)); });
    expect(screen.getAllByText(text)).toHaveLength(1);
    fireEvent.click(within(screen.getByText(text).closest('.wband') as HTMLElement).getByRole('button', { name: '확인' }));
    await waitFor(() => expect(screen.queryByText(text)).toBeNull());
  });

  it('[W6 · R2] a named and a nameless browser: the name and how many more', async () => {
    signInWith([{ deviceName: '회사 PC', wasRinging: false }, { wasRinging: false }]);
    await signInHere();
    expect(await screen.findByText(translate('ko', 'wso.replaced', { name: translate('ko', 'web.nameAndMore', { name: '회사 PC', n: 1 }) }))).toBeTruthy();
  });

  it('nothing replaced: no band', async () => {
    signInWith([]);
    await signInHere();
    await screen.findByRole('heading', { level: 1, name: '그룹' });
    expect(screen.queryByText(translate('ko', 'wso.replacedAnon'))).toBeNull();
    expect(document.querySelector('.wband')).toBeNull();
  });
});
