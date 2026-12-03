// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { alarm, backend, errorBody, group, GROUP_ID, OTHER_USER, planItem, profile, renderApp, USER_ID, type BackendOptions } from '../test/backend';
import { ACCOUNT_MISMATCH } from '../api';
import type { ChannelLike } from '../ringing/leader';
import { announceServerChange } from './alarmSync';
import '../test/dom';

const A1 = 'a1111111-1111-4111-8111-111111111111';
const A2 = 'a2222222-2222-4222-8222-222222222222';
const A3 = 'a3333333-3333-4333-8333-333333333333';
const A4 = 'a4444444-4444-4444-8444-444444444444';

/** Far enough ahead to never be “today/tomorrow”: 2030-01-02T22:00Z is 07:00 on Thursday 3 January in Seoul. */
const FAR = '2030-01-02T22:00:00Z';

const ALARMS = [
  alarm(A1, { title: '출근 준비', time: '07:00', days: 31 }),
  alarm(A2, { title: '가족 아침 식사', time: '07:30', days: 127, groupId: GROUP_ID, rev: '42', by: '민아' }),
  alarm(A3, { title: '주말 늦잠', time: '09:30', days: 96, enabled: false }),
  alarm(A4, { title: 'LA 팀 회의', time: '08:00', days: 15, zone: 'America/Los_Angeles' }),
];

function setup(handle?: BackendOptions['handle']) {
  const b = backend({
    alarms: ALARMS,
    groups: [group('OWNER')],
    // The server's projection: only A1 has an occurrence in the window (A4 has none — the web must not invent one).
    plan: () => [planItem(A1, FAR, '2030-01-03', { title: '출근 준비' })],
    devices: (id) => [{ deviceId: 'd1', platform: 'ANDROID', alarmEnabled: true, current: false, displayName: 'Galaxy S24',
      applyState: id === A1 ? 'APPLIED' : id === A2 ? 'PENDING' : 'UNKNOWN', appliedRevision: id === A1 ? '12' : undefined }],
    handle,
  });
  window.history.replaceState(null, '', '/schedules');
  renderApp({ fetcher: b.fetcher });
  return b;
}

const row = (name: string) => screen.getByRole('rowheader', { name: new RegExp(name) }).closest('tr')!;

describe('W2 schedules table (server projection only)', () => {
  it('shows each alarm with the server’s next ring, group and repeat words, and device apply state', async () => {
    const { seen } = setup();
    await screen.findByRole('table', { name: '일정' });
    const plan = seen.find((r) => r.path === '/plan')!;
    expect(plan.query).toMatchObject({ displayZoneId: 'Asia/Seoul', formatLocale: 'ko-KR', hourCycle: 'H23' });

    const first = row('출근 준비');
    expect(first.textContent).toContain('평일');
    await waitFor(() => expect(within(first).getAllByRole('cell')[1].textContent).toContain('07:00'));
    expect(within(first).getAllByRole('cell')[1].textContent).toContain('1월 3일');
    await waitFor(() => expect(first.textContent).toContain('적용됨'));

    const family = row('가족 아침 식사');
    expect(family.textContent).toContain('우리 가족');
    await waitFor(() => expect(family.textContent).toContain('서버 저장'));
    expect(within(family).getByRole('switch', { name: '가족 아침 식사 내 참여' }).getAttribute('aria-checked')).toBe('true');

    expect(row('주말 늦잠').textContent).toContain('꺼짐');
    expect(row('주말 늦잠').className).toContain('dim');
    // Enabled, but the server planned nothing in the window: no occurrence is made up on the web.
    const la = row('LA 팀 회의');
    expect(la.textContent).toContain('7일 안에 없음');
    expect(la.textContent).toContain('로스앤젤레스 (UTC');
    await waitFor(() => expect(la.textContent).toContain('확인 전'));
  });

  it('switching a personal alarm off is a CAS write with CSRF and an Idempotency-Key', async () => {
    const { seen } = setup((s) => (s.method === 'PATCH' ? { body: alarm(A1, { title: '출근 준비', enabled: false, rev: '13' }) } : undefined));
    await screen.findByRole('table');
    await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '출근 준비 켜기' })); });
    const patch = await waitFor(() => { const p = seen.find((r) => r.method === 'PATCH'); expect(p).toBeDefined(); return p!; });
    expect(patch.path).toBe(`/alarms/${A1}`);
    expect(patch.body).toEqual({ title: '출근 준비', schedule: { localTime: '07:00', weekdays: 31, zoneId: 'Asia/Seoul', startDate: '2026-10-01', enabled: false }, baseRevision: '12' });
    expect(patch.headers['X-CSRF-Token']).toBe('csrf-1');
    expect(patch.headers['Idempotency-Key']).toMatch(/^[A-Za-z0-9._:-]{8,128}$/);
    expect(await screen.findByText('껐어요')).toBeTruthy();
    expect(screen.getByRole('switch', { name: '출근 준비 켜기' }).getAttribute('aria-checked')).toBe('false');
  });

  it('DI-05: a one-time alarm whose time went by shows off; switched on, it moves to tomorrow in its zone (its 07:00 passed today)', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date('2026-12-02T09:00:00Z')); // 18:00 on 2 December in Seoul
    try {
      const once = alarm(A1, { title: '한 번 알람', days: 0, startDate: '2026-12-01' });
      const b = backend({
        alarms: [once, alarm(A3, { title: '내일 한 번', days: 0, startDate: '2026-12-03' })], groups: [group('OWNER')], plan: () => [], devices: () => [],
        handle: (s) => (s.method === 'PATCH' ? { body: alarm(A1, { title: '한 번 알람', days: 0, startDate: '2026-12-03', rev: '13' }) } : undefined),
      });
      window.history.replaceState(null, '', '/schedules');
      renderApp({ fetcher: b.fetcher });
      await screen.findByRole('table');
      expect(screen.getByRole('switch', { name: '한 번 알람 켜기' }).getAttribute('aria-checked')).toBe('false');
      expect(row('한 번 알람').textContent).toContain('꺼짐');
      expect(row('한 번 알람').className).toContain('dim');
      expect(screen.getByRole('switch', { name: '내일 한 번 켜기' }).getAttribute('aria-checked')).toBe('true');
      await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '한 번 알람 켜기' })); });
      const patch = await waitFor(() => { const p = b.seen.find((r) => r.method === 'PATCH'); expect(p).toBeDefined(); return p!; });
      expect(patch.body).toEqual({ title: '한 번 알람', schedule: { localTime: '07:00', weekdays: 0, zoneId: 'Asia/Seoul', startDate: '2026-12-03', enabled: true }, baseRevision: '12' });
      await waitFor(() => expect(screen.getByRole('switch', { name: '한 번 알람 켜기' }).getAttribute('aria-checked')).toBe('true'));
    } finally {
      vi.useRealTimers();
    }
  });

  it('offline: no write is sent, the user is told', async () => {
    const { seen } = setup();
    await screen.findByRole('table');
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    try {
      await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '출근 준비 켜기' })); });
      expect(await screen.findByText('오프라인에서는 변경할 수 없어요. 연결 후 다시 시도하세요.')).toBeTruthy();
      expect(seen.some((r) => r.method === 'PATCH')).toBe(false);
    } finally {
      Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
    }
  });
});

