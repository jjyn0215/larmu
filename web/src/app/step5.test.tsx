// @vitest-environment jsdom
import { act, fireEvent, screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { NAV_DRAWER, NAV_WIDE, resetNavChoiceForTests } from '../layout/navLayout';
import { backend, group, member, renderApp, tokens, USER_ID, type BackendOptions } from '../test/backend';
import { media } from '../test/dom';

/*
 * Web v2 step 5 (design/web-v2 문구를 줄이는 위치, 문제 6): this browser's ringing in a few words in the top bar at every width,
 * the longer explanations in one help dialog, “ⓘ” with one sentence where a screen keeps a short line, notes folded under
 * “자세히”, and the next step when there is no group.
 */
const MINA = '44444444-4444-4444-8444-444444444444';

function open(path: string, o: Partial<BackendOptions> = {}, lang: 'ko' | 'en' = 'ko') {
  const b = backend({ groups: [group('OWNER')], members: [member(USER_ID, '지민', 'OWNER'), member(MINA, '민아', 'ADMIN')], ...o });
  window.history.replaceState(null, '', path);
  renderApp({ fetcher: b.fetcher, tokenSource: tokens(), lang });
  return b;
}
afterEach(() => { vi.useRealTimers(); resetNavChoiceForTests(); });

describe('top bar', () => {
  it('wide: one bar above the nav — the ringing state with its way to the setting, and “도움말”; no repeated sentences', async () => {
    media.set(NAV_WIDE, true);
    open('/schedules');
    await screen.findByRole('navigation', { name: '관리 메뉴' });
    const bar = screen.getByRole('banner');
    const ring = within(bar).getByRole('note', { name: '이 브라우저의 울림' });
    expect(ring.textContent).toBe('보조 울림 꺼짐켜기');
    expect(within(bar).getByRole('button', { name: '도움말' })).toBeTruthy();
    expect(within(bar).queryByRole('button', { name: '메뉴 열기' })).toBeNull();
    expect(document.body.textContent).not.toContain('켜면 탭이 열려 있을 때만 보조 알람으로 울려요');
  });

  it('up to 1023px: the menu, the name, the ringing and “도움말” share the one bar', async () => {
    media.set(NAV_DRAWER, true);
    open('/schedules');
    const bar = (await screen.findByRole('button', { name: '메뉴 열기' })).closest('header')!;
    expect(screen.getAllByRole('banner')).toEqual([bar]);
    expect(within(bar).getByRole('note').dataset.state).toBe('off');
    expect(within(bar).getByRole('button', { name: '도움말' })).toBeTruthy();
  });

  it('“도움말” pressed without taking focus (Safari): closing the help still gives focus back to it (review 3)', async () => {
    media.set(NAV_WIDE, true);
    open('/groups');
    const button = await screen.findByRole('button', { name: '도움말' });
    expect(document.activeElement).not.toBe(button);
    fireEvent.click(button); // a click that does not focus the button
    const help = screen.getByRole('dialog', { name: '도움말' });
    fireEvent.click(within(help).getByRole('button', { name: '닫기' }));
    await act(async () => { await new Promise((r) => setTimeout(r, 200)); });
    expect(document.activeElement).toBe(button);
  });

  it('“도움말” opens the help — ringing on the web, reading apply states, the web and the app — and Esc gives focus back', async () => {
    media.set(NAV_WIDE, true);
    open('/groups');
    const button = await screen.findByRole('button', { name: '도움말' });
    button.focus();
    fireEvent.click(button);
    const help = screen.getByRole('dialog', { name: '도움말' });
    expect(within(help).getAllByRole('heading', { level: 3 }).map((h) => h.textContent)).toEqual(['웹 울림 안내', '적용 상태 읽는 법', '웹과 앱에서 하는 일']);
    expect(help.textContent).toContain('탭을 닫거나, 브라우저가 탭을 잠재우거나, PC가 잠들면 울리지 않아요');
    expect(help.textContent).toContain('Chrome 설정 > 성능 > 메모리 절약');
    expect(help.textContent).toContain('적용됨은 그 기기에 예약을 마쳤다는 뜻이지 울렸다는 뜻이 아니에요.');
    expect(help.textContent).toContain('그룹 전체 해제·스누즈 — Android 앱에서만');
    expect(document.activeElement).toBe(within(help).getByRole('heading', { level: 2, name: '도움말' }));
    fireEvent.keyDown(document.activeElement!, { key: 'Escape' });
    await act(async () => { await new Promise((r) => setTimeout(r, 200)); });
    expect(screen.queryByRole('dialog', { name: '도움말' })).toBeNull();
    expect(document.activeElement).toBe(button);
  });
});

describe('schedules: one line and “ⓘ” instead of the two panels below the list', () => {
  it('no “what the web can do” or legend panel; the apply note’s ⓘ shows one sentence and leads to the help’s definitions', async () => {
    media.set(NAV_WIDE, true);
    open('/schedules');
    const note = await screen.findByText('기기 적용은 울림 기록과 달라요.');
    expect(screen.queryByRole('heading', { name: '웹에서 할 수 있는 것' })).toBeNull();
    expect(screen.queryByRole('heading', { name: '적용 상태 읽는 법' })).toBeNull();
    const tip = within(note.closest('p')!).getByRole('button', { name: '기기 적용 설명' });
    // Its sentence is its description, before it is ever shown.
    const sentence = document.getElementById(tip.getAttribute('aria-describedby')!)!;
    expect(sentence.textContent).toBe('서버 저장 → 전달됨 → 적용됨 순으로 바뀌고, 실패한 기기에는 다시 보낼 수 있어요.');
    const pop = document.getElementById(tip.getAttribute('aria-controls')!)!;
    expect(pop.hidden).toBe(true);
    // A press (or tap) shows it and keeps it; Esc hides it without moving focus.
    tip.focus();
    fireEvent.click(tip);
    expect(pop.hidden).toBe(false);
    expect(tip.getAttribute('aria-expanded')).toBe('true');
    fireEvent.keyDown(tip, { key: 'Escape' });
    expect(pop.hidden).toBe(true);
    expect(document.activeElement).toBe(tip);
    // “자세히 보기”: the help at the definitions; closing it gives focus back to the ⓘ.
    fireEvent.click(tip);
    fireEvent.click(within(pop).getByRole('button', { name: '자세히 보기' }));
    const help = screen.getByRole('dialog', { name: '도움말' });
    expect(document.activeElement).toBe(within(help).getByRole('heading', { name: '적용 상태 읽는 법' }));
    expect(within(help).getAllByRole('term').map((d) => d.textContent)).toEqual(['서버 저장', '전달됨', '적용됨', '확인 전', '실패', '꺼짐']);
    fireEvent.click(within(help).getByRole('button', { name: '닫기' }));
    await act(async () => { await new Promise((r) => setTimeout(r, 200)); });
    expect(document.activeElement).toBe(tip);
    expect(pop.hidden).toBe(true);
  });

  it('ⓘ on hover: shows, stays while the pointer moves onto it, goes after the pointer leaves; Esc hides it while hovered', async () => {
    media.set(NAV_WIDE, true);
    open('/schedules');
    const tip = await screen.findByRole('button', { name: '기기 적용 설명' });
    const wrap = tip.parentElement!;
    const pop = document.getElementById(tip.getAttribute('aria-controls')!)!;
    vi.useFakeTimers();
    fireEvent.pointerEnter(wrap, { pointerType: 'mouse' });
    expect(pop.hidden).toBe(false);
    fireEvent.pointerLeave(wrap, { pointerType: 'mouse' });
    act(() => { vi.advanceTimersByTime(100); });
    fireEvent.pointerEnter(wrap, { pointerType: 'mouse' }); // onto the sentence
    act(() => { vi.advanceTimersByTime(500); });
    expect(pop.hidden).toBe(false);
    fireEvent.keyDown(document.body, { key: 'Escape' });
    expect(pop.hidden).toBe(true);
    fireEvent.pointerEnter(wrap, { pointerType: 'mouse' });
    expect(pop.hidden).toBe(true); // dismissed until the pointer leaves
    fireEvent.pointerLeave(wrap, { pointerType: 'mouse' });
    act(() => { vi.advanceTimersByTime(300); });
    fireEvent.pointerEnter(wrap, { pointerType: 'mouse' });
    expect(pop.hidden).toBe(false);
    fireEvent.pointerLeave(wrap, { pointerType: 'mouse' });
    act(() => { vi.advanceTimersByTime(300); });
    expect(pop.hidden).toBe(true);
    // Keyboard focus shows it too (not a click's focus: the press decides); leaving with Tab hides it.
    fireEvent.keyDown(document.body, { key: 'Tab' });
    act(() => tip.focus());
    expect(pop.hidden).toBe(false);
    act(() => document.getElementById('sched-title')!.focus());
    expect(pop.hidden).toBe(true);
  });

  it('Esc with focus on “자세히 보기” closes the tip and puts focus back on the ⓘ, which does not open again by itself (review 1)', async () => {
    media.set(NAV_WIDE, true);
    open('/schedules');
    const tip = await screen.findByRole('button', { name: '기기 적용 설명' });
    const pop = document.getElementById(tip.getAttribute('aria-controls')!)!;
    fireEvent.keyDown(document.body, { key: 'Tab' });
    act(() => tip.focus());
    expect(pop.hidden).toBe(false);
    const more = within(pop).getByRole('button', { name: '자세히 보기' });
    act(() => more.focus());
    expect(pop.hidden).toBe(false);
    fireEvent.keyDown(more, { key: 'Escape' });
    expect(document.activeElement).toBe(tip);
    expect(pop.hidden).toBe(true);
    expect(tip.getAttribute('aria-expanded')).toBe('false');
    // Only that one return of focus is held back: Tab away and back opens it again.
    act(() => document.getElementById('sched-title')!.focus());
    fireEvent.keyDown(document.body, { key: 'Tab' });
    act(() => tip.focus());
    expect(pop.hidden).toBe(false);
  });

  it('a press outside closes a pinned ⓘ', async () => {
    media.set(NAV_WIDE, true);
    open('/schedules');
    const tip = await screen.findByRole('button', { name: '기기 적용 설명' });
    const pop = document.getElementById(tip.getAttribute('aria-controls')!)!;
    fireEvent.click(tip);
    expect(pop.hidden).toBe(false);
    fireEvent.pointerDown(document.getElementById('sched-title')!);
    expect(pop.hidden).toBe(true);
  });
});

describe('groups', () => {
  it('members & roles: the invite rules folded under one line, the members right after; the role notes folded at the end', async () => {
    media.set(NAV_WIDE, true);
    open('/groups?tab=members');
    const table = await screen.findByRole('table', { name: '멤버와 권한' });
    const rules = screen.getByText('초대 링크 규칙').closest('details')!;
    expect(rules.open).toBe(false);
    expect(rules.textContent).toContain('링크만으로는 가입되지 않고 알람도 켜지지 않아요');
    expect(rules.compareDocumentPosition(table) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    const roles = screen.getByText('역할은 일정 관리 권한이에요.').closest('details')!;
    expect(roles.open).toBe(false);
    expect(roles.textContent).toContain('소유자·관리자여도 다른 멤버의 알람을 끌 수 없어요.');
    expect(table.compareDocumentPosition(roles) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('no group: a heading, what to do next (open the invite link), and that groups are made in the app', async () => {
    media.set(NAV_WIDE, true);
    open('/groups', { groups: [] });
    const heading = await screen.findByRole('heading', { level: 2, name: '가입한 그룹이 없어요' });
    const box = heading.closest('section')!;
    expect(box.textContent).toContain('받은 초대 링크를 열어 주세요.');
    expect(box.textContent).toContain('그룹은 Android 앱에서 만들어요.');
    expect(within(box).getByRole('link', { name: '참여 방법 보기' }).getAttribute('href')).toBe('/support/');
  });

  it('no group, English: the same, and the support link in English', async () => {
    media.set(NAV_WIDE, true);
    open('/groups', { groups: [] }, 'en');
    const box = (await screen.findByRole('heading', { level: 2, name: 'No groups yet' })).closest('section')!;
    expect(within(box).getByRole('link').getAttribute('href')).toBe('/en/support/');
  });
});

describe('account', () => {
  it('deletion says what it is in one line; what it does and that it is final stay in its steps', async () => {
    media.set(NAV_WIDE, true);
    open('/account', { groups: [] });
    const area = (await screen.findByRole('heading', { name: '계정 삭제' })).closest('section')!;
    expect(area.textContent).toContain('계정과 계정 데이터를 삭제해요.');
    fireEvent.click(within(area).getByRole('button', { name: '계정 삭제' }));
    await within(area).findByRole('button', { name: 'Google로 다시 확인하고 삭제' });
    expect(area.textContent).toContain('삭제한 계정과 계정 데이터는 되돌릴 수 없어요.');
    expect(area.textContent).toContain('서버 데이터는 7일 안에 지워지고');
  });
});

describe('sign-in', () => {
  it('the web sign-in limit stays in view; why the other browser’s ringing stops too is under “자세히”', async () => {
    open('/login', { signedIn: false });
    const note = await screen.findByText('무료 플랜은 웹 로그인이 1곳까지예요. 넘으면 먼저 로그인한 다른 브라우저가 로그아웃돼요.');
    const more = note.parentElement!.querySelector('details')!;
    expect(more.open).toBe(false);
    expect(within(more).getByText('자세히')).toBeTruthy();
    expect(more.textContent).toContain('그 브라우저의 보조 울림도 꺼져요');
  });
});
