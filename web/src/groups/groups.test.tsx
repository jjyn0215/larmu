// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { alarm, backend, errorBody, group, GROUP_ID, member, renderApp, USER_ID, type BackendOptions } from '../test/backend';
import '../test/dom';
import { orbIndex } from './Orb';

const MINA = '44444444-4444-4444-8444-444444444444';
const TAEO = '55555555-5555-4555-8555-555555555555';
const A2 = 'a2222222-2222-4222-8222-222222222222';
const MEMBERS = [member(USER_ID, '지민', 'OWNER'), member(MINA, '민아', 'ADMIN'), member(TAEO, '태오', 'MEMBER')];

function setup(o: Partial<BackendOptions> = {}, path = '/groups') {
  const b = backend({ groups: [group('OWNER')], members: MEMBERS, alarms: [alarm(A2, { title: '가족 아침 식사', time: '07:30', days: 127, groupId: GROUP_ID, rev: '42' })], ...o });
  window.history.replaceState(null, '', path);
  renderApp({ fetcher: b.fetcher });
  return b;
}

const occurrence = (members: unknown[], extra: Record<string, unknown> = {}) => ({
  occurrenceId: 'o1', alarmId: A2, title: '가족 아침 식사', plannedAt: '2030-01-02T22:30:00Z', displayLocalDate: '2030-01-03', localLabel: '07:30',
  members, hiddenCount: 0, publicUpdatedAt: null, ...extra,
});

describe('W3 status tab (read-only, public responses only)', () => {
  it('shows only the rows the server sends, the hidden count, and “updated” from the public responses', async () => {
    setup({ occurrences: [occurrence([
      { userId: USER_ID, displayName: '지민', visible: false, status: 'SNOOZED', source: 'SELF', respondedAt: '2030-01-02T22:31:00Z' },
      { userId: MINA, displayName: '민아', visible: true, status: 'DISMISSED', source: 'SELF', respondedAt: '2030-01-02T22:33:00Z' },
    ], { hiddenCount: 1, publicUpdatedAt: '2030-01-02T22:33:00Z' })] });
    const panel = await screen.findByRole('tabpanel');
    await waitFor(() => expect(within(panel).getByRole('heading', { level: 3, name: /^가족 아침 식사/ })).toBeTruthy());
    expect(panel.textContent).toContain('07:33 업데이트');
    expect(panel.textContent).not.toContain('조회 전용'); // web-simple: no notes
    expect(panel.textContent).toContain('지민 (나)');
    expect(panel.textContent).toContain('나만 보여요');
    expect(panel.textContent).toContain('민아');
    expect(panel.textContent).toContain('해제');
    expect(panel.textContent).not.toContain('태오');
    expect(panel.textContent).toContain('1명은 현황을 공개하지 않아요');
    expect(panel.textContent).not.toContain('웹에서는 그룹 해제와 스누즈를 보낼 수 없어요.'); // in the help
  });

  it('no public response yet → “no public updates” (private activity never moves the time)', async () => {
    setup({ occurrences: [occurrence([{ userId: USER_ID, displayName: '지민', visible: false, status: 'DISMISSED', source: 'SELF', respondedAt: '2030-01-02T22:31:00Z' }], { hiddenCount: 2 })] });
    const panel = await screen.findByRole('tabpanel');
    await waitFor(() => expect(panel.textContent).toContain('공개된 변화 없음'));
    expect(panel.textContent).not.toContain('업데이트');
  });
});

