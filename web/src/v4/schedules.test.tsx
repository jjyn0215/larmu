// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import '../ds/testMatchers';
import { alarm, backend, errorBody, group, GROUP_ID, planItem, renderApp, USER_ID, type BackendOptions } from '../test/backend';
import { changeMedia, media } from '../test/dom';
import { wallInstant } from '../schedules/once';
import { EDITOR_OVER, INSPECTOR_ALWAYS } from './SchedulesScreen';

/*
 * Web v4 V3 (docs/web-v4-plan.md 3.2): the schedules screen on the old page's hook (schedules/useSchedules) — the behaviours
 * schedules.test.tsx and layout.test.tsx check on the old page, here through the v4 rows and editor: the server's projection
 * only, CAS writes with the revision opened, the 409 comparison, delete with undo, participation and consent, the editor's
 * place by width, N / Ctrl+Enter / Esc (U9).
 */
afterEach(() => { document.documentElement.classList.remove('v4'); });

const A1 = 'a1111111-1111-4111-8111-111111111111';
const A2 = 'a2222222-2222-4222-8222-222222222222';
const A3 = 'a3333333-3333-4333-8333-333333333333';
const A4 = 'a4444444-4444-4444-8444-444444444444';
/** Far enough ahead to never be today or tomorrow: 07:00 on Thursday 3 January 2030 in Seoul. */
const FAR = '2030-01-02T22:00:00Z';
const ALARMS = [
  alarm(A1, { title: '출근 준비', time: '07:00', days: 31 }),
  alarm(A2, { title: '가족 아침 식사', time: '07:30', days: 127, groupId: GROUP_ID, rev: '42', by: '민아', allowRemoteDismiss: true, dismissScope: 'CONSENTED_GROUP' }),
  alarm(A3, { title: '주말 늦잠', time: '09:30', days: 96, enabled: false }),
  alarm(A4, { title: 'LA 팀 회의', time: '20:00', days: 15, zone: 'America/Los_Angeles' }),
];

function setup(o: Partial<BackendOptions> = {}, path = '/schedules') {
  const b = backend({
    alarms: ALARMS, groups: [group('OWNER')],
    plan: () => [planItem(A1, FAR, '2030-01-03', { title: '출근 준비' })],
    devices: (id) => [{ deviceId: 'd1', platform: 'ANDROID', alarmEnabled: true, current: false, displayName: 'Galaxy S24',
      applyState: id === A1 ? 'APPLIED' : id === A2 ? 'FAILED' : 'UNKNOWN', appliedRevision: id === A1 ? '12' : undefined }],
    ...o,
  });
  window.history.replaceState(null, '', path);
  renderApp({ fetcher: b.fetcher, v4: true });
  return b;
}
const list = () => screen.findByRole('list', { name: '일정' });
const rowOf = (name: string) => screen.getByRole('button', { name }).closest('li')!;
const editor = (name = '알람 편집') => screen.findByRole('complementary', { name });
const open = async (name: string) => { fireEvent.click(screen.getByRole('button', { name })); return editor(); };

