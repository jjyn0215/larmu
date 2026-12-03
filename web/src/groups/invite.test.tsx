// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { backend, errorBody, GROUP_ID, renderApp, tokens, type BackendOptions } from '../test/backend';
import '../test/dom';
import { forgetInviteToken } from './inviteToken';
import { ORBS } from './Orb';

const TOKEN = 'tok_ABCDEFGHIJKLMNOPQRSTUV';
const withToken = (r: { body: unknown; path: string }) => JSON.stringify(r).includes(TOKEN);

function open(o: Partial<BackendOptions> = {}, hash = `#${TOKEN}`) {
  forgetInviteToken();
  const b = backend(o);
  window.history.replaceState(null, '', `/invite${hash}`);
  renderApp({ fetcher: b.fetcher, tokenSource: tokens() });
  return b;
}
const join = () => screen.findByRole('button', { name: '가입하기' });

const PREVIEW = { groupName: '우리 가족', inviterDisplayName: '민아', memberCount: 3, expiresAt: new Date(Date.now() + 3 * 86_400_000).toISOString(), alreadyMember: false };
const card = async () => (await screen.findByRole('heading', { name: '우리 가족' })).closest('section')!;

describe('S1-d8: before joining, how many alarms and the orb colour (PRD 5.3: no titles, times or days)', () => {
  it('says how many alarms the group has, with the colour the server worked out', async () => {
    open({ invitePreview: { ...PREVIEW, alarmCount: 3, orb: 3 } });
    const c = await card();
    expect(within(c).getByRole('heading', { name: '이 그룹의 알람 3개', level: 3 })).toBeTruthy();
    const orb = c.querySelector<HTMLElement>('.orb')!;
    expect(orb.getAttribute('aria-hidden')).toBe('true');
    expect(orb.style.getPropertyValue('--o1')).toBe(ORBS[3][0]);
  });

  it('hides the line at zero and still shows the orb', async () => {
    open({ invitePreview: { ...PREVIEW, alarmCount: 0, orb: 0 } });
    const c = await card();
    expect(c.textContent).not.toContain('이 그룹의 알람');
    expect(c.querySelector<HTMLElement>('.orb')!.style.getPropertyValue('--o1')).toBe(ORBS[0][0]);
  });

  it('an older server, without either field: neither is shown and joining still works', async () => {
    open({ invitePreview: PREVIEW });
    const c = await card();
    expect(c.textContent).not.toContain('이 그룹의 알람');
    expect(c.querySelector('.orb')).toBeNull();
    expect(await join()).toBeTruthy();
  });

  it('a member reading their own invite is not told the count again', async () => {
    open({ invitePreview: { ...PREVIEW, alreadyMember: true, alarmCount: 3, orb: 1 } });
    const c = await card();
    expect(c.textContent).not.toContain('이 그룹의 알람');
    expect(c.querySelector('.orb')).not.toBeNull();
  });
});