describe('W2 side peek (?peek=id)', () => {
  it('opens from the row, closing goes back over its history entry (Back does not reopen it)', async () => {
    setup();
    await screen.findByRole('table');
    const before = window.history.length;
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    expect(window.location.search).toBe(`?peek=${A1}`);
    expect(window.history.length).toBe(before + 1);
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    expect(within(peek).getByRole('heading', { level: 2, name: '출근 준비' })).toBeTruthy();
    expect(row('출근 준비').getAttribute('aria-current')).toBe('true');
    // Another row while open replaces the entry.
    fireEvent.click(screen.getByRole('button', { name: 'LA 팀 회의 사이드 피크로 열기' }));
    expect(window.history.length).toBe(before + 1);
    await act(async () => { fireEvent.click(within(screen.getByRole('region', { name: '일정 사이드 피크' })).getByRole('button', { name: '사이드 피크 닫기' })); });
    await waitFor(() => expect(window.location.search).toBe(''));
    await waitFor(() => expect(screen.queryByRole('region', { name: '일정 사이드 피크' })).toBeNull());
  });

  it('a peek that came with the URL closes by replacing the address', async () => {
    window.history.replaceState(null, '', `/schedules?peek=${A1}`);
    const b = backend({ alarms: ALARMS, groups: [group()], plan: () => [] });
    renderApp({ fetcher: b.fetcher });
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    const length = window.history.length;
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '사이드 피크 닫기' })); });
    expect(window.location.search).toBe('');
    expect(window.history.length).toBe(length);
  });

  it('edits and saves with the revision it opened from; the server’s next rings are listed', async () => {
    const { seen } = setup((s) => (s.method === 'PATCH' ? { body: alarm(A1, { title: '일찍 출근', time: '06:30', rev: '13' }) } : undefined));
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    await waitFor(() => expect(within(peek).getByText(/1월 3일/)).toBeTruthy());
    expect(within(peek).queryByRole('button', { name: '저장' })).toBeNull();
    fireEvent.change(within(peek).getByRole('combobox', { name: '시' }), { target: { value: '6' } });
    fireEvent.change(within(peek).getByRole('combobox', { name: '분' }), { target: { value: '30' } });
    fireEvent.change(within(peek).getByRole('textbox', { name: '이름' }), { target: { value: '일찍 출근' } });
    fireEvent.click(within(peek).getByRole('button', { name: '토요일' }));
    expect(within(peek).queryByText('저장하면 rev 13로 내 기기에 보내요')).toBeNull(); // web-simple: the buttons only
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
    const patch = seen.find((r) => r.method === 'PATCH')!;
    expect(patch.body).toEqual({ title: '일찍 출근', schedule: { localTime: '06:30', weekdays: 31 | 32, zoneId: 'Asia/Seoul', startDate: '2026-10-01', enabled: true }, baseRevision: '12' });
    expect(await screen.findByText('저장했어요')).toBeTruthy();
  });

  it('[2026-10-29] any minute 00–59, as on the phone (1-minute steps, not the dial’s 5-minute snap)', async () => {
    const { seen } = setup((s) => (s.method === 'PATCH' ? { body: alarm(A1, { time: '07:07', rev: '13' }) } : undefined));
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    const minute = within(peek).getByRole('combobox', { name: '분' }) as HTMLSelectElement;
    expect([...minute.options].map((o) => o.textContent)).toEqual(Array.from({ length: 60 }, (_, m) => String(m).padStart(2, '0')));
    fireEvent.change(minute, { target: { value: '7' } });
    expect(minute.value).toBe('7');
    expect([...minute.options]).toHaveLength(60); // no extra entry for a value off the 5-minute grid
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
    expect((seen.find((r) => r.method === 'PATCH')!.body as { schedule: { localTime: string } }).schedule.localTime).toBe('07:07');
  });

  it('12-hour account: 오전 12시 (midnight) saves 00:xx, 오후 12시 (noon) 12:xx', async () => {
    const { seen } = setup((s) => {
      if (s.path === '/account/profile') return { body: { ...profile(), hourCycle: 'H12' } };
      return s.method === 'PATCH' ? { body: alarm(A1, { time: '00:00', rev: '13' }) } : undefined;
    });
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    const period = within(peek).getByRole('combobox', { name: '오전/오후' }) as HTMLSelectElement;
    const hour = within(peek).getByRole('combobox', { name: '시' }) as HTMLSelectElement;
    expect(period.selectedOptions[0].textContent).toBe('오전');
    expect(hour.selectedOptions[0].textContent).toBe('7');
    fireEvent.change(hour, { target: { value: '0' } }); // the first entry, “12”
    expect(hour.selectedOptions[0].textContent).toBe('12');
    expect(period.selectedOptions[0].textContent).toBe('오전');
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
    const patches = () => seen.filter((r) => r.method === 'PATCH').map((r) => (r.body as { schedule: { localTime: string } }).schedule.localTime);
    expect(patches()).toEqual(['00:00']);
  });

  it('read-only for members of a group alarm', async () => {
    const b = backend({ alarms: [alarm(A2, { title: '가족 아침 식사', groupId: GROUP_ID, canEdit: false })], groups: [group('MEMBER')], plan: () => [] });
    window.history.replaceState(null, '', `/schedules?peek=${A2}`);
    renderApp({ fetcher: b.fetcher });
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    expect(within(peek).getByText('일정은 그룹 관리자만 바꿀 수 있어요')).toBeTruthy();
    // The schedule is the admins'; my own sound for it is mine to choose (sound-plan 7): that is the only choice here.
    expect(within(peek).queryAllByRole('combobox')).toEqual([within(peek).getByRole('combobox', { name: '알람음' })]);
    expect(within(peek).getAllByRole('button', { pressed: true }).every((d) => (d as HTMLButtonElement).disabled)).toBe(true);
  });
});