describe('v4 schedules: the rows', () => {
  it('each alarm: its time, its name opening it, repeat, group and the server’s next ring, its switch; divided by the part of the day', async () => {
    setup();
    const rows = await list();
    const names = within(rows).getAllByRole('button').map((b) => b.textContent);
    expect(names).toEqual(['출근 준비', '가족 아침 식사', '주말 늦잠', 'LA 팀 회의']); // by wall time, LA's 20:00 last
    expect(rowOf('출근 준비').textContent).toContain('평일');
    expect(rowOf('출근 준비').textContent).toContain('1월 3일');
    expect(rowOf('LA 팀 회의').textContent).toContain('7일 안에 없음'); // nothing invented where the plan has none
    expect(rowOf('LA 팀 회의').textContent).toContain('로스앤젤레스');
    expect(rowOf('가족 아침 식사').textContent).toContain('우리 가족');
    expect(rowOf('주말 늦잠')).toHaveClass('is-off');
    expect(within(rows).getByRole('switch', { name: '출근 준비 켜기' })).toHaveAttribute('aria-checked', 'true');
    expect(within(rows).getByRole('switch', { name: '가족 아침 식사 내 참여' })).toBeInTheDocument();
    expect([...rows.querySelectorAll('.div')].map((d) => d.textContent)).toEqual(['아침', '밤']);
    // The band: the next ring of an alarm that rings for me.
    const band = screen.getByRole('region', { name: '오늘' });
    expect(band.textContent).toContain('출근 준비');
    expect(within(band).getByRole('img').getAttribute('aria-label')).toMatch(/오늘 울릴 알람 \d+개/);
  });

  it('switching a personal alarm off is a CAS write with CSRF and an Idempotency-Key', async () => {
    const b = setup({ handle: (s) => (s.method === 'PATCH' ? { body: alarm(A1, { enabled: false, rev: '13' }) } : undefined) });
    await list();
    await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '출근 준비 켜기' })); });
    const patch = b.seen.find((r) => r.method === 'PATCH')!;
    expect(patch.body).toMatchObject({ schedule: { enabled: false }, baseRevision: '12' });
    expect(patch.headers['Idempotency-Key']).toBeDefined();
    expect(patch.headers['X-CSRF-Token']).toBeDefined();
    expect(await screen.findByText('껐어요')).toBeInTheDocument();
  });

  it('taking part in a group alarm from its row (W4)', async () => {
    const b = setup({ handle: (s) => (s.method === 'PUT' ? { body: { ...(alarm(A2, { groupId: GROUP_ID }) as { participation: object }).participation, optedIn: false, revision: '2' } } : undefined) });
    await list();
    await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '가족 아침 식사 내 참여' })); });
    expect(b.seen.find((r) => r.method === 'PUT')!.body).toMatchObject({ optedIn: false });
  });

  it('no alarm yet: the reason and “새 일정”, which opens a new one; a failed load says so with “다시 시도”', async () => {
    setup({ alarms: [], plan: () => [] });
    expect(await screen.findByRole('heading', { name: '아직 일정이 없어요' })).toBeInTheDocument();
    fireEvent.click(within(document.querySelector<HTMLElement>('.state')!).getByRole('button', { name: '새 일정' }));
    expect(await editor('새 알람')).toBeInTheDocument();
    expect(window.location.search).toBe('?peek=new');
  });

  it('a failed load: an alert in the list’s place with “다시 시도”', async () => {
    let down = true;
    setup({ handle: (s) => (down && s.path === '/alarms' ? { status: 503, body: errorBody('UNAVAILABLE') } : undefined) });
    const alert = await waitFor(() => { const a = screen.getAllByRole('alert').find((x) => x.textContent?.includes('서버에 문제가 있어')); expect(a).toBeDefined(); return a!; });
    down = false;
    fireEvent.click(within(alert).getByRole('button', { name: '다시 시도' }));
    expect(await list()).toBeInTheDocument();
  });
});