describe('W3 tabs and owner notice', () => {
  it('tabs: tablist with roving focus, ←/→/Home/End, Enter chooses; the choice goes in the URL', async () => {
    setup();
    const tabs = await screen.findByRole('tablist', { name: '그룹 보기' });
    const [status, members, alarms] = within(tabs).getAllByRole('tab');
    expect(status.getAttribute('aria-selected')).toBe('true');
    expect(members.tabIndex).toBe(-1);
    status.focus();
    fireEvent.keyDown(status, { key: 'ArrowRight' });
    expect(document.activeElement).toBe(members);
    fireEvent.keyDown(members, { key: 'End' });
    expect(document.activeElement).toBe(alarms);
    fireEvent.keyDown(alarms, { key: 'Enter' });
    expect(window.location.search).toContain('tab=alarms');
    expect(screen.getByRole('tabpanel').getAttribute('aria-labelledby')).toBe('wgt-tab-alarms');
  });

  it('G9b: the new owner is told (web-simple: the title and its two buttons) and “OK” hides it for that change', async () => {
    setup({ groups: [group('OWNER', '우리 가족', { ownerChange: { at: '2026-10-22T00:00:00Z', reason: 'TRANSFER', fromDisplayName: '태오' } })] });
    const note = await screen.findByText('이 그룹의 소유자가 되었어요');
    expect(note.closest('[role="status"]')).not.toBeNull();
    expect(note.closest('[role="status"]')!.textContent).toBe('이 그룹의 소유자가 되었어요다른 멤버에게 넘기기확인');
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '확인' })); });
    expect(screen.queryByText('이 그룹의 소유자가 되었어요')).toBeNull();
    expect(localStorage.getItem(`larmu.ownerSeen.${USER_ID}.${GROUP_ID}`)).toBe('2026-10-22T00:00:00Z');
  });

  it('G9b for every reason (an account deleted too)', async () => {
    setup({ groups: [group('OWNER', '우리 가족', { ownerChange: { at: '2026-10-22T00:00:00Z', reason: 'AUTO_DELETED' } })] });
    expect(await screen.findByText('이 그룹의 소유자가 되었어요')).toBeTruthy();
  });

  it('a member never sees the owner notice even if a change is present', async () => {
    setup({ groups: [group('MEMBER', '우리 가족', { ownerChange: { at: '2026-10-22T00:00:00Z', reason: 'AUTO_LEFT', fromDisplayName: '태오' } })] });
    await screen.findByRole('tablist');
    expect(screen.queryByText('이 그룹의 소유자가 되었어요')).toBeNull();
  });
});