describe('W2 409 comparison (same rules as the app)', () => {
  it('shows who/when, lets me pick overlapping fields, and saves on top of the latest revision', async () => {
    const latest = alarm(A2, { title: '가족 아침', time: '07:40', days: 127, groupId: GROUP_ID, rev: '43', by: '민아' });
    let patches = 0;
    const { seen } = setup((s) => {
      if (s.method !== 'PATCH') return undefined;
      patches++;
      if (patches === 1) return { status: 409, body: errorBody('REVISION_CONFLICT', { currentRevision: '43', latestAlarm: latest }) };
      return { body: alarm(A2, { title: '가족 아침', time: '07:15', groupId: GROUP_ID, rev: '44' }) };
    });
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    fireEvent.change(within(peek).getByRole('combobox', { name: '분' }), { target: { value: '15' } });
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });

    const dialog = await screen.findByRole('alertdialog', { name: '일정이 먼저 바뀌었어요' });
    expect(dialog.textContent).toContain('민아님이');
    expect(dialog.textContent).toContain('먼저 저장했어요');
    expect(dialog.textContent).not.toMatch(/rev|409/); // revisions and the code stay in the diagnostics (copy-diet §3)
    // Time: both changed → a choice (latest by default); name: only they changed → kept.
    const time = within(dialog).getByRole('radiogroup', { name: '시각' });
    expect(within(time).getByRole('radio', { checked: true }).textContent).toContain('07:40');
    expect(dialog.textContent).toContain('민아님만 바꿨어요');
    expect(within(dialog).getByRole('button', { name: '고른 대로 저장' })).toBeTruthy();
    fireEvent.click(within(time).getByRole('radio', { name: /내 변경/ }));
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '고른 대로 저장' })); });

    const second = seen.filter((r) => r.method === 'PATCH')[1];
    expect(second.body).toMatchObject({ title: '가족 아침', schedule: { localTime: '07:15' }, baseRevision: '43' });
    expect(second.headers['Idempotency-Key']).not.toBe(seen.filter((r) => r.method === 'PATCH')[0].headers['Idempotency-Key']);
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
  });

  it('my personal alarm: saved first in another tab or on another device of mine, never “지민님이” (web polish); “keep latest” drops my edit', async () => {
    const latest = alarm(A1, { title: '출근', time: '07:00', rev: '13' });
    const { seen } = setup((s) => (s.method === 'PATCH' ? { status: 409, body: errorBody('REVISION_CONFLICT', { currentRevision: '13', latestAlarm: latest }) } : undefined));
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    fireEvent.change(within(peek).getByRole('textbox', { name: '이름' }), { target: { value: '출근 준비!' } });
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
    const dialog = await screen.findByRole('alertdialog');
    expect(dialog.textContent).toContain('다른 탭이나 기기에서');
    expect(dialog.textContent).toContain('다른 곳의 변경');
    expect(dialog.textContent).not.toContain('님이');
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '최신 그대로 두기 (내 변경 버리기)' })); });
    expect(await screen.findByText('최신 일정을 그대로 두었어요')).toBeTruthy();
    expect((within(screen.getByRole('region', { name: '일정 사이드 피크' })).getByRole('textbox', { name: '이름' }) as HTMLInputElement).value).toBe('출근');
    expect(seen.filter((r) => r.method === 'PATCH')).toHaveLength(1);
  });
});

