// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { useI18n } from '../i18n/I18nProvider';
import { translate } from '../i18n/strings';
import { alarm, backend, defaultDevices, device, errorBody, GROUP_ID, renderApp, USER_ID, type BackendOptions } from '../test/backend';
import { media } from '../test/dom';
import type { RingingEnv } from './env';
import type { RingerRegistrationResult } from './registration';
import { memoryRoundStore, type RoundStore } from './roundStore';
import type { EventsHandlers } from './scheduler';
import type { AudioPort, SoundState } from './sound';
import { onRingEvents } from './ringBus';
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

const ME = 'browser-now';
function testEnv(o: { register?: () => RingerRegistrationResult; supported?: boolean; status?: () => { deviceId: string; enabled: boolean } | null;
  unregister?: () => { ok: true } | { ok: false; code: string };
  /** Another tab of this browser holds the ringer lock until `calls.grant()`. */
  lockElsewhere?: boolean;
  /** The account's round store (prefilled by a test); 'refused': IndexedDB cannot be opened here. */
  store?: RoundStore | 'refused';
  /** The first N opens fail with a passing error (a lost connection). */
  storeFails?: number } = {}) {
  const audio = fakeAudio();
  let waiting: (() => void) | null = null;
  const channels: { onmessage: ((event: MessageEvent) => void) | null }[] = [];
  const calls = { register: 0, unregister: 0, turnOff: [] as string[], timers: 0, events: [] as string[], handlers: [] as EventsHandlers[], status: 0,
    grant: () => { const go = waiting; waiting = null; go?.(); }, opens: 0 };
  const env: RingingEnv = {
    audio,
    registration: () => ({
      register: async () => { calls.register++; return o.register?.() ?? { ok: true, deviceId: ME }; },
      unregister: async () => { calls.unregister++; return o.unregister?.() ?? { ok: true }; },
      turnOff: async (id) => { calls.turnOff.push(id); return { ok: true }; },
      status: async () => { calls.status++; return o.status ? o.status() : { deviceId: ME, enabled: true }; },
    }),
    startTimer: (onMessage) => {
      calls.timers++;
      const core = createTimerCore({ now: () => Date.now(), setTimeout: (fn, ms) => setTimeout(fn, ms), clearTimeout: (h) => clearTimeout(h as ReturnType<typeof setTimeout>),
        setInterval: () => 0, post: onMessage });
      return { post: (m) => core.receive(m), terminate: () => {} };
    },
    openEvents: () => (cursor, handlers) => { calls.events.push(cursor); calls.handlers.push(handlers); return { close: () => {} }; },
    supported: () => o.supported ?? true,
    // One tab: the lock is granted at once (the W11 leadership itself is tested in leader.test.ts).
    locks: () => ({ request: (_name, _options, callback) => {
      if (!o.lockElsewhere) return callback({});
      return new Promise<void>((resolve) => { waiting = () => { void callback({}).then(resolve); }; });
    } }),
    channel: () => { const ch = { postMessage() {}, onmessage: null, close() {} }; channels.push(ch); return ch; },
    openStore: async () => {
      calls.opens++;
      if (o.store === 'refused') throw new DOMException('refused', 'InvalidStateError');
      if (calls.opens <= (o.storeFails ?? 0)) throw new DOMException('Connection to Indexed Database server lost', 'UnknownError');
      return o.store ?? memoryRoundStore();
    },
  };
  return { env, audio, calls, channels };
}

