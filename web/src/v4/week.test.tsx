// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import '../ds/testMatchers';
import { alarm, backend, group, GROUP_ID, planItem, renderApp } from '../test/backend';
import { media } from '../test/dom';
import { halfWidth, HALF_COLUMN_MIN, HOUR, place, TWO_LANES_MIN, WEEK_STRIP } from './WeekView';

/*
 * Web v4 V4 (docs/web-v4-plan.md 3.2): the week as the old WeekCalendar has it (schedules.test.tsx “W2 week calendar”,
 * layout.test.tsx “week”) — the server's occurrences on the server's display date, not-joined ones on request, another zone
 * said — now over an hour grid with the weeks to move through, a new alarm from an empty place, and the strip of days when
 * narrow.
 */
afterEach(() => { document.documentElement.classList.remove('v4'); });

const A1 = 'a1111111-1111-4111-8111-111111111111';
const A2 = 'a2222222-2222-4222-8222-222222222222';
const A4 = 'a4444444-4444-4444-8444-444444444444';
const ZONE = 'Asia/Seoul';
const dateOf = (at: number) => new Intl.DateTimeFormat('en-CA', { timeZone: ZONE, year: 'numeric', month: '2-digit', day: '2-digit' }).format(at);
const ALARMS = [
  alarm(A1, { title: '출근 준비', time: '07:00', days: 31 }),
  alarm(A2, { title: '가족 아침 식사', time: '07:30', days: 127, groupId: GROUP_ID }),
  alarm(A4, { title: 'LA 팀 회의', time: '08:00', days: 15, zone: 'America/Los_Angeles' }),
];

function setup(path = '/schedules?view=calendar') {
  const today = dateOf(Date.now());
  const later = new Date(Date.now() + 60 * 60_000);
  const b = backend({
    alarms: ALARMS, groups: [group()],
    plan: (s) => (s.query.from && Date.parse(s.query.from) <= Date.now() && Date.parse(s.query.to) > Date.now() ? [
      planItem(A1, later.toISOString(), dateOf(later.getTime()), { title: '출근 준비' }),
      planItem(A2, later.toISOString(), dateOf(later.getTime()), { title: '가족 아침 식사', scope: 'GROUP', optedIn: false }),
      planItem(A4, later.toISOString(), dateOf(later.getTime()), { title: 'LA 팀 회의' }),
    ] : []),
  });
  window.history.replaceState(null, '', path);
  renderApp({ fetcher: b.fetcher, v4: true });
  return { b, today, laterDate: dateOf(later.getTime()) };
}
const weekPlans = (b: ReturnType<typeof backend>) => b.seen.filter((r) => r.path === '/plan' && r.query.from && Date.parse(r.query.to) - Date.parse(r.query.from) === 9 * 86_400_000);