describe('W3 members & roles', () => {
  it('owner: role menu changes a role; choosing owner asks first and then hands over at once', async () => {
    const { seen } = setup({}, '/groups?tab=members');
    await screen.findByRole('table', { name: '멤버와 권한' });
    // My own row has no menu; others' do. Others' participation is not shown (D6).
    expect(screen.queryByRole('button', { name: /지민 역할/ })).toBeNull();
    const rows = within(screen.getByRole('table')).getAllByRole('row');
    expect(rows[1].textContent).toContain('1/1');
    expect(rows[2].textContent).toContain('—');
    fireEvent.click(screen.getByRole('button', { name: '태오 역할: 멤버 — 바꾸기' }));
    await act(async () => { fireEvent.click(screen.getByRole('menuitemradio', { name: /관리자/ })); });
    const patch = seen.find((r) => r.method === 'PATCH')!;
    expect(patch.path).toBe(`/groups/${GROUP_ID}/members/${TAEO}`);
    expect(patch.body).toEqual({ role: 'ADMIN' });
    expect(await screen.findByText('태오님을 관리자(으)로 바꿨어요')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: '민아 역할: 관리자 — 바꾸기' }));
    fireEvent.click(screen.getByRole('menuitemradio', { name: /소유자/ }));
    const dialog = await screen.findByRole('alertdialog', { name: '민아님에게 소유권을 넘길까요?' });
    expect(seen.filter((r) => r.method === 'PATCH')).toHaveLength(1);
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '넘기기' })); });
    expect(seen.filter((r) => r.method === 'PATCH')[1].body).toEqual({ role: 'OWNER' });
    expect(await screen.findByText('민아님이 이제 소유자예요')).toBeTruthy();
    // I am an admin now: no more role menus.
    await waitFor(() => expect(screen.queryByRole('button', { name: /역할: .* — 바꾸기/ })).toBeNull());
  });

  it('a member sees roles as text and no invite section', async () => {
    setup({ groups: [group('MEMBER')], members: [member(USER_ID, '지민', 'MEMBER'), member(MINA, '민아', 'OWNER')] }, '/groups?tab=members');
    await screen.findByRole('table');
    expect(screen.queryByRole('button', { name: /바꾸기/ })).toBeNull();
    expect(screen.queryByRole('button', { name: '초대 링크 만들기' })).toBeNull();
  });

  it('invites: a new link (7 days, one use by default) is shown once with the token in the fragment; open ones can be revoked', async () => {
    const writeText = vi.fn(async () => {});
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    const { seen } = setup({ invites: [
      { inviteId: 'inv-1', createdAt: '2030-01-01T00:00:00Z', expiresAt: '2030-01-08T00:00:00Z', maxUses: 17, usedCount: 2, revoked: false },
      { inviteId: 'inv-0', createdAt: '2026-01-01T00:00:00Z', expiresAt: '2026-01-08T00:00:00Z', maxUses: 5, usedCount: 0, revoked: true },
    ] }, '/groups?tab=members');
    await screen.findByRole('button', { name: '초대 링크 만들기' });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '초대 링크 만들기' })); });
    expect(seen.find((r) => r.method === 'POST' && r.path.endsWith('/invites'))!.body).toEqual({ ttlHours: 168, maxUses: 1 });
    const link = await screen.findByRole('textbox', { name: '초대 링크 주소' });
    expect((link as HTMLInputElement).value).toBe('https://larmu.app/invite#tok_ABCDEFGHIJKLMNOPQRSTUV');
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '링크 복사' })); });
    expect(writeText).toHaveBeenCalledWith('https://larmu.app/invite#tok_ABCDEFGHIJKLMNOPQRSTUV');
    expect(await screen.findByText('링크를 복사했어요')).toBeTruthy();
    // The revoked one has no button; the open one does.
    const revokeButtons = screen.getAllByRole('button', { name: /에 만든 초대 링크 회수/ });
    expect(revokeButtons).toHaveLength(1);
    expect(screen.getByText('회수됨')).toBeTruthy();
    await act(async () => { fireEvent.click(revokeButtons[0]); });
    expect(seen.some((r) => r.method === 'DELETE' && r.path === '/invites/inv-1')).toBe(true);
    expect(await screen.findByText('링크를 회수했어요')).toBeTruthy();
  });

  it('[web-check bug 4] revoking the link just made takes it out of “shown once” too', async () => {
    let made: Record<string, unknown> | null = null;
    const { seen } = setup({ handle: (r) => {
      if (r.path === `/groups/${GROUP_ID}/invites` && r.method === 'POST') {
        made = { inviteId: 'inv-new', createdAt: '2030-01-01T00:00:00Z', expiresAt: '2030-01-08T00:00:00Z', maxUses: 1, usedCount: 0, revoked: false };
        return undefined; // the default answer (inv-new, its token)
      }
      if (r.path === `/groups/${GROUP_ID}/invites` && r.method === 'GET') return { body: { invites: made ? [made] : [] } };
      if (r.path === '/invites/inv-new' && r.method === 'DELETE') { made = { ...made, revoked: true }; return { status: 204 }; }
      return undefined;
    } }, '/groups?tab=members');
    const create = await screen.findByRole('button', { name: '초대 링크 만들기' });
    await act(async () => { fireEvent.click(create); });
    await screen.findByRole('textbox', { name: '초대 링크 주소' });
    const revoke = await screen.findByRole('button', { name: /에 만든 초대 링크 회수/ });
    await act(async () => { fireEvent.click(revoke); });
    expect(seen.some((r) => r.method === 'DELETE' && r.path === '/invites/inv-new')).toBe(true);
    await waitFor(() => expect(screen.queryByRole('textbox', { name: '초대 링크 주소' })).toBeNull());
    expect(screen.queryByRole('button', { name: '링크 복사' })).toBeNull();
  });
});