describe('v4 schedules: the editor', () => {
  it('opens beside the list (the inspector) with focus on its heading; ?peek= pushed once, another row replaces it; closing goes back and focus returns to the row', async () => {
    setup();
    await list();
    const before = window.history.length;
    const ed = await open('출근 준비');
    expect(window.location.search).toBe(`?peek=${A1}`);
    expect(window.history.length).toBe(before + 1);
    await waitFor(() => expect(document.activeElement).toBe(within(ed).getByRole('heading', { level: 2, name: '알람 편집' })));
    expect(rowOf('출근 준비')).toHaveClass('sel');
    expect(screen.getByRole('button', { name: '출근 준비' })).toHaveAttribute('aria-current', 'true');
    expect(ed).not.toHaveAttribute('aria-modal'); // beside: the list stays usable
    fireEvent.click(screen.getByRole('button', { name: 'LA 팀 회의' }));
    expect(window.history.length).toBe(before + 1);
    await waitFor(() => expect((within(ed).getByRole('textbox', { name: '이름' }) as HTMLInputElement).value).toBe('LA 팀 회의'));
    await act(async () => { fireEvent.click(within(ed).getByRole('button', { name: '닫기' })); });
    await waitFor(() => expect(window.location.search).toBe(''));
    await waitFor(() => expect(screen.queryByRole('complementary', { name: '알람 편집' })).toBeNull());
    await waitFor(() => expect(document.activeElement).toBe(screen.getByRole('button', { name: 'LA 팀 회의' })));
  });

  it('edits and saves with the revision it opened from (time by keys, any minute, the name, a day); Ctrl+Enter saves too; the next rings and the devices’ apply state', async () => {
    const b = setup({ handle: (s) => (s.method === 'PATCH' ? { body: alarm(A1, { title: '일찍 출근', time: '06:37', rev: '13' }) } : undefined) });
    await list();
    const ed = await open('출근 준비');
    await waitFor(() => expect(ed.textContent).toContain('1월 3일'));
    expect(within(ed).getByText('적용됨')).toBeInTheDocument();
    expect((within(ed).getByRole('button', { name: '저장' }) as HTMLButtonElement).disabled).toBe(true); // nothing changed yet
    fireEvent.keyDown(within(ed).getByRole('spinbutton', { name: '시' }), { key: 'ArrowDown' });
    const minute = within(ed).getByRole('spinbutton', { name: '분' });
    fireEvent.keyDown(minute, { key: '3' });
    fireEvent.keyDown(minute, { key: '7' });
    fireEvent.change(within(ed).getByRole('textbox', { name: '이름' }), { target: { value: '일찍 출근' } });
    fireEvent.click(within(ed).getByRole('button', { name: '토요일' }));
    await act(async () => { fireEvent.keyDown(within(ed).getByRole('textbox', { name: '이름' }), { key: 'Enter', ctrlKey: true }); });
    const patch = b.seen.find((r) => r.method === 'PATCH')!;
    expect(patch.body).toEqual({ title: '일찍 출근', schedule: { localTime: '06:37', weekdays: 31 | 32, zoneId: 'Asia/Seoul', startDate: '2026-10-01', enabled: true }, baseRevision: '12' });
    expect(await screen.findByText('저장했어요')).toBeInTheDocument();
  });

  it('unsaved changes: Escape and the close button ask first; “계속 편집” keeps them, “변경 버리기” closes', async () => {
    setup();
    await list();
    const ed = await open('출근 준비');
    fireEvent.change(within(ed).getByRole('textbox', { name: '이름' }), { target: { value: '바뀐 이름' } });
    fireEvent.keyDown(within(ed).getByRole('textbox', { name: '이름' }), { key: 'Escape' });
    const ask = await screen.findByRole('alertdialog', { name: '저장하지 않은 변경이 있어요' });
    fireEvent.click(within(ask).getByRole('button', { name: '계속 편집' }));
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect((within(ed).getByRole('textbox', { name: '이름' }) as HTMLInputElement).value).toBe('바뀐 이름');
    fireEvent.click(within(ed).getByRole('button', { name: '닫기' }));
    await act(async () => { fireEvent.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '변경 버리기' })); });
    await waitFor(() => expect(screen.queryByRole('complementary', { name: '알람 편집' })).toBeNull());
    expect(window.location.search).toBe('');
  });

  it('N opens a new one (not while typing), saved as it opens: 07:00 on weekdays, personal; a group I manage makes a group alarm', async () => {
    const made: unknown[] = [];
    const b = setup({ handle: (s) => (s.method === 'POST' && s.path === '/alarms' ? (made.push(s.body), { status: 201, body: alarm('a5555555-5555-4555-8555-555555555555', { title: '알람', groupId: (s.body as { groupId?: string }).groupId }) }) : undefined) });
    await list();
    fireEvent.keyDown(document.body, { key: 'n', code: 'KeyN' });
    const ed = await editor('새 알람');
    expect(window.location.search).toBe('?peek=new');
    fireEvent.keyDown(within(ed).getByRole('textbox', { name: '이름' }), { key: 'n', code: 'KeyN' }); // typing: not a shortcut
    expect((within(ed).getByRole('button', { name: '저장' }) as HTMLButtonElement).disabled).toBe(false);
    // The group: personal or one I own or administer (group('OWNER')).
    fireEvent.click(within(ed).getByRole('button', { name: /^그룹/ }));
    fireEvent.click(await screen.findByRole('option', { name: '우리 가족' }));
    expect(within(ed).getByText('참여는 멤버마다 따로 켜요. 만든 사람도 기본은 꺼짐이에요.')).toBeInTheDocument();
    await act(async () => { fireEvent.click(within(ed).getByRole('button', { name: '저장' })); });
    await waitFor(() => expect(made).toHaveLength(1));
    expect(made[0]).toMatchObject({ scope: 'GROUP', groupId: GROUP_ID, title: '알람', schedule: { localTime: '07:00', weekdays: 31 } });
    expect(b.seen.filter((r) => r.method === 'POST' && r.path === '/alarms')).toHaveLength(1);
  });

  it('a member of a group alarm reads it: no time keys, the lock line, no delete', async () => {
    setup({ alarms: [alarm(A2, { title: '가족 아침 식사', time: '07:30', groupId: GROUP_ID, canEdit: false })], groups: [group('MEMBER')] });
    await list();
    const ed = await open('가족 아침 식사');
    expect(within(ed).queryByRole('spinbutton')).toBeNull();
    expect(within(ed).getByText('일정은 그룹 관리자만 바꿀 수 있어요')).toBeInTheDocument();
    expect(within(ed).queryByRole('button', { name: '삭제' })).toBeNull();
  });

  it('a group alarm: my part (sound, snooze length) and the remote consent, read with “끄기” only; a device that could not schedule it, with “다시 보내기”', async () => {
    const b = setup({
      handle: (s) => {
        if (s.method === 'PUT') return { body: { ...(alarm(A2, { groupId: GROUP_ID, allowRemoteDismiss: true }) as { participation: object }).participation, ...(s.body as object), revision: '2' } };
        if (s.method === 'POST' && s.path.endsWith('/consents/revoke')) return { body: { ...(alarm(A2, { groupId: GROUP_ID }) as { participation: object }).participation, revision: '3' } };
        return undefined;
      },
    });
    await list();
    const ed = await open('가족 아침 식사');
    await act(async () => { fireEvent.click(within(within(ed).getByRole('radiogroup', { name: '스누즈 간격' })).getByRole('radio', { name: '10분' })); });
    const put = await waitFor(() => { const r = b.seen.find((x) => x.method === 'PUT'); expect(r).toBeDefined(); return r!; });
    expect(put.body).toMatchObject({ snoozeMinutes: 10, optedIn: true });
    expect(put.body).not.toHaveProperty('sound'); // absent keeps it
    await act(async () => { fireEvent.click(within(ed).getByRole('button', { name: '원격 해제 받기 허용 끄기' })); });
    await waitFor(() => expect(b.seen.find((r) => r.path.endsWith('/consents/revoke'))?.body).toEqual({ type: 'DISMISS' }));
    expect(await within(ed).findByText('실패')).toBeInTheDocument();
    expect(within(ed).getByRole('button', { name: 'Galaxy S24에 다시 보내기' })).toBeInTheDocument();
  });

  it('delete: a personal alarm at once with 실행 취소; a group alarm asks first and has no undo', async () => {
    const A9 = 'a9999999-9999-4999-8999-999999999999';
    const b = setup({
      handle: (s) => {
        if (s.method === 'DELETE') return { body: alarm(s.path.includes(A1) ? A1 : A2, { rev: '43' }) };
        if (s.method === 'POST' && s.path === '/alarms') return { status: 201, body: alarm(A9, { title: '출근 준비', time: '07:00', days: 31 }) };
        return undefined;
      },
    });
    await list();
    let ed = await open('출근 준비');
    await act(async () => { fireEvent.click(within(ed).getByRole('button', { name: '삭제' })); });
    expect(screen.queryByRole('alertdialog')).toBeNull();
    await waitFor(() => expect(screen.queryByRole('button', { name: '출근 준비' })).toBeNull());
    const undo = await screen.findByRole('button', { name: '실행 취소' });
    await act(async () => { fireEvent.click(undo); });
    await waitFor(() => expect(b.seen.find((r) => r.method === 'POST' && r.path === '/alarms')?.headers['X-Expected-User']).toBe(USER_ID));
    expect(await screen.findByRole('button', { name: '출근 준비' })).toBeInTheDocument();

    ed = await open('가족 아침 식사');
    fireEvent.click(within(ed).getByRole('button', { name: '삭제' }));
    const ask = await screen.findByRole('alertdialog', { name: '‘가족 아침 식사’을 삭제할까요?' });
    expect(ask.textContent).toContain('그룹 알람은 모든 멤버에게서 사라져요.');
    expect(b.seen.filter((r) => r.method === 'DELETE')).toHaveLength(1);
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '삭제' })); });
    await waitFor(() => expect(b.seen.filter((r) => r.method === 'DELETE')).toHaveLength(2));
    await waitFor(() => expect(screen.queryByRole('button', { name: '가족 아침 식사' })).toBeNull());
  });

  it('409: the B2 comparison — who saved first, a choice where both changed; my pick is saved on top of the latest revision', async () => {
    const latest = alarm(A2, { title: '가족 아침', time: '07:40', days: 127, groupId: GROUP_ID, rev: '43', by: '민아' });
    let patches = 0;
    const b = setup({
      handle: (s) => {
        if (s.method !== 'PATCH') return undefined;
        patches++;
        if (patches === 1) return { status: 409, body: errorBody('REVISION_CONFLICT', { currentRevision: '43', latestAlarm: latest }) };
        return { body: alarm(A2, { title: '가족 아침', time: '07:15', groupId: GROUP_ID, rev: '44' }) };
      },
    });
    await list();
    const ed = await open('가족 아침 식사');
    const minute = within(ed).getByRole('spinbutton', { name: '분' });
    fireEvent.keyDown(minute, { key: '1' });
    fireEvent.keyDown(minute, { key: '5' });
    await act(async () => { fireEvent.click(within(ed).getByRole('button', { name: '저장' })); });
    const dialog = await screen.findByRole('alertdialog', { name: '일정이 먼저 바뀌었어요' });
    expect(dialog.textContent).toContain('민아님이');
    expect(dialog.textContent).not.toMatch(/rev|409/);
    expect((within(dialog).getByRole('radio', { name: /07:40/ }) as HTMLInputElement).checked).toBe(true);
    fireEvent.click(within(dialog).getByRole('radio', { name: /내 변경/ }));
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '고른 대로 저장' })); });
    const second = b.seen.filter((r) => r.method === 'PATCH')[1];
    expect(second.body).toMatchObject({ title: '가족 아침', schedule: { localTime: '07:15' }, baseRevision: '43' });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
  });

  it('under 1024 px the editor is a panel over the page (modal); Escape closes it; from 1280 the inspector shows today and the keys', async () => {
    media.set(EDITOR_OVER, true);
    setup();
    await list();
    fireEvent.click(screen.getByRole('button', { name: '출근 준비' }));
    const panel = await screen.findByRole('dialog', { name: '알람 편집' });
    expect(panel).toHaveAttribute('aria-modal', 'true');
    expect(screen.getByRole('list', { name: '일정', hidden: true }).closest('[inert]')).not.toBeNull();
    await act(async () => { fireEvent.keyDown(panel, { key: 'Escape' }); });
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    // Wider than 1280: the today inspector, gone while editing.
    await act(async () => { changeMedia(EDITOR_OVER, false); changeMedia(INSPECTOR_ALWAYS, true); });
    const today = await screen.findByRole('complementary', { name: /^오늘/ });
    expect(today.textContent).toContain('단축키');
    expect(within(today).getAllByRole('term').map((k) => k.textContent)).toEqual(['N', 'CtrlEnter', 'Esc']);
    fireEvent.click(screen.getByRole('button', { name: '출근 준비' }));
    await editor();
    expect(screen.queryByRole('complementary', { name: /^오늘/ })).toBeNull();
  });

  it('a one-time alarm: its day is the app’s (its time today, or tomorrow once that passed), shown, not chosen', async () => {
    setup();
    await list();
    fireEvent.keyDown(document.body, { key: 'n', code: 'KeyN', altKey: true }); // Alt+N too
    const ed = await editor('새 알람');
    for (const day of ['월요일', '화요일', '수요일', '목요일', '금요일']) fireEvent.click(within(ed).getByRole('button', { name: day }));
    expect(ed.textContent).toContain('한 번');
    const date = within(ed).getByText('날짜').closest('.fr')!;
    expect(date.textContent).toMatch(/오늘|내일/);
  });
});

