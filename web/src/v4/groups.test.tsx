// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import '../ds/testMatchers';
import { forgetInviteToken } from '../groups/inviteToken';
import { alarm, backend, group, GROUP_ID, member, renderApp, tokens, USER_ID, type BackendOptions } from '../test/backend';
import '../test/dom';

/*
 * Web v4 V5 (docs/web-v4-plan.md 3.2): the groups and the invite page on the old page's hooks (groups/useGroup) — what
 * groups.test.tsx, invite.test.tsx and participation.test.tsx check on the old pages, here through the v4 list, head, tabs and
 * dialogs.
 */
afterEach(() => { document.documentElement.classList.remove('v4'); });

const MINA = '44444444-4444-4444-8444-444444444444';
const TAEO = '55555555-5555-4555-8555-555555555555';
const A2 = 'a2222222-2222-4222-8222-222222222222';
const MEMBERS = [member(USER_ID, '지민', 'OWNER'), member(MINA, '민아', 'ADMIN'), member(TAEO, '태오', 'MEMBER')];

function setup(o: Partial<BackendOptions> = {}, path = `/groups?g=${GROUP_ID}`) {
  const b = backend({ groups: [group('OWNER')], members: MEMBERS, alarms: [alarm(A2, { title: '가족 아침 식사', time: '07:30', days: 127, groupId: GROUP_ID, rev: '42' })], ...o });
  window.history.replaceState(null, '', path);
  renderApp({ fetcher: b.fetcher, tokenSource: tokens(), v4: true });
  return b;
}
const head = () => screen.findByRole('heading', { level: 1, name: '우리 가족' });
const tab = (name: string) => screen.getByRole('tab', { name });
const occurrence = (members: unknown[], extra: Record<string, unknown> = {}) => ({
  occurrenceId: 'o1', alarmId: A2, title: '가족 아침 식사', plannedAt: '2030-01-02T22:30:00Z', displayLocalDate: '2030-01-03', localLabel: '07:30',
  members, hiddenCount: 0, publicUpdatedAt: null, ...extra,
});

describe('v4 groups: the list and a group', () => {
  it('my groups as rows (my role, how many, a closed one locked); opening one pushes ?g=, its head and tabs; the back button lists them again', async () => {
    setup({ groups: [group('OWNER'), group('MEMBER', '새벽 스터디', { groupId: 'g2', archived: true })] }, '/groups');
    const list = await screen.findByRole('list', { name: '그룹' });
    const rows = within(list).getAllByRole('button');
    expect(rows.map((r) => r.textContent)).toEqual([expect.stringContaining('우리 가족'), expect.stringContaining('새벽 스터디')]);
    expect(rows[0].textContent).toContain('소유자');
    expect(rows[1].textContent).toContain('닫힌 그룹');
    const before = window.history.length;
    fireEvent.click(rows[0]);
    expect(await head()).toBeInTheDocument();
    expect(window.location.search).toBe(`?g=${GROUP_ID}`);
    expect(window.history.length).toBe(before + 1);
    expect(screen.getAllByRole('tab').map((x) => x.textContent)).toEqual(['현황', '멤버와 권한', '초대 링크', '알람']);
    fireEvent.click(screen.getByRole('button', { name: '그룹' }));
    expect(await screen.findByRole('list', { name: '그룹' })).toBeInTheDocument();
  });

  it('no group: what to do next', async () => {
    setup({ groups: [] }, '/groups');
    expect(await screen.findByRole('heading', { name: '가입한 그룹이 없어요' })).toBeInTheDocument();
  });

  it('status (read-only): the rows the server sends, the hidden count, “updated” from the public responses', async () => {
    setup({ occurrences: [occurrence([
      { userId: USER_ID, displayName: '지민', visible: false, status: 'SNOOZED', source: 'SELF', respondedAt: '2030-01-02T22:31:00Z' },
      { userId: MINA, displayName: '민아', visible: true, status: 'DISMISSED', source: 'SELF', respondedAt: '2030-01-02T22:33:00Z' },
    ], { hiddenCount: 1, publicUpdatedAt: '2030-01-02T22:33:00Z' })] });
    await head();
    const panel = screen.getByRole('tabpanel');
    await waitFor(() => expect(within(panel).getByRole('heading', { level: 2, name: /^가족 아침 식사/ })).toBeInTheDocument());
    expect(panel.textContent).toContain('07:33 업데이트');
    expect(panel.textContent).toContain('지민(나)');
    expect(panel.textContent).toContain('나만 보여요');
    expect(panel.textContent).toContain('민아');
    expect(panel.textContent).toContain('해제');
    expect(panel.textContent).not.toContain('태오');
    expect(panel.textContent).toContain('1명은 현황을 공개하지 않아요');
  });

  it('tabs: arrows move and choose, the choice in the address; the new owner’s notice and its OK', async () => {
    setup({ groups: [group('OWNER', '우리 가족', { ownerChange: { at: '2026-10-22T09:00:00Z', reason: 'AUTO_LEFT', fromDisplayName: '태오' } })] });
    await head();
    expect(screen.getByText('이 그룹의 소유자가 되었어요')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '확인' }));
    expect(screen.queryByText('이 그룹의 소유자가 되었어요')).toBeNull();
    fireEvent.keyDown(tab('현황'), { key: 'ArrowRight' });
    await waitFor(() => expect(tab('멤버와 권한')).toHaveAttribute('aria-selected', 'true'));
    expect(window.location.search).toContain('tab=members');
    fireEvent.keyDown(tab('멤버와 권한'), { key: 'End' });
    await waitFor(() => expect(tab('알람')).toHaveAttribute('aria-selected', 'true'));
  });
});