describe('Codex L4: who made an invite link is not told by a name', () => {
  it('a link by a member with my name says that name; the one I just made says so and no name', async () => {
    let made = false;
    const inv1 = { inviteId: 'inv-1', createdAt: '2030-01-01T00:00:00Z', expiresAt: '2030-01-08T00:00:00Z', maxUses: 5, usedCount: 0, revoked: false, creatorDisplayName: '지민' };
    const invNew = { inviteId: 'inv-new', createdAt: '2030-01-01T00:00:00Z', expiresAt: '2030-01-08T00:00:00Z', maxUses: 1, usedCount: 0, revoked: false, creatorDisplayName: '지민' };
    setup({ handle: (r) => {
      if (r.method === 'POST' && r.path.endsWith('/invites')) made = true;
      if (r.method === 'GET' && r.path.endsWith('/invites')) return { body: { invites: made ? [invNew, inv1] : [inv1] } };
      return undefined;
    } }, '/groups?tab=members');
    // Another 지민 (same display name, another member): named, not taken for me.
    expect(await screen.findByText('지민님이 만듦')).toBeTruthy();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '초대 링크 만들기' })); });
    expect(await screen.findByText('방금 만든 링크')).toBeTruthy();
    const fresh = screen.getByText('방금 만든 링크').closest('.inv-row')!;
    expect(fresh.textContent).not.toContain('만듦');
    expect(screen.getAllByText('지민님이 만듦')).toHaveLength(1); // inv-1 still named
  });
});

describe('W3 alarms tab & sharing', () => {
  it('sharing on goes through the explanation; off is immediate', async () => {
    const { seen } = setup({}, '/groups?tab=alarms');
    const share = await screen.findByRole('switch', { name: '내 해제와 스누즈를 그룹에 공개' });
    fireEvent.click(share);
    const dialog = await screen.findByRole('alertdialog', { name: '내 응답을 우리 가족에 공개할까요?' });
    expect(seen.some((r) => r.path.endsWith('/sharing'))).toBe(false);
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '공개하기' })); });
    expect(seen.find((r) => r.path.endsWith('/sharing'))!.body).toEqual({ shareResponse: true, baseShareRevision: '1' });
    await waitFor(() => expect(screen.getByRole('switch', { name: '내 해제와 스누즈를 그룹에 공개' }).getAttribute('aria-checked')).toBe('true'));
    await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '내 해제와 스누즈를 그룹에 공개' })); });
    expect(seen.filter((r) => r.path.endsWith('/sharing'))[1].body).toEqual({ shareResponse: false, baseShareRevision: '2' });
    expect(await screen.findByText('공개를 끄고 지난 기록도 숨겼어요')).toBeTruthy();
  });
});

describe('W3 group details', () => {
  it('orb colour: stored index, or a stable one from the ID', () => {
    expect(orbIndex(3, GROUP_ID)).toBe(3);
    expect(orbIndex(null, GROUP_ID)).toBe(orbIndex(undefined, GROUP_ID));
    expect(orbIndex(null, GROUP_ID)).toBeLessThan(6);
  });
});