/**
 * DI-05 review (FR-001): a one-time alarm whose time went by shows off and its peek opens off — an edit saved from there does
 * not switch it on. On a 409 the base stays the server's: a change elsewhere does not switch it back on, but one that switched
 * it on there (moved ahead) stands.
 */
describe('W2 peek of a one-time alarm whose time went by', () => {
  const ONCE = alarm(A1, { title: '한 번 알람', days: 0, startDate: '2026-12-01' });
  const at18 = () => { vi.useFakeTimers({ toFake: ['Date'] }); vi.setSystemTime(new Date('2026-12-02T09:00:00Z')); }; // 18:00 in Seoul
  async function open(handle: BackendOptions['handle']) {
    const b = backend({ alarms: [ONCE], groups: [group('OWNER')], plan: () => [], devices: () => [], handle });
    window.history.replaceState(null, '', '/schedules');
    renderApp({ fetcher: b.fetcher });
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '한 번 알람 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    return { b, peek };
  }
  const patches = (b: ReturnType<typeof backend>) => b.seen.filter((r) => r.method === 'PATCH').map((r) => r.body as { schedule: Record<string, unknown> });

  it('opens off and unchanged; a new time is saved off', async () => {
    at18();
    try {
      const { b, peek } = await open((s) => (s.method === 'PATCH' ? { body: alarm(A1, { title: '한 번 알람', days: 0, startDate: '2026-12-01', enabled: false, rev: '13' }) } : undefined));
      expect(within(peek).getByRole('switch', { name: '한 번 알람 켜기' }).getAttribute('aria-checked')).toBe('false');
      expect(within(peek).queryByRole('button', { name: '저장' }), 'opened as shown: nothing to save').toBeNull();
      fireEvent.change(within(peek).getByRole('combobox', { name: '시' }), { target: { value: '8' } });
      await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
      await waitFor(() => expect(patches(b)).toHaveLength(1));
      // A new time moves it to its next date as on Android (Draft.rule; 08:00 passed on 2 December): still off as shown.
      expect(patches(b)[0].schedule).toMatchObject({ localTime: '08:00', weekdays: 0, startDate: '2026-12-03', enabled: false });
    } finally {
      vi.useRealTimers();
    }
  });

  it('an added day is saved off too', async () => {
    at18();
    try {
      const { b, peek } = await open((s) => (s.method === 'PATCH' ? { body: alarm(A1, { title: '한 번 알람', days: 32, enabled: false, rev: '13' }) } : undefined));
      fireEvent.click(within(peek).getByRole('button', { name: '토요일' }));
      await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
      await waitFor(() => expect(patches(b)).toHaveLength(1));
      expect(patches(b)[0].schedule).toMatchObject({ weekdays: 32, enabled: false });
    } finally {
      vi.useRealTimers();
    }
  });

  it('409: a change elsewhere does not switch it back on; switched on there, the latest’s on stands', async () => {
    at18();
    try {
      for (const [latest, enabled, startDate] of [
        // My new time goes to its next date (Draft.rule), whichever start the latest has.
        [alarm(A1, { title: '한 번', days: 0, startDate: '2026-12-01', rev: '13' }), false, '2026-12-03'],
        [alarm(A1, { title: '한 번', days: 0, startDate: '2026-12-03', rev: '13' }), true, '2026-12-03'],
      ] as const) {
        let n = 0;
        const { b, peek } = await open((s) => {
          if (s.method !== 'PATCH') return undefined;
          n++;
          return n === 1 ? { status: 409, body: errorBody('REVISION_CONFLICT', { currentRevision: '13', latestAlarm: latest }) } : { body: latest };
        });
        fireEvent.change(within(peek).getByRole('combobox', { name: '시' }), { target: { value: '8' } });
        await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
        const dialog = await screen.findByRole('alertdialog');
        await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '고른 대로 저장' })); });
        await waitFor(() => expect(patches(b)).toHaveLength(2));
        expect(patches(b)[1].schedule, `latest starting ${startDate}`).toMatchObject({ localTime: '08:00', startDate, enabled });
        cleanup();
      }
    } finally {
      vi.useRealTimers();
    }
  });
});