describe('v4 week', () => {
  it('seven days, the server’s occurrences on the server’s display date; not-joined ones only on request; another zone said', async () => {
    const { b, laterDate } = setup();
    const day = await waitFor(() => { const d = document.querySelector<HTMLElement>(`.wc[data-date="${laterDate}"]`); expect(d).not.toBeNull(); return d!; });
    expect(screen.getAllByRole('group').filter((g) => g.classList.contains('wc'))).toHaveLength(7);
    await waitFor(() => expect(within(day).getByRole('button', { name: /출근 준비/ })).toBeInTheDocument());
    expect(within(day).getByRole('button', { name: /LA 팀 회의/ }).getAttribute('aria-label')).toMatch(/로스앤젤레스 \(UTC−[78]\) 08:00$/);
    expect(within(day).queryByRole('button', { name: /가족 아침 식사/ })).toBeNull();
    fireEvent.click(screen.getByRole('checkbox', { name: '꺼진 일정도 보기' }));
    expect(within(day).getByRole('button', { name: /가족 아침 식사.*참여 안 함/ })).toBeInTheDocument();
    expect(weekPlans(b)).toHaveLength(1); // the week asked with a day either side (the old week's window)
    expect(document.querySelector('.wc[aria-current="date"] .nowl')).not.toBeNull(); // now, on today
    fireEvent.click(within(day).getByRole('button', { name: /출근 준비/ }));
    expect(await screen.findByRole('complementary', { name: '알람 편집' })).toBeInTheDocument();
    expect(window.location.search).toContain(`peek=${A1}`);
  });

  it('the weeks: next and previous ask their own week; “오늘” comes back to this one', async () => {
    const { b } = setup();
    const label = await screen.findByRole('heading', { level: 2, name: /–|~|-/ });
    const thisWeek = label.textContent;
    const today = screen.getByRole('button', { name: '오늘' });
    expect((today as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(screen.getByRole('button', { name: '다음 주' }));
    await waitFor(() => expect(weekPlans(b)).toHaveLength(2));
    const [first, second] = weekPlans(b);
    expect(Date.parse(second.query.from) - Date.parse(first.query.from)).toBe(7 * 86_400_000);
    expect(label.textContent).not.toBe(thisWeek);
    expect(document.querySelector('.nowl')).toBeNull(); // today is not in that week
    fireEvent.click(screen.getByRole('button', { name: '이전 주' }));
    fireEvent.click(screen.getByRole('button', { name: '이전 주' }));
    await waitFor(() => expect(Date.parse(weekPlans(b).at(-1)!.query.from) - Date.parse(first.query.from)).toBe(-7 * 86_400_000));
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '오늘' })); });
    expect(label.textContent).toBe(thisWeek);
  });

  it('pressing an empty place opens a new alarm on that weekday at that quarter hour, saved as it opens', async () => {
    const { today } = setup();
    const day = await waitFor(() => { const d = document.querySelector<HTMLElement>(`.wc[data-date="${today}"]`); expect(d).not.toBeNull(); return d!; });
    fireEvent.mouseMove(day, { clientY: 7.25 * HOUR + 3 });
    expect(day.querySelector('.ghost')!.textContent).toBe('+ 07:15');
    fireEvent.click(day, { clientY: 7.25 * HOUR + 3 });
    const ed = await screen.findByRole('complementary', { name: '새 알람' });
    expect(within(ed).getByRole('spinbutton', { name: '시' })).toHaveAttribute('aria-valuenow', '7');
    expect(within(ed).getByRole('spinbutton', { name: '분' })).toHaveAttribute('aria-valuenow', '15');
    const weekday = new Intl.DateTimeFormat('ko-KR', { timeZone: 'UTC', weekday: 'long' }).format(Date.parse(`${today}T12:00:00Z`));
    const pressed = within(within(ed).getByRole('group', { name: '반복 요일' })).getAllByRole('button').filter((d) => d.getAttribute('aria-pressed') === 'true');
    expect(pressed.map((d) => d.getAttribute('aria-label'))).toEqual([weekday]);
    expect((within(ed).getByRole('button', { name: '저장' }) as HTMLButtonElement).disabled).toBe(false);
  });

  it('narrow: the days as tabs (today chosen, arrows move) and the chosen day’s list; an empty day says so', async () => {
    media.set(WEEK_STRIP, true);
    const { laterDate } = setup();
    const tabs = await screen.findByRole('tablist');
    const selected = within(tabs).getAllByRole('tab').find((t) => t.getAttribute('aria-selected') === 'true')!;
    const panel = screen.getByRole('tabpanel');
    if (selected.id.endsWith(laterDate)) await waitFor(() => expect(within(panel).getByRole('button', { name: /출근 준비/ })).toBeInTheDocument());
    fireEvent.keyDown(selected, { key: 'ArrowRight' });
    const next = within(tabs).getAllByRole('tab').find((t) => t.getAttribute('aria-selected') === 'true')!;
    expect(next).not.toBe(selected);
    expect(document.activeElement).toBe(next);
    if (!next.id.endsWith(laterDate)) expect(within(screen.getByRole('tabpanel')).getByText('일정 없음')).toBeInTheDocument();
  });
});