function setup(o: { env?: ReturnType<typeof testEnv>; path?: string; handle?: BackendOptions['handle']; deviceList?: BackendOptions['deviceList'] } = {}) {
  const t = o.env ?? testEnv();
  const b = backend({ alarms: [alarm('a1111111-1111-4111-8111-111111111111', { title: '출근' }),
    alarm('a2222222-2222-4222-8222-222222222222', { title: '가족', groupId: GROUP_ID, optedIn: false })], handle: o.handle, deviceList: o.deviceList });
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
    expect(localStorage.getItem('larmu.ring.on.' + USER_ID)).toBe(ME); // the registered browser row (M1)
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
    setup({ env: testEnv({ register: () => ({ ok: false, reason: 'limit', code: 'RINGER_LIMIT_EXCEEDED', activeRingers: [], limit: 1 }) }) });
    fireEvent.click(within(await panel()).getByRole('switch'));
    fireEvent.click(within(dialog()).getByRole('button', { name: '다음' }));
    fireEvent.click(within(dialog()).getByRole('button', { name: '알림 허용하기' }));
    const sound = await screen.findByRole('alertdialog', { name: '소리 시험' });
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '소리 들어보기' })); });
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '들렸어요 · 켜기' })); });
    const limit = await screen.findByRole('alertdialog', { name: '울리는 브라우저는 1개까지예요' });
    expect(limit.textContent).toContain('울리는 브라우저는 1개까지예요'); // the plan's number, from the server (no fixed number)
    expect(ringOn(USER_ID)).toBe(false);
  });

  it('turning off is immediate, tells the registration; on but blocked later shows how to fix', async () => {
    const N = installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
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

  it('[M2] another browser rings (422 + activeRingers): turn that one off and ring here', async () => {
    installNotification('granted', () => 'granted');
    let full = true;
    const other = device('d0000000-0000-4000-8000-0000000000b2', { platform: 'WEB', alarmEnabled: false, current: false, displayName: '회사 PC',
      lastSeenAt: new Date(Date.now() - 3 * 60_000).toISOString(), ringerEnabled: true });
    const t = setup({ env: testEnv({ register: () => (full ? { ok: false, reason: 'limit', code: 'RINGER_LIMIT_EXCEEDED', activeRingers: [other] as never, limit: 1 } : { ok: true, deviceId: ME }) }) });
    fireEvent.click(within(await panel()).getByRole('switch'));
    fireEvent.click(within(dialog()).getByRole('button', { name: '다음' }));
    fireEvent.click(within(dialog()).getByRole('button', { name: '알림 허용하기' }));
    const sound = await screen.findByRole('alertdialog', { name: '소리 시험' });
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '소리 들어보기' })); });
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '들렸어요 · 켜기' })); });
    const limit = await screen.findByRole('alertdialog', { name: '울리는 브라우저는 1개까지예요' });
    expect(limit.textContent).toContain('회사 PC · 마지막 접속 3분 전');
    full = false;
    const switchHere = within(limit).getByRole('button', { name: '회사 PC의 울림을 끄고 이 브라우저에서 울리기' });
    expect(switchHere.textContent).toBe('그 브라우저 끄고 여기서 울리기');
    await act(async () => { fireEvent.click(switchHere); });
    expect(t.calls.turnOff).toEqual([other.deviceId]);
    expect(t.calls.register).toBe(2);
    expect(ringOn(USER_ID)).toBe(true);
    expect(await screen.findByText('회사 PC의 울림을 끄고 이 브라우저에서 울려요')).toBeTruthy();
  });

  it('[M2] on here but the server says it was turned off elsewhere: this browser turns off too and says so', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    setup({ env: testEnv({ status: () => ({ deviceId: ME, enabled: false }) }), path: '/groups' });
    expect(await screen.findByText('다른 곳에서 이 브라우저의 보조 울림을 껐어요. 다시 켜려면 기기 화면에서 켜 주세요.')).toBeTruthy();
    expect(ringOn(USER_ID)).toBe(false);
  });

  it('[M2] turning off waits for the server; without an answer it says so and offers a retry (this browser stops ringing at once)', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    let down = true;
    const t = setup({ env: testEnv({ unregister: () => (down ? { ok: false, code: 'NO_ANSWER' } : { ok: true }) }) });
    const p = await panel();
    await act(async () => { fireEvent.click(within(p).getByRole('switch')); });
    expect(ringOn(USER_ID)).toBe(false);
    expect(await within(p).findByText('이 브라우저는 이제 울리지 않지만 서버에 알리지 못했어요. 다른 브라우저에서 켜려면 다시 시도해 주세요.')).toBeTruthy();
    down = false;
    await act(async () => { fireEvent.click(within(p).getByRole('button', { name: '다시 시도' })); });
    expect(t.calls.unregister).toBe(2);
    await waitFor(() => expect(within(p).queryByText(/서버에 알리지 못했어요/)).toBeNull());
  });

  it('[M2] SSE session-revoked with the replaced reason: signed out with the reason, no re-login dialog', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    const t = setup({ path: '/groups' });
    await waitFor(() => expect(t.calls.handlers).toHaveLength(1));
    act(() => { t.calls.handlers[0].onRevoked('REPLACED_BY_NEW_WEB_SESSION'); });
    expect(await screen.findByText('다른 브라우저에서 로그인해서 이 브라우저는 로그아웃됐어요. 여기서 다시 로그인하면 그 브라우저가 로그아웃돼요.')).toBeTruthy();
    expect(screen.queryByRole('dialog', { name: '다시 로그인해 주세요' })).toBeNull();
  });

  it('on: how many browsers ring for this account, of the plan’s number (wrl.count from GET /devices)', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    const [mine, phone] = defaultDevices();
    setup({ deviceList: [{ ...mine, ringerEnabled: true }, phone] });
    expect(await within(await panel()).findByText('울리는 브라우저 1/1개')).toBeTruthy();
  });

  it('[M1] signed in again (a new browser row): registers again quietly — not “turned off elsewhere”', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, 'browser-before'); // registered in the previous session
    const t = setup({ env: testEnv({ status: () => ({ deviceId: ME, enabled: false }) }), path: '/groups' });
    await waitFor(() => expect(t.calls.register).toBe(1));
    expect(localStorage.getItem('larmu.ring.on.' + USER_ID)).toBe(ME);
    await waitFor(() => expect(t.seen.some((r) => r.path === '/ring-plan')).toBe(true));
    expect(screen.queryByText(/다른 곳에서 이 브라우저의 보조 울림을 껐어요/)).toBeNull();
  });

  it('[M1] signed in again but another browser rings now (422): the limit screen; closing it turns ringing off here', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, 'browser-before');
    const other = device('d0000000-0000-4000-8000-0000000000b2', { platform: 'WEB', alarmEnabled: false, current: false, displayName: '회사 PC', ringerEnabled: true });
    setup({ env: testEnv({ status: () => ({ deviceId: ME, enabled: false }),
      register: () => ({ ok: false, reason: 'limit', code: 'RINGER_LIMIT_EXCEEDED', activeRingers: [other] as never, limit: 1 }) }), path: '/groups' });
    const limit = await screen.findByRole('alertdialog', { name: '울리는 브라우저는 1개까지예요' });
    expect(limit.textContent).toContain('회사 PC · 마지막 접속');
    fireEvent.click(within(limit).getByRole('button', { name: '취소' }));
    await waitFor(() => expect(ringOn(USER_ID)).toBe(false));
  });

  it('[M1] /ring-plan 403 after signing in again mid-session: the same rule (new row → register again, keep ringing)', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    let row = ME;
    let registered = true;
    const env = testEnv({ status: () => ({ deviceId: row, enabled: registered }), register: () => { registered = true; return { ok: true, deviceId: row }; } });
    setup({ env, path: '/groups', handle: (s) => (s.path === '/ring-plan' && !registered ? { status: 403, body: errorBody('RINGER_NOT_ENABLED') } : undefined) });
    await waitFor(() => expect(env.calls.handlers).toHaveLength(1));
    // The session ended and came back (401 → same account): a new row, not registered; /ring-plan answers 403.
    row = 'browser-after';
    registered = false;
    window.dispatchEvent(new Event('online'));
    await waitFor(() => expect(env.calls.register).toBe(1));
    expect(localStorage.getItem('larmu.ring.on.' + USER_ID)).toBe('browser-after');
    expect(screen.queryByText(/다른 곳에서 이 브라우저의 보조 울림을 껐어요/)).toBeNull();
  });

  it('[W11] another tab leads: this one neither asks the server nor schedules until it gets the lock', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    const env = testEnv({ lockElsewhere: true });
    const t = setup({ env, path: '/groups' });
    await screen.findByRole('heading', { level: 1, name: '그룹' });
    await act(async () => { await new Promise((r) => setTimeout(r, 20)); });
    expect(env.calls.status).toBe(0);
    expect(env.calls.handlers).toHaveLength(0);
    expect(t.seen.some((r) => r.path === '/ring-plan')).toBe(false);
    act(() => { env.calls.grant(); }); // the leader tab closed
    await waitFor(() => expect(env.calls.handlers).toHaveLength(1));
    expect(env.calls.status).toBe(1);
    expect(t.seen.some((r) => r.path === '/ring-plan')).toBe(true);
  });

  it('[W11] a tab that follows hands the leader’s decided rounds to its own ring screen (BroadcastChannel)', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    const env = testEnv({ lockElsewhere: true });
    setup({ env, path: '/groups' });
    await waitFor(() => expect(env.channels).toHaveLength(1));
    const got: unknown[] = [];
    const off = onRingEvents({ ring: (d, here) => got.push({ d, here }) });
    const decisions = [{ occurrenceId: 'o1', cycle: 0 }];
    act(() => { env.channels[0].onmessage?.({ data: { type: 'epoch', epoch: 3 } } as MessageEvent); });
    act(() => { env.channels[0].onmessage?.({ data: { type: 'ring', epoch: 3, decisions } } as MessageEvent); });
    off();
    expect(got).toEqual([{ d: decisions, here: false }]); // shared by the leader: no sound or notification here (review M3)
    expect(env.calls.handlers).toHaveLength(0); // still not scheduling here
  });

  it('[W11] turned off in another tab of this browser: this tab follows (storage event)', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    setup();
    const p = await panel();
    // Everything the panel loads has arrived (nothing else re-renders it later).
    await within(p).findByText('울릴 알람 1개');
    await within(p).findByText(translate('ko', 'wrl.count', { n: 0, max: 1 }));
    await act(async () => { await new Promise((r) => setTimeout(r, 20)); });
    expect(within(p).getByRole('switch').getAttribute('aria-checked')).toBe('true');
    localStorage.removeItem('larmu.ring.on.' + USER_ID);
    act(() => { window.dispatchEvent(new StorageEvent('storage', { key: 'larmu.ring.on.' + USER_ID })); });
    await waitFor(() => expect(within(screen.getByRole('heading', { name: '이 브라우저에서 울리기' }).closest('section')!).getByRole('switch').getAttribute('aria-checked')).toBe('false'));
  });

  it('[L1] changing the language does not restart the scheduler', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    let setLang: ((l: 'ko' | 'en') => void) | null = null;
    function Grab() { setLang = useI18n().setLang; return null; }
    const t = testEnv();
    const b = backend({ alarms: [] });
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher, ringingEnv: t.env, children: <Grab /> });
    await waitFor(() => expect(t.calls.handlers).toHaveLength(1)); // the scheduler runs (its SSE stream is open)
    const timers = t.calls.timers; // the leadership's and the scheduler's
    act(() => { setLang!('en'); });
    await screen.findByRole('link', { name: 'Devices' });
    expect(t.calls.timers).toBe(timers);
    expect(t.calls.handlers).toHaveLength(1);
  });
});