describe('review alt2 (W3·W4 조건부) — reproduced first', () => {
  const gets = (seen: { method: string; path: string }[], path: string) => seen.filter((r) => r.method === 'GET' && r.path === path).length;

  it.each([
    [403, 'OWNER_REQUIRED', '소유자만 역할을 바꿀 수 있어요. 지금 역할을 다시 불러왔어요.'],
    [404, 'NOT_FOUND', '그 멤버는 이미 그룹에 없어요. 멤버 목록을 다시 불러왔어요.'],
    [422, 'GROUP_ARCHIVED', '닫힌 그룹이라 역할을 바꿀 수 없어요.'],
  ] as const)('[M1] role change answered %i %s → says why and reloads the group and the list', async (status, code, text) => {
    const { seen } = setup({ handle: (s) => (s.method === 'PATCH' ? { status, body: { code, messageKey: `error.${code}`, requestId: 'r' } } : undefined) }, '/groups?tab=members');
    await screen.findByRole('table');
    const before = { detail: gets(seen, `/groups/${GROUP_ID}`), list: gets(seen, '/groups') };
    fireEvent.click(screen.getByRole('button', { name: '태오 역할: 멤버 — 바꾸기' }));
    await act(async () => { fireEvent.click(screen.getByRole('menuitemradio', { name: /관리자/ })); });
    expect(await screen.findByText(text)).toBeTruthy();
    await waitFor(() => expect(gets(seen, `/groups/${GROUP_ID}`)).toBeGreaterThan(before.detail));
    expect(gets(seen, '/groups')).toBeGreaterThan(before.list);
  });

  it('[M1] a failed hand-over (404) reloads too', async () => {
    const { seen } = setup({ handle: (s) => (s.method === 'PATCH' ? { status: 404, body: { code: 'NOT_FOUND', messageKey: 'e', requestId: 'r' } } : undefined) }, '/groups?tab=members');
    await screen.findByRole('table');
    const before = gets(seen, `/groups/${GROUP_ID}`);
    fireEvent.click(screen.getByRole('button', { name: '민아 역할: 관리자 — 바꾸기' }));
    fireEvent.click(screen.getByRole('menuitemradio', { name: /소유자/ }));
    const dialog = await screen.findByRole('alertdialog');
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '넘기기' })); });
    expect(await screen.findByText('그 멤버는 이미 그룹에 없어요. 멤버 목록을 다시 불러왔어요.')).toBeTruthy();
    await waitFor(() => expect(gets(seen, `/groups/${GROUP_ID}`)).toBeGreaterThan(before));
  });

  it('[M2] a paused group alarm can still be joined or left (alarms tab)', async () => {
    setup({ alarms: [alarm(A2, { title: '가족 아침 식사', groupId: GROUP_ID, enabled: false, optedIn: true })] }, '/groups?tab=alarms');
    const sw = await screen.findByRole('switch', { name: '가족 아침 식사 내 참여' });
    expect((sw as HTMLButtonElement).disabled).toBe(false);
  });

  it('[L2] a sharing 409 reloads the groups (fresh shareRevision) and says so', async () => {
    const { seen } = setup({ handle: (s) => (s.path.endsWith('/sharing') ? { status: 409, body: { code: 'REVISION_CONFLICT', messageKey: 'e', requestId: 'r' } } : undefined) }, '/groups?tab=alarms');
    const share = await screen.findByRole('switch', { name: '내 해제와 스누즈를 그룹에 공개' });
    const before = gets(seen, '/groups');
    fireEvent.click(share);
    await act(async () => { fireEvent.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '공개하기' })); });
    expect(await screen.findByText('다른 곳에서 먼저 바뀌었어요. 지금 상태를 다시 불러왔어요.')).toBeTruthy();
    await waitFor(() => expect(gets(seen, '/groups')).toBeGreaterThan(before));
  });

  it('[L3] invite: 7 days and 1 use by default, uses can be chosen up to the seats left; a retry after no answer reuses the key', async () => {
    let answer = false;
    const { seen } = setup({ handle: (s) => (s.method === 'POST' && s.path.endsWith('/invites') && !answer ? 'offline' : undefined) }, '/groups?tab=members');
    const uses = await screen.findByRole('combobox', { name: '사용 횟수' });
    expect((uses as HTMLSelectElement).value).toBe('1');
    expect(within(uses).getAllByRole('option').map((o) => o.textContent)).toEqual(Array.from({ length: 17 }, (_, i) => `${i + 1}회`));
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '초대 링크 만들기' })); });
    answer = true;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '초대 링크 만들기' })); });
    const posts = seen.filter((r) => r.method === 'POST' && r.path.endsWith('/invites'));
    expect(posts.map((p) => p.body)).toEqual([{ ttlHours: 168, maxUses: 1 }, { ttlHours: 168, maxUses: 1 }]);
    expect(posts[0].headers['Idempotency-Key']).toBe(posts[1].headers['Idempotency-Key']);
    expect(await screen.findByRole('textbox', { name: '초대 링크 주소' })).toBeTruthy();
    // After a link was made, the next one is a new write (new key).
    fireEvent.change(screen.getByRole('combobox', { name: '사용 횟수' }), { target: { value: '3' } });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '초대 링크 만들기' })); });
    const third = seen.filter((r) => r.method === 'POST' && r.path.endsWith('/invites'))[2];
    expect(third.body).toEqual({ ttlHours: 168, maxUses: 3 });
    expect(third.headers['Idempotency-Key']).not.toBe(posts[0].headers['Idempotency-Key']);
  });

  it('[L3] a full group shows “no seats” instead of the create button', async () => {
    const full = Array.from({ length: 20 }, (_, i) => member(i === 0 ? USER_ID : `${i}0000000-0000-4000-8000-000000000000`, `멤버${i}`, i === 0 ? 'OWNER' : 'MEMBER'));
    setup({ members: full }, '/groups?tab=members');
    expect(await screen.findByText('그룹이 가득 찼어요(최대 20명). 초대 링크를 만들 자리가 없어요.')).toBeTruthy();
    expect(screen.queryByRole('button', { name: '초대 링크 만들기' })).toBeNull();
  });
});

