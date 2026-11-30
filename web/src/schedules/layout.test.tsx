// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { alarm, backend, group, GROUP_ID, planItem, renderApp, type BackendOptions } from '../test/backend';
import { changeMedia, media } from '../test/dom';
import { SCHEDULE_LIST } from './SchedulesPage';

/*
 * Web v2 step 3 (design/web-v2 일정 목록·일정 피크·오류·빈 상태): a narrow panel lists the schedules, no alarm offers the
 * next step in place, the peek keeps the days on one line and folds what is advanced, an empty day of the week says so.
 */
const A1 = 'a1111111-1111-4111-8111-111111111111';
const A2 = 'a2222222-2222-4222-8222-222222222222';
const A3 = 'a3333333-3333-4333-8333-333333333333';
const FAR = '2030-01-02T22:00:00Z';

function open(o: { alarms?: unknown[]; failed?: boolean; path?: string; handle?: BackendOptions['handle'] } = {}) {
  const b = backend({
    handle: o.handle,
    alarms: o.alarms ?? [alarm(A1, { title: '출근 준비', time: '07:00', days: 31 }), alarm(A2, { title: '가족 아침 식사', time: '07:30', days: 127, groupId: GROUP_ID })],
    groups: [group('OWNER')],
    plan: () => [planItem(A1, FAR, '2030-01-03', { title: '출근 준비' })],
    devices: (id) => [{ deviceId: 'd1', platform: 'ANDROID', alarmEnabled: true, current: false, displayName: 'Galaxy S24',
      applyState: o.failed && id === A2 ? 'FAILED' : 'APPLIED', appliedRevision: '1' }],
  });
  window.history.replaceState(null, '', o.path ?? '/schedules');
  renderApp({ fetcher: b.fetcher });
  return b;
}

describe('schedules list (a narrow panel)', () => {
  it('rows say time, name and group, the next ring and apply state; the switch stays; a row opens the peek', async () => {
    media.set(SCHEDULE_LIST, true);
    open();
    const list = await screen.findByRole('list', { name: '일정' });
    expect(screen.queryByRole('table')).toBeNull();
    const items = within(list).getAllByRole('listitem');
    expect(items).toHaveLength(2);
    const first = items[0]!;
    expect(first.textContent).toContain('07:00');
    expect(first.textContent).toContain('출근 준비');
    await waitFor(() => expect(first.textContent).toContain('적용됨'));
    expect(within(first).getByRole('switch', { name: '출근 준비 켜기' })).toBeTruthy();
    const openButton = within(first).getByRole('button', { name: '출근 준비 사이드 피크로 열기' });
    const described = openButton.getAttribute('aria-describedby')!.split(' ').map((id) => document.getElementById(id)!.textContent).join(' ');
    expect(described).toContain('07:00');
    expect(described).toContain('개인');
    expect(described).toContain('적용됨');
    fireEvent.click(openButton);
    expect(window.location.search).toContain('peek=');
    expect(first.getAttribute('aria-current')).toBe('true');
  });
});

describe('no alarm yet', () => {
  it('the reason and “새 개인 일정” in the panel, which opens a new one', async () => {
    open({ alarms: [] });
    const panel = (await screen.findByText('아직 일정이 없어요. 새 개인 일정을 만들어 보세요.')).closest('section')!;
    fireEvent.click(within(panel).getByRole('button', { name: '새 개인 일정' }));
    expect(new URLSearchParams(window.location.search).get('peek')).toBe('new');
  });
});

