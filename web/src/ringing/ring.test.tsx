// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { alarm, backend, GROUP_ID, renderApp, USER_ID } from '../test/backend';
import { media } from '../test/dom';
import type { RingingEnv } from './env';
import type { RingerRegistrationResult } from './registration';
import type { AudioPort, SoundState } from './sound';
import { ringOn } from './settings';
import { createTimerCore } from './timerCore';

/** Notification double: the permission and what the prompt answers; records whether it was asked inside the click. */
function installNotification(initial: NotificationPermission, answer: () => NotificationPermission) {
  const N = { permission: initial, requestPermission: vi.fn(() => { const p = answer(); N.permission = p === 'default' ? N.permission : p; return Promise.resolve(p); }) };
  Object.defineProperty(globalThis, 'Notification', { value: N, configurable: true, writable: true });
  return N;
}

function fakeAudio(): AudioPort & { plays: number } {
  let state: SoundState = 'locked';
  const listeners = new Set<() => void>();
  const port = {
    plays: 0,
    state: () => state,
    unlock: async () => { state = 'ok'; listeners.forEach((l) => l()); return state; },
    playTest: async () => { port.plays++; await port.unlock(); return true; },
    subscribe: (l: () => void) => { listeners.add(l); return () => { listeners.delete(l); }; },
  };
  return port;
}

function testEnv(o: { register?: () => RingerRegistrationResult; supported?: boolean } = {}) {
  const audio = fakeAudio();
  const calls = { register: 0, unregister: 0, timers: 0, events: [] as string[] };
  const env: RingingEnv = {
    audio,
    registration: { register: async () => { calls.register++; return o.register?.() ?? { ok: true }; }, unregister: async () => { calls.unregister++; } },
    startTimer: (onMessage) => {
      calls.timers++;
      const core = createTimerCore({ now: () => Date.now(), setTimeout: (fn, ms) => setTimeout(fn, ms), clearTimeout: (h) => clearTimeout(h as ReturnType<typeof setTimeout>),
        setInterval: () => 0, post: onMessage });
      return { post: (m) => core.receive(m), terminate: () => {} };
    },
    openEvents: () => (cursor) => { calls.events.push(cursor); return { close: () => {} }; },
    supported: () => o.supported ?? true,
  };
  return { env, audio, calls };
}

function setup(o: { env?: ReturnType<typeof testEnv>; path?: string } = {}) {
  const t = o.env ?? testEnv();
  const b = backend({ alarms: [alarm('a1111111-1111-4111-8111-111111111111', { title: '출근' }),
    alarm('a2222222-2222-4222-8222-222222222222', { title: '가족', groupId: GROUP_ID, optedIn: false })] });
  window.history.replaceState(null, '', o.path ?? '/devices');
  renderApp({ fetcher: b.fetcher, ringingEnv: t.env });
  return { ...t, ...b };
}
const panel = async () => (await screen.findByRole('heading', { name: '이 브라우저에서 울리기' })).closest('section')!;
const dialog = () => screen.getByRole('alertdialog');