describe('v4 week: placing the flags', () => {
  const at = (hm: string) => planItem(A1, new Date(Date.parse(`2026-12-10T${hm}:00+09:00`)).toISOString(), '2026-12-10');
  it('each on its time; two close ones side by side where there is room, else the later one below; press areas never meet', () => {
    const two = place([at('07:00'), at('07:30')], ZONE, 2);
    expect(two.map((p) => [p.lane, p.half])).toEqual([[0, true], [1, true]]);
    expect(two[0].top).toBeCloseTo(7 * HOUR - 18);
    expect(two[1].top).toBeCloseTo(7.5 * HOUR - 18);
    const one = place([at('07:00'), at('07:30')], ZONE, 1);
    expect(one.map((p) => p.lane)).toEqual([0, 0]);
    expect(one[1].top - one[0].top).toBeGreaterThanOrEqual(44); // 36 to see + 4 above and below each: touching, not overlapping
    const three = place([at('07:00'), at('07:10'), at('07:20')], ZONE, 2);
    expect(three[2].top - three[0].top).toBeGreaterThanOrEqual(44);
    const apart = place([at('07:00'), at('09:00')], ZONE, 2);
    expect(apart.map((p) => p.half)).toEqual([false, false]);
    expect(place([at('00:00')], ZONE, 1)[0].top).toBeGreaterThanOrEqual(4); // never above the first hour line
  });
});

describe('V4 review', () => {
  it('[P2-1] two lanes only where a half flag is 44 wide to press: at the threshold it is, a pixel under it there is one lane', () => {
    expect((TWO_LANES_MIN - 48) / 7).toBe(HALF_COLUMN_MIN);
    expect(halfWidth(HALF_COLUMN_MIN)).toBeGreaterThanOrEqual(44 + 1 / 16);
    expect(halfWidth(HALF_COLUMN_MIN - 1)).toBeGreaterThanOrEqual(44); // the spare pixel
    expect(halfWidth(96)).toBeLessThan(44); // the old threshold's column: 43.5
  });

  it('[P2-2] the day summer time ends: laid out by where they sit — 01:15 of the second hour above 01:45 of the first, press areas apart', () => {
    const z = 'America/New_York'; // 2026-11-01 02:00 EDT → 01:00 EST
    const first = planItem(A1, '2026-11-01T05:45:00Z', '2026-11-01'); // 01:45 EDT
    const second = planItem(A2, '2026-11-01T06:15:00Z', '2026-11-01'); // 01:15 EST, an hour of instants later
    const out = place([first, second], z, 1);
    expect(out.map((p) => p.item.alarmId)).toEqual([A2, A1]);
    expect(out[0].top).toBeCloseTo(1.25 * HOUR - 18);
    expect(out[1].top - out[0].top).toBeGreaterThanOrEqual(44);
    const twice = place([planItem(A1, '2026-11-01T05:30:00Z', '2026-11-01'), planItem(A2, '2026-11-01T06:30:00Z', '2026-11-01')], z, 2); // 01:30 both
    expect(twice.map((p) => [p.lane, p.half])).toEqual([[0, true], [1, true]]);
  });

  it('[P2-3] the strip: ← → Home End move the day, ↑ ↓ do not; an empty day’s panel can be reached by Tab', async () => {
    media.set(WEEK_STRIP, true);
    setup();
    const tabs = await screen.findByRole('tablist');
    const all = within(tabs).getAllByRole('tab');
    const chosen = () => all.findIndex((t) => t.getAttribute('aria-selected') === 'true');
    const start = chosen();
    fireEvent.keyDown(all[start], { key: 'ArrowDown' });
    fireEvent.keyDown(all[start], { key: 'ArrowUp' });
    expect(chosen()).toBe(start);
    fireEvent.keyDown(all[start], { key: 'End' });
    expect(chosen()).toBe(6);
    fireEvent.keyDown(all[6], { key: 'Home' });
    expect(chosen()).toBe(0);
    fireEvent.keyDown(all[0], { key: 'ArrowLeft' });
    expect(chosen()).toBe(6);
    // A day with nothing (a week ahead has nothing in this backend's plan).
    fireEvent.click(screen.getByRole('button', { name: '다음 주' }));
    const panel = await screen.findByRole('tabpanel');
    await waitFor(() => expect(within(panel).getByText('일정 없음')).toBeInTheDocument());
    expect(panel.getAttribute('tabindex')).toBe('0');
  });
});
