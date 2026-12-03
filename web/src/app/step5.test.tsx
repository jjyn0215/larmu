// @vitest-environment jsdom
import { act, fireEvent, screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { NAV_DRAWER, NAV_WIDE, resetNavChoiceForTests } from '../layout/navLayout';
import { alarm, backend, group, member, renderApp, tokens, USER_ID, type BackendOptions } from '../test/backend';
import { media } from '../test/dom';

/*
 * Web v2 step 5 (design/web-v2 문구를 줄이는 위치, 문제 6): this browser's ringing in a few words in the top bar at every width,
 * the longer explanations in one help dialog, “ⓘ” with one sentence where a screen keeps a short line, notes folded under
 * “자세히”, and the next step when there is no group.
 */
const MINA = '44444444-4444-4444-8444-444444444444';

function open(path: string, o: Partial<BackendOptions> = {}, lang: 'ko' | 'en' = 'ko') {
  const b = backend({ groups: [group('OWNER')], members: [member(USER_ID, '지민', 'OWNER'), member(MINA, '민아', 'ADMIN')],
    alarms: [alarm('a1111111-1111-4111-8111-111111111111', { title: '출근 준비', time: '07:00', days: 31 })], plan: () => [], ...o });
  window.history.replaceState(null, '', path);
  renderApp({ fetcher: b.fetcher, tokenSource: tokens(), lang });
  return b;
}
afterEach(() => { vi.useRealTimers(); resetNavChoiceForTests(); });

describe('the frame’s top (web polish 2026-12-03)', () => {
  it('wide: no bar above the nav — it reaches the top; off (the default) is not shown; “도움말” is in the nav', async () => {
    media.set(NAV_WIDE, true);
    open('/schedules');
    const nav = await screen.findByRole('navigation', { name: '관리 메뉴' });
    expect(screen.queryByRole('banner')).toBeNull();
    expect(screen.queryByRole('note', { name: '이 브라우저의 울림' })).toBeNull();
    expect(document.body.textContent).not.toContain('보조 울림 꺼짐');
    expect(within(nav).getByRole('button', { name: '도움말' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: '메뉴 열기' })).toBeNull();
    expect(document.body.textContent).not.toContain('켜면 탭이 열려 있을 때만 보조 알람으로 울려요');
  });

  it('on: one quiet line at the top of the page, inside <main>', async () => {
    media.set(NAV_WIDE, true);
    window.history.replaceState(null, '', '/schedules');
    renderApp({ fetcher: backend({ plan: () => [] }).fetcher, tokenSource: tokens(), shell: { ringEnabled: true, notificationPermission: 'granted' } });
    const line = await screen.findByRole('note', { name: '이 브라우저의 울림' });
    expect(line.textContent).toBe('보조 알람이라 탭, 브라우저, PC가 깨어 있어야 울려요');
    expect(screen.getByRole('main').contains(line)).toBe(true);
  });

  it('up to 1023px: the bar holds only the menu and the name', async () => {
    media.set(NAV_DRAWER, true);
    open('/schedules');
    const bar = (await screen.findByRole('button', { name: '메뉴 열기' })).closest('header')!;
    expect(screen.getAllByRole('banner')).toEqual([bar]);
    expect(within(bar).getAllByRole('button')).toHaveLength(1);
    expect(within(bar).queryByRole('note')).toBeNull();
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
    expect(help.textContent).toContain('Chrome: 설정 > 성능 > 메모리 절약');
    expect(help.textContent).toContain('적용됨은 그 기기에 예약을 마쳤다는 뜻이지 울렸다는 뜻이 아니에요.');
    expect(help.textContent).toContain('그룹 전체 해제와 스누즈 — Android 앱에서만');
    expect(document.activeElement).toBe(within(help).getByRole('heading', { level: 2, name: '도움말' }));
    fireEvent.keyDown(document.activeElement!, { key: 'Escape' });
    await act(async () => { await new Promise((r) => setTimeout(r, 200)); });
    expect(screen.queryByRole('dialog', { name: '도움말' })).toBeNull();
    expect(document.activeElement).toBe(button);
  });
});

describe('schedules: no panels or notes below the list; the one “ⓘ” is in the apply column’s header (web-simple)', () => {
  it('no “what the web can do”, legend or note line; the header’s ⓘ shows one sentence and leads to the help’s definitions', async () => {
    media.set(NAV_WIDE, true);
    open('/schedules');
    const tip = await screen.findByRole('button', { name: '기기 적용 설명' });
    expect(tip.closest('th')).not.toBeNull();
    expect(document.querySelector('.apply-note')).toBeNull();
    expect(screen.queryByRole('heading', { name: '웹에서 할 수 있는 것' })).toBeNull();
    expect(screen.queryByRole('heading', { name: '적용 상태 읽는 법' })).toBeNull();
    // Its sentence is its description, before it is ever shown.
    const sentence = document.getElementById(tip.getAttribute('aria-describedby')!)!;
    expect(sentence.textContent).toBe('기기 적용은 울림 기록과 달라요.');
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
  it('members & roles: the invite (its controls and links), then the members — no rules or notes (web-simple)', async () => {
    media.set(NAV_WIDE, true);
    open('/groups?tab=members');
    const table = await screen.findByRole('table', { name: '멤버와 권한' });
    const invite = screen.getByRole('heading', { name: '초대 링크' });
    expect(invite.compareDocumentPosition(table) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    const panel = screen.getByRole('tabpanel');
    expect(panel.querySelector('details')).toBeNull();
    expect(panel.textContent).not.toContain('링크만으로는 가입되지 않고');
    expect(panel.textContent).not.toContain('역할은 일정 관리 권한이에요');
  });

  it('no group: a heading and what to do next (open the invite link) — nothing else', async () => {
    media.set(NAV_WIDE, true);
    open('/groups', { groups: [] });
    const heading = await screen.findByRole('heading', { level: 2, name: '가입한 그룹이 없어요' });
    const box = heading.closest('section')!;
    expect(box.textContent).toBe('가입한 그룹이 없어요받은 초대 링크를 열어 주세요.');
  });

  it('no group, English: the same', async () => {
    media.set(NAV_WIDE, true);
    open('/groups', { groups: [] }, 'en');
    const box = (await screen.findByRole('heading', { level: 2, name: 'No groups yet' })).closest('section')!;
    expect(box.textContent).toBe('No groups yetOpen an invite link you received.');
  });
});

describe('account', () => {
  it('deletion: its title and button; once started, that it is final in one sentence (web-simple)', async () => {
    media.set(NAV_WIDE, true);
    open('/account', { groups: [] });
    const area = (await screen.findByRole('heading', { name: '계정 삭제' })).closest('section')!;
    expect(area.textContent).toBe('계정 삭제계정 삭제'); // the heading and the button
    fireEvent.click(within(area).getByRole('button', { name: '계정 삭제' }));
    await within(area).findByRole('button', { name: 'Google로 다시 확인하고 삭제' });
    expect(area.textContent).toContain('삭제한 계정과 계정 데이터는 되돌릴 수 없어요.');
    expect(area.textContent).not.toContain('서버 데이터는 7일 안에 지워지고');
  });
});

describe('sign-in', () => {
  it('the web sign-in limit in one sentence right above the button (FR-031); the public header leads home and switches language (web v3)', async () => {
    open('/login', { signedIn: false });
    const note = await screen.findByText('무료 플랜은 웹 로그인이 1곳까지라 넘으면 먼저 로그인한 브라우저가 로그아웃돼요');
    expect(note.closest('section')!.querySelector('details')).toBeNull();
    expect(note.nextElementSibling?.textContent).toBe('Google로 계속하기');
    const header = screen.getByRole('banner');
    expect(within(header).getByRole('link', { name: 'Larmu' }).getAttribute('href')).toBe('/');
    expect(screen.queryByRole('note', { name: '이 브라우저의 울림' })).toBeNull(); // no ringing status before signing in
    expect(within(screen.getByRole('contentinfo')).getByRole('link', { name: '지원' }).getAttribute('href')).toBe('/support/');
    // Three languages (ko, en, ja): a list of them, each in its own name.
    const languages = within(header).getByRole('combobox', { name: '언어' });
    expect(within(languages).getAllByRole('option').map((o) => o.textContent)).toEqual(['한국어', 'English', '日本語']);
    fireEvent.change(languages, { target: { value: 'en' } });
    expect(await screen.findByRole('heading', { level: 1, name: 'Sign in to Larmu' })).toBeTruthy();
    expect(within(screen.getByRole('banner')).getByRole('link', { name: 'Larmu' }).getAttribute('href')).toBe('/en/');
  });
});