describe('v4 groups: members, invites, alarms', () => {
  it('owner: a role changes from its picker; handing over asks first, then at once', async () => {
    const b = setup({}, `/groups?g=${GROUP_ID}&tab=members`);
    const list = await screen.findByRole('list', { name: '멤버와 권한' });
    expect(within(list).getAllByRole('listitem')[0].textContent).toContain('내 참여 1/1');
    fireEvent.click(within(list).getByRole('button', { name: /^태오 역할/ }));
    const admin = await screen.findByRole('option', { name: '관리자' });
    await act(async () => { fireEvent.click(admin); });
    expect(b.seen.find((r) => r.method === 'PATCH')).toMatchObject({ path: `/groups/${GROUP_ID}/members/${TAEO}`, body: { role: 'ADMIN' } });
    expect(await screen.findByText('태오님을 관리자(으)로 바꿨어요')).toBeInTheDocument();
    fireEvent.click(within(list).getByRole('button', { name: '민아 더 보기' }));
    fireEvent.click(await screen.findByRole('menuitem', { name: '소유권 넘기기' }));
    const ask = await screen.findByRole('alertdialog', { name: '민아님에게 소유권을 넘길까요?' });
    expect(b.seen.filter((r) => r.method === 'PATCH')).toHaveLength(1);
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '넘기기' })); });
    expect(b.seen.filter((r) => r.method === 'PATCH')[1].body).toEqual({ role: 'OWNER' });
    await waitFor(() => expect(screen.queryByRole('button', { name: /^태오 역할/ })).toBeNull()); // an admin now
  });

  it('a member: roles as words, no invite tab', async () => {
    setup({ groups: [group('MEMBER')], members: [member(USER_ID, '지민', 'MEMBER'), member(MINA, '민아', 'OWNER')] }, `/groups?g=${GROUP_ID}&tab=members`);
    const list = await screen.findByRole('list', { name: '멤버와 권한' });
    expect(within(list).queryByRole('button')).toBeNull();
    expect(screen.queryByRole('tab', { name: '초대 링크' })).toBeNull();
  });

  it('invites: a new link (7 days, one use) shown once with the token in the fragment, copied; an open one revoked', async () => {
    const writeText = vi.fn(async () => {});
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    const b = setup({ invites: [
      { inviteId: 'inv-1', createdAt: '2030-01-01T00:00:00Z', expiresAt: '2030-01-08T00:00:00Z', maxUses: 17, usedCount: 2, revoked: false },
      { inviteId: 'inv-0', createdAt: '2026-01-01T00:00:00Z', expiresAt: '2026-01-08T00:00:00Z', maxUses: 5, usedCount: 0, revoked: true },
    ] }, `/groups?g=${GROUP_ID}&tab=invites`);
    const create = await screen.findByRole('button', { name: '초대 링크 만들기' });
    await act(async () => { fireEvent.click(create); });
    expect(b.seen.find((r) => r.method === 'POST' && r.path.endsWith('/invites'))!.body).toEqual({ ttlHours: 168, maxUses: 1 });
    expect((await screen.findByLabelText('초대 링크 주소')).textContent).toBe('https://larmu.app/invite#tok_ABCDEFGHIJKLMNOPQRSTUV');
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '링크 복사' })); });
    expect(writeText).toHaveBeenCalledWith('https://larmu.app/invite#tok_ABCDEFGHIJKLMNOPQRSTUV');
    const revoke = screen.getAllByRole('button', { name: /에 만든 초대 링크 회수/ });
    expect(revoke).toHaveLength(1);
    expect(screen.getByText('회수됨')).toBeInTheDocument();
    await act(async () => { fireEvent.click(revoke[0]); });
    expect(b.seen.some((r) => r.method === 'DELETE' && r.path === '/invites/inv-1')).toBe(true);
  });

  it('alarms: my part per alarm (also while paused); sharing on asks first, off at once', async () => {
    const b = setup({ alarms: [alarm(A2, { title: '가족 아침 식사', time: '07:30', groupId: GROUP_ID, enabled: false })] }, `/groups?g=${GROUP_ID}&tab=alarms`);
    const join = await screen.findByRole('switch', { name: '가족 아침 식사 내 참여' });
    await act(async () => { fireEvent.click(join); });
    await waitFor(() => expect(b.seen.find((r) => r.method === 'PUT' && r.path === `/alarms/${A2}/participation`)).toBeDefined());
    const share = screen.getByRole('switch', { name: '내 해제와 스누즈를 그룹에 공개' });
    fireEvent.click(share);
    const ask = await screen.findByRole('alertdialog', { name: '내 응답을 우리 가족에 공개할까요?' });
    expect(b.seen.some((r) => r.path.endsWith('/sharing'))).toBe(false);
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '공개하기' })); });
    await waitFor(() => expect(b.seen.find((r) => r.path.endsWith('/sharing'))?.body).toMatchObject({ shareResponse: true }));
  });
});