describe('peek', () => {
  it('the repeat days sit on one line under their name; advanced and devices are folded', async () => {
    open();
    fireEvent.click(await screen.findByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    const days = within(peek).getByRole('group', { name: '반복 요일' });
    expect(days.closest('.prop')!.classList.contains('prop-stack')).toBe(true);
    const advanced = within(peek).getByText('고급 설정').closest('details')!;
    expect(advanced.open).toBe(false);
    expect(within(advanced).getByText('해제 범위')).toBeTruthy();
    const more = within(peek).getByText('다음 울림·기기 적용').closest('details')!;
    await waitFor(() => expect(within(more).getByRole('table')).toBeTruthy());
    expect(more.open).toBe(false);
    // Web v2 step 5: under the devices, the one line and its “ⓘ” (the long sentence is the help's).
    expect(within(more).getByText('기기 적용은 울림 기록과 달라요.')).toBeTruthy();
    expect(within(more).getByRole('button', { name: '기기 적용 설명' })).toBeTruthy();
    expect(more.textContent).not.toContain('적용됨은 그 기기에 예약을 마쳤다는 뜻이지');
  });

  it('a device that could not schedule it: its fold opens by itself, with “resend”', async () => {
    open({ failed: true });
    fireEvent.click(await screen.findByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    const more = within(peek).getByText('다음 울림·기기 적용').closest('details')!;
    await waitFor(() => expect(more.open).toBe(true));
    expect(within(more).getByRole('button', { name: /다시 보내기/ })).toBeTruthy();
  });

  it('after a resend that worked the fold stays open; once the person folds it, it stays folded', async () => {
    const o = { failed: true, handle: (s: { path: string }) => (s.path === '/devices/d1/resync' ? { status: 204 } : undefined) };
    open(o);
    fireEvent.click(await screen.findByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    const more = within(peek).getByText('다음 울림·기기 적용').closest('details')!;
    const resend = await within(more).findByRole('button', { name: /다시 보내기/ });
    o.failed = false; // the device applies it this time
    fireEvent.click(resend);
    await waitFor(() => expect(within(more).queryByRole('button', { name: /다시 보내기/ })).toBeNull());
    expect(more.open).toBe(true);

    more.open = false; // the person folds it (summary click)
    fireEvent(more, new Event('toggle'));
    await act(async () => {});
    expect(more.open).toBe(false);
  });
});

describe('step 3 review', () => {
  it('from an alarm with a failed device to one without: the second one\'s fold stays folded', async () => {
    open({ failed: true });
    fireEvent.click(await screen.findByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' }));
    const fold = () => within(screen.getByRole('region', { name: '일정 사이드 피크' })).getByText('다음 울림·기기 적용').closest('details')!;
    await waitFor(() => expect(fold().open).toBe(true));
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    await waitFor(() => expect(within(screen.getByRole('region', { name: '일정 사이드 피크' })).getByRole('heading', { level: 2 }).textContent).toBe('출근 준비'));
    await waitFor(() => expect(within(fold()).getByRole('table').textContent).toContain('적용됨'));
    expect(fold().open).toBe(false);
  });

  it('“advanced” folds again for another alarm', async () => {
    open({ alarms: [alarm(A2, { title: '가족 아침 식사', time: '07:30', days: 127, groupId: GROUP_ID }),
      alarm(A3, { title: '주말 장보기', time: '10:00', days: 64, groupId: GROUP_ID })] });
    fireEvent.click(await screen.findByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' }));
    const advanced = () => within(screen.getByRole('region', { name: '일정 사이드 피크' })).getByText('고급 설정').closest('details')!;
    advanced().open = true;
    fireEvent.click(screen.getByRole('button', { name: '주말 장보기 사이드 피크로 열기' }));
    await waitFor(() => expect(within(screen.getByRole('region', { name: '일정 사이드 피크' })).getByRole('heading', { level: 2 }).textContent).toBe('주말 장보기'));
    expect(advanced().open).toBe(false);
  });

  it('the table became a list while the peek was open: closing gives focus to the alarm\'s list row, then to its table row again', async () => {
    open();
    const tableRow = await screen.findByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' });
    tableRow.focus();
    fireEvent.click(tableRow);
    await screen.findByRole('region', { name: '일정 사이드 피크' });
    act(() => changeMedia(SCHEDULE_LIST, true)); // the panel narrowed beside the peek
    expect(screen.getByRole('list', { name: '일정' })).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '사이드 피크 닫기' }));
    await waitFor(() => expect(screen.queryByRole('region', { name: '일정 사이드 피크' })).toBeNull());
    const listRow = within(screen.getByRole('list', { name: '일정' })).getByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' });
    expect(document.activeElement).toBe(listRow);
    act(() => changeMedia(SCHEDULE_LIST, false)); // and widened again without the peek
    expect(document.activeElement).toBe(within(screen.getByRole('table')).getByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' }));
  });
});

describe('week', () => {
  it('an empty day says so in a word (for screen readers in seven columns, shown in the list of days)', async () => {
    open({ path: '/schedules?view=calendar' });
    const week = await screen.findByRole('list', { name: '이번 주 일정' });
    await act(async () => {});
    expect(within(week).getAllByText('일정 없음').length).toBeGreaterThan(0);
  });
});