describe('W2 week calendar', () => {
  it('places the server’s occurrences on the server’s display date; not-joined ones only on request', async () => {
    const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul' }).format(Date.now());
    const later = new Date(Date.now() + 60 * 60_000).toISOString();
    const b = backend({
      alarms: ALARMS, groups: [group()],
      plan: (s) => (s.query.from ? [
        planItem(A1, later, today, { title: '출근 준비' }),
        planItem(A2, later, today, { title: '가족 아침 식사', scope: 'GROUP', optedIn: false }),
        planItem(A4, later, today, { title: 'LA 팀 회의' }),
      ] : []),
    });
    window.history.replaceState(null, '', '/schedules?view=calendar');
    renderApp({ fetcher: b.fetcher });
    const week = await screen.findByRole('list', { name: '이번 주 일정' });
    const day = within(week).getAllByRole('listitem').find((li) => li.getAttribute('aria-current') === 'date')!;
    await waitFor(() => expect(within(day).getByRole('button', { name: /출근 준비/ })).toBeTruthy());
    // Another zone's alarm: the place with the offset, as in the table and the peek (not the bare place or the IANA id).
    const la = within(day).getByRole('button', { name: /LA 팀 회의/ }).querySelector('.ev-z')!.textContent!;
    expect(la).toMatch(/^로스앤젤레스 \(UTC−[78]\) 08:00$/);
    expect(within(day).getByRole('button', { name: /출근 준비/ }).querySelector('.ev-z')).toBeNull();
    expect(within(day).queryByRole('button', { name: /가족 아침 식사/ })).toBeNull();
    fireEvent.click(screen.getByRole('checkbox', { name: '꺼진 일정도 보기' }));
    expect(within(day).getByRole('button', { name: /가족 아침 식사.*참여 안 함/ })).toBeTruthy();
    const calendarPlan = b.seen.find((r) => r.path === '/plan' && r.query.from)!;
    expect(Date.parse(calendarPlan.query.to) - Date.parse(calendarPlan.query.from)).toBe(9 * 86_400_000);
    // The view is in the URL; switching back to the list replaces it.
    fireEvent.click(screen.getByRole('radio', { name: '목록' }));
    expect(window.location.search).toBe('');
  });
});

describe('review alt2 (W2 반려) — reproduced first', () => {
  const latest43 = alarm(A2, { title: '가족 아침 식사', time: '07:40', days: 127, groupId: GROUP_ID, rev: '43', by: '민아' });

  async function editFamilyAndSave(seen: { method: string }[]) {
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    fireEvent.change(within(peek).getByRole('combobox', { name: '분' }), { target: { value: '15' } });
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
    expect(seen.filter((r) => r.method === 'PATCH')).toHaveLength(1);
    return peek;
  }

  it.each(['button', 'escape'] as const)('[H1] “edit again” (%s) keeps the original base and my draft: saving again compares again (409)', async (how) => {
    const { seen } = setup((s) => (s.method === 'PATCH' ? { status: 409, body: errorBody('REVISION_CONFLICT', { currentRevision: '43', latestAlarm: latest43 }) } : undefined));
    await editFamilyAndSave(seen);
    const dialog = await screen.findByRole('alertdialog', { name: '일정이 먼저 바뀌었어요' });
    if (how === 'button') await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '다시 편집' })); });
    else await act(async () => { fireEvent.keyDown(document.activeElement!, { key: 'Escape' }); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    const peek = screen.getByRole('region', { name: '일정 사이드 피크' });
    // My input is still there (07:15), not the latest 07:40, and nothing was picked for me.
    expect((within(peek).getByRole('combobox', { name: '분' }) as HTMLSelectElement).value).toBe('15');
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
    const second = seen.filter((r) => r.method === 'PATCH')[1] as { body: { baseRevision: string; schedule: { localTime: string } } };
    expect(second.body.baseRevision).toBe('42');
    expect(second.body.schedule.localTime).toBe('07:15');
    expect(await screen.findByRole('alertdialog', { name: '일정이 먼저 바뀌었어요' })).toBeTruthy();
  });

  it('[L3] picks that equal the latest send no PATCH and keep the latest', async () => {
    const { seen } = setup((s) => (s.method === 'PATCH' ? { status: 409, body: errorBody('REVISION_CONFLICT', { currentRevision: '43', latestAlarm: latest43 }) } : undefined));
    await editFamilyAndSave(seen);
    const dialog = await screen.findByRole('alertdialog');
    // Time conflicts and keeps the latest by default: the result is the latest as it is.
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '고른 대로 저장' })); });
    expect(seen.filter((r) => r.method === 'PATCH')).toHaveLength(1);
    expect(await screen.findByText('최신 일정을 그대로 두었어요')).toBeTruthy();
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect((within(screen.getByRole('region', { name: '일정 사이드 피크' })).getByRole('combobox', { name: '분' }) as HTMLSelectElement).value).toBe('40');
  });

  it('[M2] a /plan that failed says “couldn’t load”, never “none in 7 days”', async () => {
    setup((s) => (s.path === '/plan' ? { status: 500, body: errorBody('INTERNAL') } : undefined));
    await screen.findByRole('table');
    const la = row('LA 팀 회의');
    await waitFor(() => expect(within(la).getAllByRole('cell')[1].textContent).toBe('불러오지 못했어요.'));
    expect(la.textContent).not.toContain('7일 안에 없음');
  });

  it('[L2] the peek asks /alarms/{id}/plan with the same view as the table', async () => {
    const { seen } = setup();
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    await screen.findByRole('region', { name: '일정 사이드 피크' });
    await waitFor(() => expect(seen.some((r) => r.path === `/alarms/${A1}/plan`)).toBe(true));
    expect(seen.find((r) => r.path === `/alarms/${A1}/plan`)!.query).toMatchObject({ displayZoneId: 'Asia/Seoul', formatLocale: 'ko-KR', hourCycle: 'H23' });
  });
});

