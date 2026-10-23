// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { backend, errorBody, renderApp, tokens } from '../test/backend';
import '../test/dom';
import { AGE_POLICY_VERSION, PRIVACY_VERSION, TERMS_VERSION } from './policy';
import { suggestedDisplayName } from './displayName';

const signIn = async () => {
  await screen.findByRole('heading', { level: 1, name: 'Larmu 웹 관리' });
  fireEvent.click(screen.getByRole('checkbox', { name: '만 16세 이상이에요' }));
  await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Google로 로그인' })); });
};

describe('web sign-up (user decision 2026-10-23): 16+ → Google → enroll → session', () => {
  it('a Google account without Larmu: create it here with the Google name, then the session; one Google sign-in', async () => {
    window.history.replaceState(null, '', '/schedules');
    const b = backend({ signedIn: false, enrolled: false });
    const source = tokens(() => 'id-token', '  김지민\n ');
    renderApp({ fetcher: b.fetcher, tokenSource: source });
    await signIn();
    const panel = (await screen.findByRole('heading', { name: '이 Google 계정으로 Larmu 계정을 만들까요?' })).closest('section')!;
    const name = within(panel).getByRole('textbox', { name: '내 표시 이름 (계정)' }) as HTMLInputElement;
    expect(name.value).toBe('김지민'); // Google's name, made to fit the server rule
    expect(b.seen.some((r) => r.path === '/account/enroll')).toBe(false); // nothing created before the person says so
    await act(async () => { fireEvent.click(within(panel).getByRole('button', { name: '계정 만들기' })); });
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    const enroll = b.seen.find((r) => r.path === '/account/enroll')!;
    expect(enroll.body).toEqual({
      idToken: 'id-token', age16Confirmed: true, agePolicyVersion: AGE_POLICY_VERSION, termsVersion: TERMS_VERSION, privacyVersion: PRIVACY_VERSION,
      displayName: '김지민', uiLanguage: 'ko', formatLocale: expect.any(String), displayZoneId: expect.any(String), hourCycle: expect.stringMatching(/^H(12|23)$/),
    });
    expect(enroll.headers['X-CSRF-Token']).toBeUndefined();
    expect(b.seen.filter((r) => r.path === '/sessions/web').map((r) => r.body)).toEqual([{ idToken: 'id-token' }, { idToken: 'id-token' }]);
    expect(source.calls).toBe(1);
    expect(await screen.findByText('계정을 만들었어요')).toBeTruthy();
    expect(localStorage.length).toBe(0); // the token was kept in memory only, for this step
  });

  it('no usable Google name: the field asks for one; the server rule is checked first', async () => {
    const b = backend({ signedIn: false, enrolled: false });
    renderApp({ fetcher: b.fetcher, tokenSource: tokens(() => 'id-token', null) });
    await signIn();
    const panel = (await screen.findByRole('heading', { name: '이 Google 계정으로 Larmu 계정을 만들까요?' })).closest('section')!;
    const create = within(panel).getByRole('button', { name: '계정 만들기' });
    fireEvent.click(create);
    expect(await within(panel).findByText('표시 이름을 입력해 주세요')).toBeTruthy();
    fireEvent.change(within(panel).getByRole('textbox'), { target: { value: 'a\u0007b' } });
    fireEvent.click(create);
    expect(await within(panel).findByText('1~40자로, 줄바꿈 같은 제어 문자 없이 입력해 주세요.')).toBeTruthy();
    expect(b.seen.some((r) => r.path === '/account/enroll')).toBe(false);
    fireEvent.change(within(panel).getByRole('textbox'), { target: { value: ' 지윤 ' } });
    await act(async () => { fireEvent.click(create); });
    await screen.findByRole('navigation');
    expect((b.seen.find((r) => r.path === '/account/enroll')!.body as { displayName: string }).displayName).toBe('지윤');
  });

  it('cancel: back to sign-in, nothing created', async () => {
    const b = backend({ signedIn: false, enrolled: false });
    renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
    await signIn();
    const panel = (await screen.findByRole('heading', { name: '이 Google 계정으로 Larmu 계정을 만들까요?' })).closest('section')!;
    fireEvent.click(within(panel).getByRole('button', { name: '취소' }));
    expect(await screen.findByRole('button', { name: 'Google로 로그인' })).toBeTruthy();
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
    expect(screen.getByRole('button', { name: 'Google로 로그인' })).toBeTruthy();
    code = 'ACCOUNT_DELETION_PENDING';
    fireEvent.click(screen.getByRole('checkbox', { name: '만 16세 이상이에요' })); // a new attempt confirms 16+ again
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Google로 로그인' })); });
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
  it('a 401 saying the session was replaced: no “sign in again” dialog, the sign-in page says why', async () => {
    let replaced = false;
    const b = backend({ handle: (s) => (replaced && s.path !== '/sessions/csrf' ? { status: 401, body: errorBody('SESSION_REVOKED', { reason: 'REPLACED_BY_NEW_WEB_SESSION' }) } : undefined) });
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher });
    await screen.findByRole('navigation');
    replaced = true;
    fireEvent.click(screen.getByRole('link', { name: '기기' }));
    expect(await screen.findByText('다른 브라우저에서 로그인해서 이 브라우저는 로그아웃됐어요. 여기서 다시 로그인하면 그 브라우저가 로그아웃돼요.')).toBeTruthy();
    expect(screen.queryByRole('dialog', { name: '다시 로그인해 주세요' })).toBeNull();
    await waitFor(() => expect(screen.queryByRole('navigation', { name: '관리 메뉴' })).toBeNull());
  });
});