describe('v4 groups: leaving (PRD rev 13)', () => {
  const deletes = (b: ReturnType<typeof backend>) => b.seen.filter((r) => r.method === 'DELETE');
  const leaveFromMenu = async (item: string) => {
    fireEvent.click(await screen.findByRole('button', { name: '우리 가족 더 보기' }));
    fireEvent.click(await screen.findByRole('menuitem', { name: item }));
  };

  it('a member leaves after one question; the list says there is none', async () => {
    const b = setup({ groups: [group('MEMBER')], members: [member(USER_ID, '지민', 'MEMBER'), member(MINA, '민아', 'OWNER')] });
    await head();
    await leaveFromMenu('그룹 나가기');
    const ask = await screen.findByRole('alertdialog', { name: '우리 가족에서 나갈까요?' });
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '나가기' })); });
    expect(deletes(b)).toMatchObject([{ path: `/groups/${GROUP_ID}/members/me`, query: {} }]);
    expect(await screen.findByRole('heading', { name: '가입한 그룹이 없어요' })).toBeInTheDocument();
  });

  it('an owner hands it on to the one the preview names, or one picked; the words follow the pick', async () => {
    const b = setup();
    await head();
    await leaveFromMenu('그룹 나가기');
    const ask = await screen.findByRole('alertdialog', { name: '소유자로 나가기' });
    expect(await within(ask).findByText('나가면 소유권이 민아님에게 바로 넘어가요.')).toBeInTheDocument();
    fireEvent.click(within(ask).getByRole('button', { name: /^새 소유자/ }));
    fireEvent.click(await screen.findByRole('option', { name: /태오/ }));
    expect(within(ask).getByText('소유권은 태오님에게 넘어가요.')).toBeInTheDocument();
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '태오님에게 넘기고 나가기' })); });
    expect(deletes(b)).toMatchObject([{ path: `/groups/${GROUP_ID}/members/me`, query: { successorUserId: TAEO } }]);
  });

  it('[V5 follow-up] focus after leaving or deleting: the next row, the one before when it was last, the list heading when none is left', async () => {
    const G3 = '77777777-7777-4777-8777-777777777777';
    const G4 = '88888888-8888-4888-8888-888888888888';
    const rowFocused = async (name: RegExp) => {
      await waitFor(() => expect(document.activeElement).toBe(within(screen.getByRole('list', { name: '그룹' })).getByRole('button', { name })));
      // The list read again without the group: its row is gone, focus stays where it went.
      await waitFor(() => expect(screen.queryByRole('button', { name: /^우리 가족/ })).toBeNull());
      expect(document.activeElement).toBe(within(screen.getByRole('list', { name: '그룹' })).getByRole('button', { name }));
    };
    // A member leaves the first of three: the next row.
    setup({ groups: [group('MEMBER'), group('MEMBER', '새벽 스터디', { groupId: G3 }), group('MEMBER', '주말 등산', { groupId: G4 })],
      members: [member(USER_ID, '지민', 'MEMBER'), member(MINA, '민아', 'OWNER')] });
    await head();
    await leaveFromMenu('그룹 나가기');
    let ask = await screen.findByRole('alertdialog', { name: '우리 가족에서 나갈까요?' });
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '나가기' })); });
    await rowFocused(/새벽 스터디/);
    cleanup();
    // An owner alone deletes the last one listed: the row before it.
    setup({ groups: [group('MEMBER', '새벽 스터디', { groupId: G3 }), group('OWNER')], members: [member(USER_ID, '지민', 'OWNER')] });
    await head();
    await leaveFromMenu('그룹 삭제');
    ask = await screen.findByRole('alertdialog', { name: '우리 가족 그룹을 삭제할까요?' });
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '삭제' })); });
    await rowFocused(/새벽 스터디/);
    cleanup();
    // The only group: the list's heading.
    setup({ groups: [group('MEMBER')], members: [member(USER_ID, '지민', 'MEMBER'), member(MINA, '민아', 'OWNER')] });
    await head();
    await leaveFromMenu('그룹 나가기');
    ask = await screen.findByRole('alertdialog', { name: '우리 가족에서 나갈까요?' });
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '나가기' })); });
    await screen.findByRole('heading', { name: '가입한 그룹이 없어요' });
    await waitFor(() => expect(document.activeElement).toBe(screen.getByRole('heading', { level: 1, name: '그룹' })));
  });

  it('an owner alone deletes the group after one question', async () => {
    const b = setup({ members: [member(USER_ID, '지민', 'OWNER')] });
    await head();
    await leaveFromMenu('그룹 삭제');
    const ask = await screen.findByRole('alertdialog', { name: '우리 가족 그룹을 삭제할까요?' });
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '삭제' })); });
    expect(deletes(b)).toMatchObject([{ path: `/groups/${GROUP_ID}` }]);
  });
});