describe('V3 review', () => {
  it('[P1-1] a picker opened in the editor over the page opens in the editor’s layer, not the page’s root it made inert — also after a picker used it wide', async () => {
    setup();
    await list();
    let ed = await open('출근 준비');
    fireEvent.click(within(ed).getByRole('button', { name: /^시간대/ }));
    await screen.findByRole('combobox', { name: '도시, 나라, UTC 검색' });
    expect(document.getElementById('pop-root')).not.toBeNull(); // wide: the page's root
    fireEvent.keyDown(screen.getByRole('combobox', { name: '도시, 나라, UTC 검색' }), { key: 'Escape' });
    await act(async () => { fireEvent.click(within(ed).getByRole('button', { name: '닫기' })); });
    await waitFor(() => expect(screen.queryByRole('complementary', { name: '알람 편집' })).toBeNull());
    await act(async () => { changeMedia(EDITOR_OVER, true); });
    fireEvent.click(screen.getByRole('button', { name: '출근 준비' }));
    ed = await screen.findByRole('dialog', { name: '알람 편집' });
    expect(document.getElementById('pop-root')!.closest('[inert]')).not.toBeNull(); // the modal made the page's root inert
    fireEvent.click(within(ed).getByRole('button', { name: /^시간대/ }));
    const search = await screen.findByRole('combobox', { name: '도시, 나라, UTC 검색' });
    expect(search.closest('[inert]')).toBeNull();
    expect(search.closest('[data-modal-layer]')).toBe(ed.closest('.insp-host'));
    fireEvent.change(search, { target: { value: 'Los Angeles' } });
    fireEvent.keyDown(search, { key: 'Enter' });
    await waitFor(() => expect(within(ed).getByRole('button', { name: /^시간대/ }).textContent).toContain('UTC−'));
  });

  it('[P1-2] the discard question stays usable when the window narrows under it; the editor becomes modal once it is answered', async () => {
    setup();
    await list();
    const ed = await open('출근 준비');
    fireEvent.change(within(ed).getByRole('textbox', { name: '이름' }), { target: { value: '바뀐 이름' } });
    fireEvent.keyDown(within(ed).getByRole('textbox', { name: '이름' }), { key: 'Escape' });
    const ask = await screen.findByRole('alertdialog', { name: '저장하지 않은 변경이 있어요' });
    await act(async () => { changeMedia(EDITOR_OVER, true); });
    expect(ask.closest('[inert]')).toBeNull();
    expect(screen.queryByRole('dialog', { name: '알람 편집' })).toBeNull(); // waits
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '계속 편집' })); });
    const panel = await screen.findByRole('dialog', { name: '알람 편집' });
    expect(panel).toHaveAttribute('aria-modal', 'true');
    expect((within(panel).getByRole('textbox', { name: '이름' }) as HTMLInputElement).value).toBe('바뀐 이름');
  });

  it('[P2-1] taking part changes what the devices are sent: the editor reads their apply state again', async () => {
    let joined = true;
    const b = setup({
      devices: () => [{ deviceId: 'd1', platform: 'ANDROID', alarmEnabled: true, current: false, displayName: 'Galaxy S24', applyState: joined ? 'APPLIED' : 'OFF' }],
      handle: (s) => {
        if (s.method !== 'PUT') return undefined;
        joined = (s.body as { optedIn: boolean }).optedIn;
        return { body: { ...(alarm(A2, { groupId: GROUP_ID }) as { participation: object }).participation, optedIn: joined, revision: joined ? '3' : '2' } };
      },
    });
    await list();
    const ed = await open('가족 아침 식사');
    expect(await within(ed).findByText('적용됨')).toBeInTheDocument();
    const reads = () => b.seen.filter((r) => r.path === `/alarms/${A2}/devices`).length;
    const before = reads();
    await act(async () => { fireEvent.click(within(ed).getByRole('switch', { name: '가족 아침 식사 내 참여' })); });
    await waitFor(() => expect(reads()).toBeGreaterThan(before));
    expect(await within(within(ed).getByRole('region', { name: '기기별 적용' })).findByText('꺼짐')).toBeInTheDocument();
  });

  it('[P2-2] the plan from today’s 00:00 in the display zone: a ring that went by this morning is on the orbit and in today’s list', async () => {
    const zone = 'Asia/Seoul';
    const today = new Intl.DateTimeFormat('en-CA', { timeZone: zone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(Date.now());
    const midnight = wallInstant(today, '00:00', zone);
    const early = new Date(midnight + 60_000).toISOString(); // 00:01 today: gone by (unless this runs in its first minute)
    media.set(INSPECTOR_ALWAYS, true);
    const b = setup({
      alarms: [alarm(A1, { title: '출근 준비', time: '00:01', days: 127 })],
      plan: (s) => (s.query.from && Date.parse(s.query.from) <= midnight + 60_000 ? [planItem(A1, early, today, { title: '출근 준비' })] : []),
    });
    await list();
    const asked = b.seen.find((r) => r.path === '/plan')!;
    expect(asked.query.from).toBe(new Date(midnight).toISOString());
    const today_ = await screen.findByRole('complementary', { name: /^오늘/ });
    await waitFor(() => expect(within(today_).getByRole('button', { name: /출근 준비/ })).toBeInTheDocument());
    expect(within(today_).getByRole('button', { name: /출근 준비/ }).closest('li')).toHaveClass('past');
    expect(screen.getByRole('region', { name: '오늘' }).querySelectorAll('.star')).toHaveLength(1);
  });
});

describe('V3 follow-up', () => {
  it('a ring that went by today stays on the orbit and in today’s list as gone by, whatever its alarm is now (a one-time alarm that rang)', async () => {
    const zone = 'Asia/Seoul';
    const today = new Intl.DateTimeFormat('en-CA', { timeZone: zone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(Date.now());
    const early = new Date(wallInstant(today, '00:01', zone)).toISOString(); // gone by (unless this runs in the day's first minute)
    media.set(INSPECTOR_ALWAYS, true);
    setup({
      alarms: [alarm(A1, { title: '약 먹기', time: '00:01', days: 0, startDate: today })], // spent: shown off
      plan: () => [planItem(A1, early, today, { title: '약 먹기' })],
    });
    await list();
    expect(screen.getByRole('switch', { name: '약 먹기 켜기' })).toHaveAttribute('aria-checked', 'false');
    const inspector = await screen.findByRole('complementary', { name: /^오늘/ });
    await waitFor(() => expect(within(inspector).getByRole('button', { name: /약 먹기/ }).closest('li')).toHaveClass('past'));
    const stars = screen.getByRole('region', { name: '오늘' }).querySelectorAll('.star');
    expect(stars).toHaveLength(1);
    expect(stars[0]).toHaveClass('done');
  });
});