describe('W11 review — the runtime', () => {
  beforeEach(() => { Object.defineProperty(navigator, 'locks', { value: {}, configurable: true }); });
  afterEach(() => { delete (globalThis as { Notification?: unknown }).Notification; localStorage.clear(); });
  const ALARM = 'a1111111-1111-4111-8111-111111111111';
  const iso = (t: number) => new Date(t).toISOString();
  const dueItem = (at: number) => ({ occurrenceId: 'occ-1', alarmId: ALARM, scheduleVersion: '1', plannedAt: iso(at), expiresAt: iso(at + 3_600_000),
    lateRingUntil: iso(at + 600_000), title: '출근', scope: 'PERSONAL', localLabel: '07:00', ownState: 'NONE', snoozeCount: 0, remoteSnoozeCount: 0,
    memberRevision: '4', snoozeMinutes: 9, dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES' });
  const planOf = (items: unknown[]) => ({ userId: USER_ID, serverNow: iso(Date.now()), generatedAt: iso(Date.now()), cursor: '1', from: iso(Date.now() - 3_600_000),
    to: iso(Date.now() + 172_800_000), truncated: false, items });

  it('[H2] reloaded offline (no answer about the registration, none from /ring-plan): rings from the cache, here, and stays on', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    const store = memoryRoundStore();
    const e = await store.acquireEpoch();
    await store.savePlan({ plan: planOf([dueItem(Date.now() - 60_000)]) as never, offset: 0, savedAt: Date.now() - 30_000 }, e);
    const got: { ids: string[]; here: boolean }[] = [];
    const off = onRingEvents({ ring: (d, here) => got.push({ ids: d.map((x) => x.occurrenceId), here }) });
    try {
      setup({ env: testEnv({ status: () => null, store }), path: '/groups', handle: (r) => (r.path === '/ring-plan' ? 'offline' : undefined) });
      await waitFor(() => expect(got).toEqual([{ ids: ['occ-1'], here: true }]));
      expect(ringOn(USER_ID)).toBe(true);
    } finally {
      off();
    }
  });

  it('[H1] an alarm turned off in another tab: the leader hears it (storage event) and does not ring it', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    const at = Date.now() + 1_200;
    const got: string[][] = [];
    const off = onRingEvents({ ring: (d) => got.push(d.map((x) => x.occurrenceId)) });
    try {
      const t = setup({ path: '/groups', handle: (r) => (r.path === '/ring-plan' ? { body: planOf([dueItem(at)]) } : undefined) });
      await waitFor(() => expect(t.seen.some((r) => r.path === '/ring-plan')).toBe(true));
      await act(async () => { await new Promise((r) => setTimeout(r, 50)); });
      localStorage.setItem('larmu.ring.off.' + USER_ID, JSON.stringify([ALARM])); // the other tab's write
      act(() => { window.dispatchEvent(new StorageEvent('storage', { key: 'larmu.ring.off.' + USER_ID })); });
      await act(async () => { await new Promise((r) => setTimeout(r, 1_800)); });
      expect(got).toEqual([]);
    } finally {
      off();
    }
  });

  it('[L1] IndexedDB cannot be opened: ringing is off here (no in-memory stand-in), the server is told, and it says why', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    const env = testEnv({ store: 'refused' });
    setup({ env, path: '/groups' });
    expect(await screen.findByText(translate('ko', 'web.ring.noStorage'))).toBeTruthy();
    expect(ringOn(USER_ID)).toBe(false);
    expect(env.calls.unregister).toBe(1);
    expect(env.calls.handlers).toHaveLength(0);
  });

  it('[L-b] IndexedDB failed once (not refused): one retry, and ringing goes on', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    const env = testEnv({ storeFails: 1 });
    setup({ env, path: '/groups' });
    await waitFor(() => expect(env.calls.handlers).toHaveLength(1));
    expect(env.calls.opens).toBe(2);
    expect(ringOn(USER_ID)).toBe(true);
  });

  it('[L-b] IndexedDB keeps failing (not refused): only this page stays silent and says so — the setting and the registration stay', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    const env = testEnv({ storeFails: 5 });
    setup({ env, path: '/groups' });
    expect(await screen.findByText(translate('ko', 'web.ring.storageFailed'))).toBeTruthy();
    expect(env.calls.opens).toBe(2);
    expect(ringOn(USER_ID)).toBe(true);
    expect(env.calls.unregister).toBe(0);
    expect(env.calls.handlers).toHaveLength(0);
  });

  it('[L1] turning on where IndexedDB cannot be opened: says so before registering anything', async () => {
    installNotification('granted', () => 'granted');
    const env = testEnv({ store: 'refused' });
    setup({ env });
    fireEvent.click(within(await panel()).getByRole('switch'));
    fireEvent.click(within(dialog()).getByRole('button', { name: '다음' }));
    fireEvent.click(within(dialog()).getByRole('button', { name: '알림 허용하기' }));
    const sound = await screen.findByRole('alertdialog', { name: '소리 시험' });
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '소리 들어보기' })); });
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '들렸어요 · 켜기' })); });
    expect(await within(dialog()).findByText(translate('ko', 'web.ring.noStorage'))).toBeTruthy();
    expect(env.calls.register).toBe(0);
    expect(ringOn(USER_ID)).toBe(false);
  });
});