describe('v4 invite page (signed in)', () => {
  const TOKEN = 'tok_ABCDEFGHIJKLMNOPQRSTUV';
  const PREVIEW = { groupName: '우리 가족', inviterDisplayName: '민아', memberCount: 3, expiresAt: new Date(Date.now() + 3 * 86_400_000).toISOString(), alreadyMember: false, alarmCount: 2, orb: 1 };
  const open = (o: Partial<BackendOptions> = {}, hash = `#${TOKEN}`) => {
    forgetInviteToken();
    const b = backend({ invitePreview: PREVIEW, ...o });
    window.history.replaceState(null, '', `/invite${hash}`);
    renderApp({ fetcher: b.fetcher, tokenSource: tokens(), v4: true });
    return b;
  };

  it('the preview (token in the body only, out of the address), how many alarms, join → the group', async () => {
    const b = open();
    const card = (await screen.findByRole('heading', { level: 2, name: '우리 가족' })).closest('section')!;
    expect(window.location.hash).toBe('');
    expect(card.textContent).toContain('민아님의 초대');
    expect(card.textContent).toContain('알람 2개');
    expect(b.seen.find((r) => r.path === '/invites/preview')).toMatchObject({ method: 'POST', body: { token: TOKEN } });
    await act(async () => { fireEvent.click(within(card).getByRole('button', { name: '가입하기' })); });
    expect(b.seen.find((r) => r.path === '/invites/accept')!.body).toEqual({ token: TOKEN });
    await waitFor(() => expect(window.location.pathname + window.location.search).toBe(`/groups?g=${GROUP_ID}`));
  });

  it('decline sends nothing; a link that is no invite says so', async () => {
    const b = open();
    fireEvent.click(await screen.findByRole('button', { name: '거절' }));
    await waitFor(() => expect(window.location.pathname).toBe('/schedules'));
    expect(b.seen.some((r) => r.path === '/invites/accept')).toBe(false);
  });

  it('not an invite token: said so, nothing sent', async () => {
    const b = open({}, '#nope');
    await waitFor(() => expect(screen.getByRole('heading', { name: '이 초대 링크를 쓸 수 없어요' })).toBeInTheDocument());
    expect(b.seen.some((r) => r.path.startsWith('/invites'))).toBe(false);
  });
});