describe('review alt2 approval follow-ups', () => {
  it('“edit again” gives back the input as typed (a blank name stays blank, not “알람”)', async () => {
    const latest = alarm(A1, { title: '출근', time: '07:40', rev: '13' });
    const { seen } = setup((s) => (s.method === 'PATCH' ? { status: 409, body: errorBody('REVISION_CONFLICT', { currentRevision: '13', latestAlarm: latest }) } : undefined));
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    fireEvent.change(within(peek).getByRole('textbox', { name: '이름' }), { target: { value: '  ' } });
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
    expect((seen.find((r) => r.method === 'PATCH')!.body as { title: string }).title).toBe('알람');
    const dialog = await screen.findByRole('alertdialog');
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '다시 편집' })); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect((within(screen.getByRole('region', { name: '일정 사이드 피크' })).getByRole('textbox', { name: '이름' }) as HTMLInputElement).value).toBe('  ');
  });
});

describe('web-check 2026-12-03 fixes', () => {
  it('[bug 7] a new alarm saves as it opens (07:00 on weekdays); 취소 closes', async () => {
    const { seen } = setup((s) => (s.method === 'POST' && s.path === '/alarms'
      ? { status: 201, body: alarm('a5555555-5555-4555-8555-555555555555', { title: '알람', time: '07:00', days: 31 }) } : undefined));
    await screen.findByRole('table');
    fireEvent.click(screen.getAllByRole('button', { name: '새 개인 일정' })[0]);
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
    const post = seen.find((r) => r.method === 'POST' && r.path === '/alarms')!;
    expect(post.body).toMatchObject({ scope: 'PERSONAL', title: '알람', schedule: { localTime: '07:00', weekdays: 31, enabled: true } });
  });

  it('[bug 2] a new one-time alarm earlier than now is saved for tomorrow', async () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date('2026-12-03T07:53:00Z')); // 16:53 in Seoul
    try {
      const { seen } = setup((s) => (s.method === 'POST' && s.path === '/alarms'
        ? { status: 201, body: alarm('a5555555-5555-4555-8555-555555555555', { days: 0, startDate: '2026-12-04' }) } : undefined));
      await screen.findByRole('table');
      fireEvent.click(screen.getAllByRole('button', { name: '새 개인 일정' })[0]);
      const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
      for (const day of ['월요일', '화요일', '수요일', '목요일', '금요일']) fireEvent.click(within(peek).getByRole('button', { name: day }));
      await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
      const post = seen.find((r) => r.method === 'POST' && r.path === '/alarms')!;
      expect((post.body as { schedule: unknown }).schedule).toMatchObject({ localTime: '07:00', weekdays: 0, startDate: '2026-12-04' });
    } finally {
      vi.useRealTimers();
    }
  });

  it('[bug 5] a 409 shows the latest alarm and reads its next ring again', async () => {
    const latest = alarm(A1, { title: '출근 준비', time: '08:10', days: 31, rev: '13' });
    const { seen } = setup((s) => (s.method === 'PATCH' ? { status: 409, body: errorBody('REVISION_CONFLICT', { currentRevision: '13', latestAlarm: latest }) } : undefined));
    await screen.findByRole('table');
    await waitFor(() => expect(seen.filter((r) => r.path === '/plan')).toHaveLength(1));
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    fireEvent.change(within(peek).getByRole('combobox', { name: '시' }), { target: { value: '6' } });
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '저장' })); });
    await screen.findByRole('alertdialog');
    await waitFor(() => expect(seen.filter((r) => r.path === '/plan')).toHaveLength(2));
  });

  it('[bug 6] another tab’s write reads the list and the plan again', async () => {
    const { seen } = setup();
    await screen.findByRole('table');
    await waitFor(() => expect(seen.filter((r) => r.path === '/plan')).toHaveLength(1));
    const lists = seen.filter((r) => r.path === '/alarms' && r.method === 'GET').length;
    const other = new BroadcastChannel('larmu:alarms');
    try {
      await act(async () => { other.postMessage({ type: 'alarmsChanged' }); await new Promise((r) => setTimeout(r, 50)); });
      await waitFor(() => expect(seen.filter((r) => r.path === '/alarms' && r.method === 'GET').length).toBe(lists + 1));
      expect(seen.filter((r) => r.path === '/plan')).toHaveLength(2);
    } finally {
      other.close();
    }
  });

  it('[A] a personal alarm is deleted at once with 실행 취소, which makes it again with its sound and snooze', async () => {
    const A9 = 'a9999999-9999-4999-8999-999999999999';
    const mine = { ...alarm(A1, { title: '출근 준비', time: '07:00', days: 31 }) } as Record<string, unknown> & { participation: Record<string, unknown> };
    mine.participation = { ...mine.participation, snoozeMinutes: 10, sound: 'larmu_rain' };
    const b = backend({
      alarms: [mine], groups: [], plan: () => [], devices: () => [],
      handle: (s) => {
        if (s.method === 'DELETE' && s.path === `/alarms/${A1}`) return { body: { ...mine, definition: { ...(mine.definition as object), revision: '13' } } };
        if (s.method === 'POST' && s.path === '/alarms') return { status: 201, body: alarm(A9, { title: '출근 준비', time: '07:00', days: 31 }) };
        if (s.method === 'PUT' && s.path === `/alarms/${A9}/participation`) return { body: { ...(alarm(A9, {}) as { participation: object }).participation, ...(s.body as object), revision: '2' } };
        return undefined;
      },
    });
    window.history.replaceState(null, '', '/schedules');
    renderApp({ fetcher: b.fetcher });
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '삭제' })); });
    expect(screen.queryByRole('alertdialog'), 'personal: no question first (as the app’s list)').toBeNull();
    const del = b.seen.find((r) => r.method === 'DELETE')!;
    expect(del.query).toMatchObject({ baseRevision: '12' });
    await waitFor(() => expect(screen.queryByRole('region', { name: '일정 사이드 피크' })).toBeNull());
    await waitFor(() => expect(screen.queryByRole('rowheader', { name: /출근 준비/ })).toBeNull());
    expect(screen.queryByText('이 일정은 삭제됐어요.')).toBeNull();
    const undo = await screen.findByRole('button', { name: '실행 취소' });
    expect(undo.closest('.web-toast')!.textContent).toContain('삭제했어요');
    await act(async () => { fireEvent.click(undo); });
    await waitFor(() => expect(b.seen.find((r) => r.method === 'PUT')).toBeTruthy());
    const post = b.seen.find((r) => r.method === 'POST' && r.path === '/alarms')!;
    expect(post.body).toMatchObject({ scope: 'PERSONAL', title: '출근 준비', schedule: { localTime: '07:00', weekdays: 31 } });
    expect(b.seen.find((r) => r.method === 'PUT')!.body).toMatchObject({ optedIn: true, snoozeMinutes: 10, sound: 'larmu_rain' });
    // Codex H1: both requests name the account that deleted it; the server does nothing for another one.
    expect([post, b.seen.find((r) => r.method === 'PUT')!].map((r) => r.headers['X-Expected-User'])).toEqual([USER_ID, USER_ID]);
    await screen.findByRole('rowheader', { name: /출근 준비/ });
  });

  it('[A] a group alarm asks first (it goes for every member) and has no undo', async () => {
    const { seen } = setup((s) => (s.method === 'DELETE' ? { body: alarm(A2, { groupId: GROUP_ID, rev: '43' }) } : undefined));
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    fireEvent.click(within(peek).getByRole('button', { name: '삭제' }));
    const ask = await screen.findByRole('alertdialog', { name: '‘가족 아침 식사’을 삭제할까요?' });
    expect(ask.textContent).toContain('그룹 알람은 모든 멤버에게서 사라져요.');
    expect(seen.find((r) => r.method === 'DELETE')).toBeUndefined();
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '삭제' })); });
    await waitFor(() => expect(seen.find((r) => r.method === 'DELETE')).toBeTruthy());
    expect(await screen.findByText('삭제했어요')).toBeTruthy();
    expect(screen.queryByRole('button', { name: '실행 취소' })).toBeNull();
  });

  /** A personal alarm deleted from its peek (the 실행 취소 toast up); [who]: the account the server's session is now. */
  async function deletedWithUndo(who: () => string, sessionChannel?: () => ChannelLike) {
    const A9 = 'a9999999-9999-4999-8999-999999999999';
    const mine = alarm(A1, { title: '출근 준비', time: '07:00', days: 31 });
    const b = backend({
      alarms: [mine], groups: [], plan: () => [], devices: () => [],
      handle: (s) => {
        if (s.path === '/account/profile' && who() !== USER_ID) return { body: profile(who(), '태오') };
        if (s.method === 'DELETE' && s.path === `/alarms/${A1}`) return { body: { ...mine, definition: { ...(mine.definition as object), revision: '13' } } };
        if (s.method === 'POST' && s.path === '/alarms') return { status: 201, body: alarm(A9, { title: '출근 준비', time: '07:00', days: 31 }) };
        return undefined;
      },
    });
    window.history.replaceState(null, '', '/schedules');
    renderApp({ fetcher: b.fetcher, sessionChannel });
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '삭제' })); });
    await screen.findByRole('button', { name: '실행 취소' });
    return b;
  }

  it('[Codex H1] 실행 취소 belongs to the account that deleted: another account signed in here, and the toast goes', async () => {
    let channel: ChannelLike | null = null;
    let who = USER_ID;
    const b = await deletedWithUndo(() => who, () => (channel = { onmessage: null, postMessage: () => {}, close() {} }));
    who = OTHER_USER; // another tab signed in as someone else
    await act(async () => {
      channel!.onmessage?.({ data: { type: 'signedIn', userId: OTHER_USER } } as MessageEvent);
      await new Promise((r) => setTimeout(r, 0));
    });
    await waitFor(() => expect(screen.queryByRole('button', { name: '실행 취소' })).toBeNull());
    expect(b.seen.find((r) => r.method === 'POST' && r.path === '/alarms')).toBeUndefined();
  });

  it('[Codex H1] the cookie another account’s by the time 실행 취소 is sent — nothing is made there, and no token of that account’s is fetched for it', async () => {
    // The server's checks, faked: the session is the cookie's ([who]), its CSRF token is bound to it, X-Expected-User is compared
    // with it. CSRF first here (the worse order: the real server answers 409 before it). The refused token has the cookie asked
    // anew: it is another account's session, so the write is not sent again (5th round) — it went once, naming the account that
    // deleted, with that account's token.
    let who = USER_ID;
    const made: string[] = [];
    const A9 = 'a9999999-9999-4999-8999-999999999999';
    const mine = alarm(A1, { title: '출근 준비', time: '07:00', days: 31 });
    const b = backend({
      alarms: [mine], groups: [], plan: () => [], devices: () => [],
      handle: (s) => {
        if (s.path === '/sessions/csrf') return { body: { csrfToken: `csrf-${who}` } };
        if (s.path === '/account/profile' && who !== USER_ID) return { body: profile(who, '태오') };
        if (s.method === 'DELETE' && s.path === `/alarms/${A1}`) return { body: { ...mine, definition: { ...(mine.definition as object), revision: '13' } } };
        if (s.method === 'POST' && s.path === '/alarms') {
          if (s.headers['X-CSRF-Token'] !== `csrf-${who}`) return { status: 403, body: errorBody('CSRF_REQUIRED') };
          const expected = s.headers['X-Expected-User'];
          if (expected !== undefined && expected !== who) return { status: 409, body: errorBody(ACCOUNT_MISMATCH) };
          made.push(who);
          return { status: 201, body: alarm(A9, { title: '출근 준비', time: '07:00', days: 31 }) };
        }
        return undefined;
      },
    });
    window.history.replaceState(null, '', '/schedules');
    renderApp({ fetcher: b.fetcher });
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }));
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    await act(async () => { fireEvent.click(within(peek).getByRole('button', { name: '삭제' })); });
    const undo = await screen.findByRole('button', { name: '실행 취소' });
    who = OTHER_USER; // another tab signed in as someone else; this one has not heard yet
    await act(async () => { fireEvent.click(undo); });
    expect(await screen.findByText('되돌리지 못했어요')).toBeTruthy();
    const posts = b.seen.filter((r) => r.method === 'POST' && r.path === '/alarms');
    expect(posts.map((r) => [r.headers['X-CSRF-Token'], r.headers['X-Expected-User']]), 'sent once: not again with the other account’s token')
      .toEqual([[`csrf-${USER_ID}`, USER_ID]]);
    expect(made).toEqual([]);
    expect(b.seen.filter((r) => r.method === 'PUT')).toEqual([]);
  });

  it('[Codex M3] a read asked before a save and answered after it does not bring the old alarm back; reads do not run side by side', async () => {
    let list = [alarm(A1, { title: '출근 준비', time: '07:00', days: 31 })];
    const b = backend({
      alarms: [], groups: [], plan: () => [], devices: () => [],
      handle: (s) => {
        if (s.method === 'GET' && s.path === '/alarms') return { body: { alarms: list } };
        if (s.method === 'PATCH' && s.path === `/alarms/${A1}`) {
          list = [alarm(A1, { title: '출근 준비', time: '07:00', days: 31, enabled: false, rev: '13' })];
          return { body: list[0] };
        }
        return undefined;
      },
    });
    let hold: Promise<void> | null = null;
    let release!: () => void;
    const fetcher = (async (input: RequestInfo | URL, init?: RequestInit) => {
      const answer = b.fetcher(input, init); // answered with the list as it is now (a read made before the save)
      if (hold && new URL(String(input), 'https://x').pathname.endsWith('/v1/alarms') && (init?.method ?? 'GET') === 'GET') await hold;
      return answer;
    }) as typeof fetch;
    window.history.replaceState(null, '', '/schedules');
    renderApp({ fetcher });
    await screen.findByRole('table');
    const reads = () => b.seen.filter((r) => r.method === 'GET' && r.path === '/alarms').length;
    expect(reads()).toBe(1);

    hold = new Promise<void>((r) => { release = r; });
    await act(async () => { announceServerChange(); announceServerChange(); }); // the server's event and the tab coming back together
    expect(reads(), 'one read in flight, not two').toBe(2);
    await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '출근 준비 켜기' })); });
    await screen.findByText('껐어요');
    expect(screen.getByRole('switch', { name: '출근 준비 켜기' }).getAttribute('aria-checked')).toBe('false');
    hold = null;
    await act(async () => { release(); await new Promise((r) => setTimeout(r, 0)); });
    // The old list (asked before the save) came back: the save's answer stays over it.
    expect(screen.getByRole('switch', { name: '출근 준비 켜기' }).getAttribute('aria-checked')).toBe('false');
    // The reads asked meanwhile ran once more, after it — and it has the save.
    await waitFor(() => expect(reads()).toBe(3));
    await act(async () => { await new Promise((r) => setTimeout(r, 0)); });
    expect(screen.getByRole('switch', { name: '출근 준비 켜기' }).getAttribute('aria-checked')).toBe('false');
  });
});