describe('PRD rev 13: leaving, closing only when no one can take over, deleting when alone', () => {
  const deletes = (seen: { method: string; path: string }[]) => seen.filter((r) => r.method === 'DELETE');

  it('a member leaves after one question; the group is gone from the list', async () => {
    const { seen } = setup({ groups: [group('MEMBER')], members: [member(USER_ID, '지민', 'MEMBER'), member(MINA, '민아', 'OWNER')] }, '/groups?tab=members');
    await screen.findByRole('table');
    expect(screen.queryByRole('button', { name: '그룹 삭제' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '그룹 나가기' }));
    const dialog = await screen.findByRole('alertdialog', { name: '우리 가족에서 나갈까요?' });
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '나가기' })); });
    expect(deletes(seen)).toMatchObject([{ path: `/groups/${GROUP_ID}/members/me`, query: {} }]);
    expect(await screen.findByText('우리 가족에서 나왔어요. 이 기기의 그룹 알람을 취소했어요.')).toBeTruthy();
    expect(await screen.findByText('가입한 그룹이 없어요')).toBeTruthy();
  });

  it('an owner hands it on to the one the preview names (no closing offered while someone can take over)', async () => {
    const { seen } = setup({}, '/groups?tab=members');
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '그룹 나가기' }));
    const dialog = await screen.findByRole('alertdialog', { name: '소유자로 나가기' });
    expect(await within(dialog).findByText('나가면 소유권이 민아님에게 바로 넘어가요.')).toBeTruthy();
    const select = within(dialog).getByRole('combobox', { name: '새 소유자' }) as HTMLSelectElement;
    expect(Array.from(select.options).map((o) => o.textContent)).toEqual(['민아 (자동 승계 대상)', '태오']);
    expect(within(dialog).queryByRole('button', { name: '그룹 닫고 나가기' })).toBeNull();
    fireEvent.change(select, { target: { value: TAEO } });
    // What it says follows the pick (review M), not the preview's name.
    expect(within(dialog).getByText('소유권은 태오님에게 넘어가요.')).toBeTruthy();
    expect(within(dialog).queryByText('나가면 소유권이 민아님에게 바로 넘어가요.')).toBeNull();
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '태오님에게 넘기고 나가기' })); });
    expect(deletes(seen)).toMatchObject([{ path: `/groups/${GROUP_ID}/members/me`, query: { successorUserId: TAEO } }]);
    expect(await screen.findByText('우리 가족에서 나왔어요. 새 소유자는 태오님이에요.')).toBeTruthy();
  });

  it('no one can take over: the group closes; someone who can after all is offered instead (422 ARCHIVE_NOT_ALLOWED)', async () => {
    let outcome: 'ARCHIVE' | 'TRANSFER' = 'ARCHIVE';
    let refuse = true;
    const { seen } = setup({
      preview: (g) => (outcome === 'ARCHIVE' ? { groupId: g, outcome } : { groupId: g, outcome, successorUserId: MINA }),
      handle: (s) => {
        if (s.method !== 'DELETE' || s.query.archive !== 'true' || !refuse) return undefined;
        refuse = false; outcome = 'TRANSFER';
        return { status: 422, body: errorBody('ARCHIVE_NOT_ALLOWED') };
      },
    }, '/groups?tab=members');
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '그룹 나가기' }));
    const dialog = await screen.findByRole('alertdialog', { name: '소유자로 나가기' });
    expect(await within(dialog).findByText('넘겨받을 수 있는 멤버가 없어 나가면 그룹이 닫혀요.')).toBeTruthy();
    expect((within(dialog).getByRole('combobox', { name: '새 소유자' }) as HTMLSelectElement).value).toBe('');
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '그룹 닫고 나가기' })); });
    expect(deletes(seen).at(-1)).toMatchObject({ query: { archive: 'true' } });
    expect(await screen.findByText('넘겨받을 수 있는 멤버가 있어 닫지 않았어요')).toBeTruthy();
    expect(await within(dialog).findByText('나가면 소유권이 민아님에게 바로 넘어가요.')).toBeTruthy();
    expect(within(dialog).queryByRole('button', { name: '그룹 닫고 나가기' })).toBeNull();
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '민아님에게 넘기고 나가기' })); });
    expect(deletes(seen).at(-1)).toMatchObject({ query: { successorUserId: MINA } });
    expect(await screen.findByText('우리 가족에서 나왔어요. 새 소유자는 민아님이에요.')).toBeTruthy();
  });

  it('closing goes through when no one can take over', async () => {
    const { seen } = setup({ preview: (g) => ({ groupId: g, outcome: 'ARCHIVE' }) }, '/groups?tab=members');
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '그룹 나가기' }));
    const dialog = await screen.findByRole('alertdialog', { name: '소유자로 나가기' });
    await act(async () => { fireEvent.click(await within(dialog).findByRole('button', { name: '그룹 닫고 나가기' })); });
    expect(deletes(seen)).toMatchObject([{ path: `/groups/${GROUP_ID}/members/me`, query: { archive: 'true' } }]);
    expect(await screen.findByText('우리 가족 그룹을 닫고 나왔어요')).toBeTruthy();
  });

  it('an owner alone deletes the group after one question; someone who joined meanwhile keeps it', async () => {
    let joined = true;
    const { seen } = setup({
      members: [member(USER_ID, '지민', 'OWNER')],
      handle: (s) => (s.method === 'DELETE' && s.path === `/groups/${GROUP_ID}` && joined ? (joined = false, { status: 422, body: errorBody('GROUP_NOT_EMPTY') }) : undefined),
    }, '/groups?tab=members');
    await screen.findByRole('table');
    expect(screen.queryByRole('button', { name: '그룹 나가기' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '그룹 삭제' }));
    let dialog = await screen.findByRole('alertdialog', { name: '우리 가족 그룹을 삭제할까요?' });
    expect(within(dialog).getByText('그룹 알람과 기록이 모두 지워지고 되돌릴 수 없어요.')).toBeTruthy();
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '삭제' })); });
    expect(await screen.findByText('그사이 멤버가 들어와 삭제하지 않았어요')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '그룹 삭제' }));
    dialog = await screen.findByRole('alertdialog', { name: '우리 가족 그룹을 삭제할까요?' });
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '삭제' })); });
    expect(deletes(seen).map((r) => r.path)).toEqual([`/groups/${GROUP_ID}`, `/groups/${GROUP_ID}`]);
    expect(await screen.findByText('우리 가족 그룹을 삭제했어요')).toBeTruthy();
    expect(await screen.findByText('가입한 그룹이 없어요')).toBeTruthy();
  });

  const SORA = '66666666-6666-4666-8666-666666666666';

  it('[H3] a refused close reads the group again first: someone who joined meanwhile is offered (not the old list)', async () => {
    const members = [member(USER_ID, '지민', 'OWNER'), member(MINA, '민아', 'ADMIN')];
    let outcome: 'ARCHIVE' | 'TRANSFER' = 'ARCHIVE';
    const { seen } = setup({
      members,
      preview: (g) => (outcome === 'ARCHIVE' ? { groupId: g, outcome } : { groupId: g, outcome, successorUserId: SORA }),
      handle: (s) => {
        if (s.method !== 'DELETE' || s.query.archive !== 'true') return undefined;
        members.push(member(SORA, '소라', 'MEMBER')); outcome = 'TRANSFER';
        return { status: 422, body: errorBody('ARCHIVE_NOT_ALLOWED') };
      },
    }, '/groups?tab=members');
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '그룹 나가기' }));
    const dialog = await screen.findByRole('alertdialog', { name: '소유자로 나가기' });
    await act(async () => { fireEvent.click(await within(dialog).findByRole('button', { name: '그룹 닫고 나가기' })); });
    expect(await screen.findByText('넘겨받을 수 있는 멤버가 있어 닫지 않았어요')).toBeTruthy();
    expect(await within(dialog).findByText('나가면 소유권이 소라님에게 바로 넘어가요.')).toBeTruthy();
    const select = within(dialog).getByRole('combobox', { name: '새 소유자' }) as HTMLSelectElement;
    expect(Array.from(select.options).map((o) => o.textContent)).toEqual(['민아', '소라 (자동 승계 대상)']);
    expect(within(dialog).queryByRole('button', { name: '그룹 닫고 나가기' })).toBeNull();
    // The group was read again before the preview: the read came after the refusal.
    const refused = seen.findIndex((r) => r.method === 'DELETE');
    expect(seen.slice(refused).some((r) => r.method === 'GET' && r.path === `/groups/${GROUP_ID}`)).toBe(true);
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '소라님에게 넘기고 나가기' })); });
    expect(seen.filter((r) => r.method === 'DELETE').at(-1)).toMatchObject({ query: { successorUserId: SORA } });
  });

  it('[H3] the one picked left and no one else is in it: the dialog closes and 그룹 삭제 is offered (no closing a group of no one)', async () => {
    const members = [member(USER_ID, '지민', 'OWNER'), member(MINA, '민아', 'ADMIN')];
    const { seen } = setup({
      members,
      handle: (s) => {
        if (s.method !== 'DELETE' || !s.query.successorUserId) return undefined;
        members.splice(1, 1); // 민아 left meanwhile
        return { status: 422, body: errorBody('SUCCESSOR_NOT_AVAILABLE') };
      },
    }, '/groups?tab=members');
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '그룹 나가기' }));
    const dialog = await screen.findByRole('alertdialog', { name: '소유자로 나가기' });
    await act(async () => { fireEvent.click(await within(dialog).findByRole('button', { name: '민아님에게 넘기고 나가기' })); });
    expect(await screen.findByText('넘길 멤버가 없어요')).toBeTruthy();
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(await screen.findByRole('button', { name: '그룹 삭제' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: '그룹 나가기' })).toBeNull();
    expect(seen.filter((r) => r.method === 'DELETE')).toHaveLength(1);
  });
});