describe('W7 “이 브라우저에서 울리기” onboarding', () => {
  beforeEach(() => { Object.defineProperty(navigator, 'locks', { value: {}, configurable: true }); });
  afterEach(() => { delete (globalThis as { Notification?: unknown }).Notification; });

  it('off by default; on: limits → permission asked inside the click → sound test → registration → on (browser-local)', async () => {
    const N = installNotification('default', () => 'granted');
    const t = setup();
    const p = await panel();
    expect(within(p).getByRole('switch', { name: '이 브라우저에서 울리기' }).getAttribute('aria-checked')).toBe('false');
    expect(p.textContent).toContain('탭이 열려 있을 때만 울려요');
    fireEvent.click(within(p).getByRole('switch'));
    expect(dialog().textContent).toContain('1/3');
    expect(screen.getByRole('alertdialog', { name: '보조 알람이에요' })).toBeTruthy();
    fireEvent.click(within(dialog()).getByRole('button', { name: '다음' }));
    expect(screen.getByRole('alertdialog', { name: '알림 허용' }).textContent).toContain('2/3');
    fireEvent.click(within(dialog()).getByRole('button', { name: '알림 허용하기' }));
    expect(N.requestPermission).toHaveBeenCalledTimes(1); // synchronously, in the click (user gesture)
    const sound = await screen.findByRole('alertdialog', { name: '소리 시험' });
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '소리 들어보기' })); });
    expect(t.audio.plays).toBe(1);
    expect(within(sound).getByText('들렸나요?')).toBeTruthy();
    expect(ringOn(USER_ID)).toBe(false); // not yet: the registration comes first
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '들렸어요 · 켜기' })); });
    expect(t.calls.register).toBe(1);
    expect(ringOn(USER_ID)).toBe(true);
    expect(localStorage.getItem('larmu.ring.on.' + USER_ID)).toBe('1');
    expect(await screen.findByText('이 브라우저에서 울리기를 켰어요 · 참여 중인 알람 1개')).toBeTruthy();
    expect(p.textContent).toContain('알림 허용됨');
    expect(p.textContent).toContain('소리 허용됨(이 페이지)');
    expect(p.textContent).toContain('울릴 알람 1개');
    expect(screen.getByRole('note').dataset.state).toBe('on'); // the banner follows
    // The scheduler starts: /ring-plan, then SSE from its cursor.
    await waitFor(() => expect(t.seen.some((r) => r.path === '/ring-plan')).toBe(true));
    await waitFor(() => expect(t.calls.events).toEqual(['1']));
  });

  it('blocked notifications: how to allow per browser, “다시 확인” until allowed; the prompt closed without answer says so', async () => {
    let answer: NotificationPermission = 'default';
    const N = installNotification('default', () => answer);
    setup();
    fireEvent.click(within(await panel()).getByRole('switch'));
    fireEvent.click(within(dialog()).getByRole('button', { name: '다음' }));
    await act(async () => { fireEvent.click(within(dialog()).getByRole('button', { name: '알림 허용하기' })); });
    expect(await screen.findByText('알림 허용 창이 닫혔어요. 다시 눌러 ‘허용’을 골라 주세요.')).toBeTruthy();
    answer = 'denied';
    await act(async () => { fireEvent.click(within(dialog()).getByRole('button', { name: '알림 허용하기' })); });
    const denied = await screen.findByRole('alertdialog', { name: '알림이 차단돼 있어요' });
    expect(denied.textContent).toContain('Chrome·Edge: 주소창 왼쪽 사이트 정보 > 알림 > 허용');
    fireEvent.click(within(denied).getByRole('button', { name: '다시 확인' }));
    expect(await screen.findByText('아직 차단돼 있어요 · 브라우저 설정을 바꾼 뒤 다시 확인해 주세요')).toBeTruthy();
    N.permission = 'granted'; // changed in the browser's site settings
    fireEvent.click(within(denied).getByRole('button', { name: '다시 확인' }));
    expect(await screen.findByRole('alertdialog', { name: '소리 시험' })).toBeTruthy();
  });

  it('the ringer registration refuses (plan limit): the limit screen, ringing stays off', async () => {
    installNotification('granted', () => 'granted');
    setup({ env: testEnv({ register: () => ({ ok: false, reason: 'limit', code: 'RINGER_LIMIT_EXCEEDED' }) }) });
    fireEvent.click(within(await panel()).getByRole('switch'));
    fireEvent.click(within(dialog()).getByRole('button', { name: '다음' }));
    fireEvent.click(within(dialog()).getByRole('button', { name: '알림 허용하기' }));
    const sound = await screen.findByRole('alertdialog', { name: '소리 시험' });
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '소리 들어보기' })); });
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '들렸어요 · 켜기' })); });
    const limit = await screen.findByRole('alertdialog', { name: '울리기를 켤 수 있는 브라우저가 모두 찼어요' });
    expect(limit.textContent).not.toMatch(/\d/); // no number: the limit depends on the plan
    expect(ringOn(USER_ID)).toBe(false);
  });

  it('turning off is immediate, tells the registration; on but blocked later shows how to fix', async () => {
    const N = installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, '1');
    const t = setup();
    const p = await panel();
    expect(within(p).getByRole('switch').getAttribute('aria-checked')).toBe('true');
    N.permission = 'denied';
    act(() => { document.dispatchEvent(new Event('visibilitychange')); });
    expect(await within(p).findByText(/알림이 차단돼 있어요/)).toBeTruthy();
    expect(screen.getByRole('note').dataset.state).toBe('denied');
    fireEvent.click(within(p).getByRole('button', { name: '고치는 법' }));
    expect(screen.getByRole('alertdialog', { name: '알림이 차단돼 있어요' })).toBeTruthy();
    fireEvent.click(within(dialog()).getByRole('button', { name: '닫기' }));
    N.permission = 'granted';
    act(() => { document.dispatchEvent(new Event('visibilitychange')); });
    await waitFor(() => expect(within(p).getByRole('switch').getAttribute('aria-checked')).toBe('true'));
    await act(async () => { fireEvent.click(within(p).getByRole('switch')); });
    expect(ringOn(USER_ID)).toBe(false);
    expect(t.calls.unregister).toBe(1);
    expect(await screen.findByText('이 브라우저에서 울리기를 껐어요')).toBeTruthy();
  });

  it('phone and tablet browsers: no setting (W-D9); a browser without the APIs says so', async () => {
    installNotification('default', () => 'granted');
    media.set('(pointer: coarse) and (hover: none)', true);
    setup();
    const p = await panel();
    expect(within(p).queryByRole('switch')).toBeNull();
    expect(p.textContent).toContain('휴대폰 브라우저는 뒤로 간 탭을 바로 멈춰서');
  });

  it('a browser without notifications, Worker, SSE or Web Locks: no switch, the reason', async () => {
    setup({ env: testEnv({ supported: false }) });
    const p = await panel();
    expect(within(p).queryByRole('switch')).toBeNull();
    expect(p.textContent).toContain('여기서는 울리기를 켤 수 없어요');
  });

  it('the scheduler runs only while ringing is on and allowed', async () => {
    installNotification('granted', () => 'granted');
    const t = setup({ path: '/groups' });
    await screen.findByRole('heading', { name: '그룹', level: 1 });
    expect(t.calls.timers).toBe(0);
    expect(t.seen.some((r) => r.path === '/ring-plan')).toBe(false);
  });
});