describe('V5 review', () => {
  const G2 = '66666666-6666-4666-8666-666666666666';
  it('[P2-1] a tab this group does not show (?tab=invites kept from one I manage): the first tab, its status read, the address set right', async () => {
    for (const other of [group('MEMBER', '새벽 스터디', { groupId: G2 }), group('OWNER', '새벽 스터디', { groupId: G2, archived: true })]) {
      const b = setup({ groups: [group('ADMIN'), other] }, `/groups?g=${GROUP_ID}&tab=invites`);
      expect(await screen.findByRole('button', { name: '초대 링크 만들기' })).toBeInTheDocument();
      fireEvent.click(screen.getByRole('button', { name: '그룹' }));
      fireEvent.click(within(await screen.findByRole('list', { name: '그룹' })).getByRole('button', { name: /새벽 스터디/ }));
      await waitFor(() => expect(tab('현황')).toHaveAttribute('aria-selected', 'true'));
      expect(screen.queryByRole('tab', { name: '초대 링크' })).toBeNull();
      await waitFor(() => expect(window.location.search).toBe(`?g=${G2}`));
      await waitFor(() => expect(b.seen.some((r) => r.path === `/groups/${G2}/occurrences`)).toBe(true));
      cleanup();
    }
  });

  it('[P2-2] only the chosen tab points at its panel, and that panel is there', async () => {
    setup();
    await head();
    const tabs = screen.getAllByRole('tab');
    expect(tabs.filter((x) => x.hasAttribute('aria-controls'))).toEqual([tab('현황')]);
    expect(document.getElementById(tab('현황').getAttribute('aria-controls')!)).toBe(screen.getByRole('tabpanel'));
  });

  it('[P2-2] keyboard: opening a group puts focus on its heading; back puts it on that group’s row', async () => {
    setup({ groups: [group('OWNER'), group('MEMBER', '새벽 스터디', { groupId: G2 })] }, '/groups');
    const list = await screen.findByRole('list', { name: '그룹' });
    const row = within(list).getByRole('button', { name: /새벽 스터디/ });
    row.focus();
    fireEvent.click(row);
    const h1 = await screen.findByRole('heading', { level: 1, name: '새벽 스터디' });
    await waitFor(() => expect(document.activeElement).toBe(h1));
    fireEvent.click(screen.getByRole('button', { name: '그룹' }));
    await waitFor(() => expect(document.activeElement).toBe(within(screen.getByRole('list', { name: '그룹' })).getByRole('button', { name: /새벽 스터디/ })));
  });
});

describe('v4 invite page: more cases', () => {
  const TOKEN = 'tok_ABCDEFGHIJKLMNOPQRSTUV';
  const PREVIEW = { groupName: '우리 가족', inviterDisplayName: '민아', memberCount: 3, expiresAt: new Date(Date.now() + 3 * 86_400_000).toISOString(), alreadyMember: false };
  const open = (o: Partial<BackendOptions> = {}) => {
    forgetInviteToken();
    const b = backend({ invitePreview: PREVIEW, ...o });
    window.history.replaceState(null, '', `/invite#${TOKEN}`);
    renderApp({ fetcher: b.fetcher, tokenSource: tokens(), v4: true });
    return b;
  };
  const realUa = navigator.userAgent;
  afterEach(() => { Object.defineProperty(navigator, 'userAgent', { value: realUa, configurable: true }); });

  it('already a member: says so and opens the group', async () => {
    const b = open({ invitePreview: { ...PREVIEW, alreadyMember: true } });
    fireEvent.click(await screen.findByRole('button', { name: '그룹 열기' }));
    await waitFor(() => expect(window.location.pathname + window.location.search).toBe(`/groups?g=${GROUP_ID}`));
    expect(b.seen.find((r) => r.path === '/invites/accept')).toBeDefined();
  });

  it('410: the link cannot be used — why, and ask the person who invited for a new one', async () => {
    open({ handle: (s) => (s.path === '/invites/preview' ? { status: 410, body: { code: 'INVITE_GONE', messageKey: 'x', requestId: 'r' } } : undefined) });
    await waitFor(() => expect(screen.getByRole('heading', { name: '이 초대 링크를 쓸 수 없어요' })).toBeInTheDocument());
    expect(screen.getByRole('alert').textContent).toContain('초대한 사람에게 새 링크를 요청해 주세요.');
    expect(screen.getByRole('button', { name: '일정으로 돌아가기' })).toBeInTheDocument();
  });

  it('Android: “앱에서 열기” is the intent with the token, beside joining; nothing sent with it', async () => {
    Object.defineProperty(navigator, 'userAgent', { value: 'Mozilla/5.0 (Linux; Android 14; SM-S926N) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36', configurable: true });
    open();
    const link = await screen.findByRole('link', { name: '앱에서 열기' });
    expect(link.getAttribute('href')).toMatch(new RegExp(`^intent://larmu\\.app/invite#${TOKEN}#Intent;`));
    expect(await screen.findByRole('button', { name: '가입하기' })).toBeInTheDocument();
  });
});