describe('web invite acceptance (user decision 2026-10-23): preview → join; signed out: sign in (or sign up) first', () => {
  it('[web-check bug 3] another link opened in the same tab (only the fragment changes) is read again', async () => {
    const OTHER = 'tok_ZYXWVUTSRQPONMLKJIHGFEDC';
    const b = open({ handle: (r) => (r.path === '/invites/preview' && JSON.stringify(r.body).includes(OTHER)
      ? { body: { ...PREVIEW, groupName: '산악회', inviterDisplayName: '태오' } } : undefined) });
    await screen.findByRole('heading', { name: '우리 가족' });
    await act(async () => {
      window.history.replaceState(null, '', `/invite#${OTHER}`);
      window.dispatchEvent(new HashChangeEvent('hashchange'));
    });
    await screen.findByRole('heading', { name: '산악회' });
    expect(screen.queryByRole('heading', { name: '우리 가족' })).toBeNull();
    expect(window.location.hash).toBe('');
    const button = await join();
    await act(async () => { fireEvent.click(button); });
    expect(b.seen.find((r) => r.path === '/invites/accept')!.body).toEqual({ token: OTHER });
  });

  it('signed in: the preview (token in the body only), what is shared, join → the group (token gone from the address)', async () => {
    const b = open();
    const card = (await screen.findByRole('heading', { name: '우리 가족' })).closest('section')!;
    expect(card.textContent).toContain('민아님의 초대멤버 3명');
    // What joining shares, in one sentence (web-simple): it decides.
    expect(card.textContent).toContain('가입하면 그룹에는 내 이름과 참여하는 알람만 보여요.');
    const preview = b.seen.find((r) => r.path === '/invites/preview')!;
    expect(preview).toMatchObject({ method: 'POST', body: { token: TOKEN }, query: {} });
    { const b = await join(); await act(async () => { fireEvent.click(b); }); }
    const accept = b.seen.find((r) => r.path === '/invites/accept')!;
    expect(accept.body).toEqual({ token: TOKEN });
    expect(accept.headers['Idempotency-Key']).toBeDefined();
    expect(await screen.findByText('우리 가족에 가입했어요')).toBeTruthy();
    await waitFor(() => expect(window.location.pathname + window.location.search).toBe(`/groups?g=${GROUP_ID}`));
    expect(window.location.hash).toBe('');
    expect(b.seen.filter((r) => r.method === 'GET' && withToken(r))).toEqual([]); // never in a URL
  });

  it('signed out: nothing is sent with the token; sign in on the page, then the preview and join', async () => {
    const b = open({ signedIn: false });
    expect(await screen.findByRole('heading', { level: 1, name: '초대' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Google로 계속하기' })).toBeTruthy();
    expect(b.seen.some(withToken)).toBe(false);
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Google로 계속하기' })); });
    { const b = await join(); await act(async () => { fireEvent.click(b); }); }
    expect(b.seen.map((r) => r.path).filter((p) => p.startsWith('/invites') || p === '/sessions/web')).toEqual(['/sessions/web', '/invites/preview', '/invites/accept']);
  });

  it('[H1] the token leaves the address bar before anything can open the Google popup (Firebase sends location.href as redirectUrl)', async () => {
    const b = backend({ signedIn: false });
    forgetInviteToken();
    window.history.replaceState(null, '', `/invite#${TOKEN}`);
    const hrefs: string[] = [];
    const source = { prepare() {}, async googleAccount() { hrefs.push(window.location.href); return { idToken: 'id-token', displayName: '지민' }; } };
    renderApp({ fetcher: b.fetcher, tokenSource: source });
    await screen.findByRole('heading', { level: 1, name: '초대' });
    expect(window.location.pathname + window.location.search + window.location.hash).toBe('/invite');
    // The button comes once the cookie has been asked (the heading shows before that answer: no button while checking).
    const google = await screen.findByRole('button', { name: 'Google로 계속하기' });
    await act(async () => { fireEvent.click(google); });
    expect(hrefs).toHaveLength(1);
    expect(hrefs[0]).not.toContain('#');
    expect(hrefs[0]).not.toContain(TOKEN);
    // The token is still known (memory): the preview gets it in the body.
    await join();
    expect(b.seen.find((r) => r.path === '/invites/preview')!.body).toEqual({ token: TOKEN });
  });

  it('[H1] a reload (the token was only in memory): asks to open the link again, sends nothing', async () => {
    const b = open({}, '');
    expect((await screen.findByRole('alert')).textContent).toBe('초대 링크를 다시 열어 주세요. 이 페이지를 새로 고치면 링크 정보가 지워져요.');
    expect(b.seen.some((r) => r.path.startsWith('/invites'))).toBe(false);
  });

  it('signed out and new: sign in → create the account → preview → join', async () => {
    const b = open({ signedIn: false, enrolled: false });
    await screen.findByRole('button', { name: 'Google로 계속하기' });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Google로 계속하기' })); });
    { const b = await screen.findByRole('button', { name: '계정 만들기' }); await act(async () => { fireEvent.click(b); }); }
    { const b = await join(); await act(async () => { fireEvent.click(b); }); }
    expect(b.seen.map((r) => r.path).filter((p) => /^\/(invites|sessions\/web|account\/enroll)/.test(p)))
      .toEqual(['/sessions/web', '/account/enroll', '/sessions/web', '/invites/preview', '/invites/accept']);
  });

  it('already a member: says so, opens the group; decline joins nothing', async () => {
    open({ invitePreview: { groupName: '우리 가족', inviterDisplayName: null, memberCount: 3, expiresAt: new Date(Date.now() + 86_400_000).toISOString(), alreadyMember: true } });
    expect(await screen.findByText('이미 이 그룹의 멤버예요.')).toBeTruthy();
    expect(screen.getByText('멤버 3명')).toBeTruthy(); // no inviter name to show
    expect(screen.queryByText(/님의 초대$/)).toBeNull();
    expect(screen.queryByRole('button', { name: '가입하기' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '그룹 열기' }));
    await waitFor(() => expect(window.location.search).toBe(`?g=${GROUP_ID}`));

    const b = open();
    fireEvent.click(await screen.findByRole('button', { name: '거절' }));
    expect(await screen.findByText('초대를 거절했어요')).toBeTruthy();
    await waitFor(() => expect(window.location.pathname).toBe('/schedules'));
    expect(b.seen.some((r) => r.path === '/invites/accept')).toBe(false);
  });

  it.each([
    [404, 'INVITE_NOT_FOUND', '초대한 사람에게 새 링크를 요청해 주세요.'],
    [410, 'INVITE_EXPIRED', '초대한 사람에게 새 링크를 요청해 주세요.'],
    [429, 'RATE_LIMITED', '잠시 뒤 다시 시도해 주세요'],
  ])('preview %i %s: explained, no join button', async (status, code, text) => {
    open({ handle: (s) => (s.path === '/invites/preview' ? { status, body: errorBody(code) } : undefined) });
    expect((await screen.findByRole('alert')).textContent).toContain(text);
    expect(screen.queryByRole('button', { name: '가입하기' })).toBeNull();
  });

  it.each([
    [422, 'GROUP_FULL', '그룹이 가득 차서 가입할 수 없어요'],
    [422, 'GROUP_LIMIT_EXCEEDED', '그룹은 10개까지예요'],
    [410, 'INVITE_EXHAUSTED', '만료됐거나 회수됐거나 다 쓴 초대 링크예요'],
  ])('join %i %s: explained', async (status, code, text) => {
    open({ handle: (s) => (s.path === '/invites/accept' ? { status, body: errorBody(code) } : undefined) });
    { const b = await join(); await act(async () => { fireEvent.click(b); }); }
    expect((await screen.findByRole('alert')).textContent).toContain(text);
  });

  it('a link that is not an invite token: said so, nothing sent', async () => {
    const b = open({}, '#x');
    expect((await screen.findByRole('alert')).textContent).toContain('초대 링크가 올바르지 않아요');
    expect(b.seen.some((r) => r.path.startsWith('/invites'))).toBe(false);
    within(document.body).getByRole('heading', { level: 1, name: '초대' });
  });
});
