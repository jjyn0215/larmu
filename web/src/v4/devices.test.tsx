// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import type { Seen } from '../api/testing';
import { translate } from '../i18n/strings';
import { ringOn } from '../ringing/settings';
import { alarm, backend, BROWSER, defaultDevices, device, errorBody, GROUP_ID, PHONE, renderApp, USER_ID, type BackendOptions } from '../test/backend';
import { media } from '../test/dom';
import { installNotification, ME, testEnv } from '../test/ringing';

/*
 * Web v4 V6 (docs/web-v4-plan.md 3.2): the devices on the old page's hooks (devices/useDevices, ringing/useRingPanel and
 * useRingSetup) — what devices.test.tsx and ring.test.tsx check on the old page, here through the v4 rings, this browser's
 * group, the other devices' rows and the B2 dialogs.
 */
afterEach(() => { document.documentElement.classList.remove('v4'); delete (globalThis as { Notification?: unknown }).Notification; });

function setup(o: Partial<BackendOptions> & { env?: ReturnType<typeof testEnv> } = {}) {
  const t = o.env ?? testEnv();
  const b = backend({ alarms: [alarm('a1111111-1111-4111-8111-111111111111', { title: '출근' }),
    alarm('a2222222-2222-4222-8222-222222222222', { title: '가족', groupId: GROUP_ID, optedIn: false })], ...o });
  window.history.replaceState(null, '', '/devices');
  renderApp({ fetcher: b.fetcher, ringingEnv: t.env, v4: true });
  return { ...t, ...b };
}
const writes = (seen: Seen[]) => seen.filter((r) => r.method !== 'GET' && r.path.startsWith('/devices'));
const others = () => screen.findByRole('list', { name: '다른 기기' });
const row = (name: string) => screen.getByText(name, { selector: '.li-t strong' }).closest('li')!;
const here = () => screen.findByRole('region', { name: '이 브라우저' });
const ringSwitch = async () => within(await here()).getByRole('switch', { name: '이 브라우저에서 울리기' });
const dialog = () => screen.getByRole('alertdialog');

describe('v4 devices: the list', () => {
  it('the plan as rings; this browser apart; the others with their state, phones first (W-D7, O1)', async () => {
    const [mine, phone] = defaultDevices();
    setup({ deviceList: [{ ...mine, lastSeenAt: new Date().toISOString() },
      device('d0000000-0000-4000-8000-0000000000b2', { platform: 'WEB', alarmEnabled: false, current: false, displayName: '회사 PC' }), phone] });
    expect(await screen.findByRole('img', { name: '알람 받는 기기 1/3' })).toBeTruthy();
    expect(screen.getByRole('img', { name: '웹 로그인 2/1' }).className).toContain('full');
    const h = await here();
    expect(within(h).getByText('웹 브라우저')).toBeTruthy(); // this browser's name, once, in its own group
    expect(within(h).getByRole('button', { name: '웹 브라우저 이름 바꾸기' })).toBeTruthy();
    expect(within(h).queryByRole('button', { name: /로그아웃$/ })).toBeNull(); // this browser signs out from the account menu
    const list = await others();
    expect(within(list).getAllByRole('listitem').map((li) => li.querySelector('.li-t strong')!.textContent)).toEqual(['Galaxy S24', '회사 PC']);
    const s24 = row('Galaxy S24');
    expect(within(s24).getByText('Android 16')).toBeTruthy();
    expect(within(s24).getByText('적용됨')).toBeTruthy();
    expect(within(s24).getByRole('switch', { name: 'Galaxy S24 알람 받기' }).getAttribute('aria-checked')).toBe('true');
    const pc = row('회사 PC');
    expect(within(pc).queryByRole('switch')).toBeNull(); // a browser is no alarm device
    expect(within(pc).getByRole('button', { name: '회사 PC에서 로그아웃' })).toBeTruthy();
    expect(screen.queryByText(/무료 플랜/)).toBeNull();
  });

  it('receiving on and off: PATCH alarmEnabled with CSRF and key', async () => {
    const off = device('d0000000-0000-4000-8000-0000000000a2', { displayName: 'Galaxy A40', alarmEnabled: false });
    const { seen } = setup({ deviceList: [...defaultDevices(), off] });
    fireEvent.click(await screen.findByRole('switch', { name: 'Galaxy S24 알람 받기' }));
    expect(await screen.findByText('Galaxy S24에서는 알람을 받지 않아요')).toBeTruthy();
    const first = writes(seen)[0];
    expect(first).toMatchObject({ method: 'PATCH', path: `/devices/${PHONE}`, body: { alarmEnabled: false } });
    expect(first.headers).toMatchObject({ 'X-CSRF-Token': 'csrf-1' });
    expect(first.headers['Idempotency-Key']).toBeDefined();
    await act(async () => { fireEvent.click(screen.getByRole('switch', { name: 'Galaxy A40 알람 받기' })); });
    expect(writes(seen)[1]).toMatchObject({ method: 'PATCH', path: `/devices/${off.deviceId}`, body: { alarmEnabled: true } });
    await waitFor(() => expect(screen.getByRole('switch', { name: 'Galaxy A40 알람 받기' }).getAttribute('aria-checked')).toBe('true'));
  });

  it('one past the limit: the limit dialog before sending when the list is full, and when the server says so (422)', async () => {
    const three = [1, 2, 3].map((i) => device(`d0000000-0000-4000-8000-00000000000${i}`, { displayName: `폰 ${i}` }));
    const fourth = device('d0000000-0000-4000-8000-000000000004', { displayName: '폰 4', alarmEnabled: false });
    let full = false;
    const { seen } = setup({ deviceList: [...three, fourth],
      handle: (s) => (full && s.method === 'PATCH' ? { status: 422, body: errorBody('DEVICE_LIMIT_EXCEEDED') } : undefined) });
    expect(await screen.findByRole('img', { name: '알람 받는 기기 3/3' })).toBeTruthy();
    fireEvent.click(screen.getByRole('switch', { name: '폰 4 알람 받기' }));
    const limit = await screen.findByRole('alertdialog', { name: '알람 받을 기기는 3대까지예요' });
    expect(writes(seen)).toEqual([]);
    fireEvent.click(within(limit).getByRole('button', { name: '확인' }));
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '폰 1 알람 받기' })); });
    full = true;
    await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '폰 4 알람 받기' })); });
    expect(await screen.findByRole('alertdialog', { name: '알람 받을 기기는 3대까지예요' })).toBeTruthy();
    expect(writes(seen).map((r) => (r.body as { alarmEnabled: boolean }).alarmEnabled)).toEqual([false, true]);
  });

  it('offline: no request', async () => {
    const { seen } = setup();
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    try {
      fireEvent.click(await screen.findByRole('switch', { name: 'Galaxy S24 알람 받기' }));
      expect(await screen.findByText('오프라인에서는 변경할 수 없어요. 연결 후 다시 시도하세요.')).toBeTruthy();
    } finally {
      Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
    }
    expect(writes(seen)).toEqual([]);
  });

  it('rename (G3): the rule first, then PATCHed trimmed; 400 INVALID_DEVICE_NAME keeps the dialog with the rule', async () => {
    let refuse = false;
    const { seen } = setup({ handle: (s) => (refuse && s.method === 'PATCH' ? { status: 400, body: errorBody('INVALID_DEVICE_NAME') } : undefined) });
    fireEvent.click(await screen.findByRole('button', { name: 'Galaxy S24 이름 바꾸기' }));
    let named = await screen.findByRole('dialog', { name: '기기 이름 바꾸기' });
    const input = within(named).getByRole('textbox', { name: '기기 이름' });
    await waitFor(() => expect(document.activeElement).toBe(input));
    fireEvent.change(input, { target: { value: '   ' } });
    fireEvent.click(within(named).getByRole('button', { name: '저장' }));
    expect(await within(named).findByText('1~40자로, 줄바꿈 같은 제어 문자 없이 입력해 주세요.')).toBeTruthy();
    expect(input.getAttribute('aria-invalid')).toBe('true');
    expect(writes(seen)).toEqual([]);
    fireEvent.change(input, { target: { value: '  거실 폰 ' } });
    await act(async () => { fireEvent.click(within(named).getByRole('button', { name: '저장' })); });
    expect(writes(seen)[0]).toMatchObject({ method: 'PATCH', path: `/devices/${PHONE}`, body: { displayName: '거실 폰' } });
    expect(await screen.findByText('이름을 거실 폰(으)로 바꿨어요')).toBeTruthy();
    expect(within(row('거실 폰')).getByText('적용됨')).toBeTruthy(); // the PATCH answer has no G1 counts: the list's kept
    refuse = true;
    fireEvent.click(within(await here()).getByRole('button', { name: '웹 브라우저 이름 바꾸기' }));
    named = await screen.findByRole('dialog', { name: '기기 이름 바꾸기' });
    fireEvent.change(within(named).getByRole('textbox', { name: '기기 이름' }), { target: { value: '회사 PC' } });
    await act(async () => { fireEvent.click(within(named).getByRole('button', { name: '저장' })); });
    expect(within(named).getByText('1~40자로, 줄바꿈 같은 제어 문자 없이 입력해 주세요.')).toBeTruthy();
    expect(screen.getByRole('dialog', { name: '기기 이름 바꾸기' })).toBeTruthy();
  });

  it('a phone behind gets “다시 보내기” (G12): POST resync, then the list again; 429 says the limit', async () => {
    let limited = false;
    const { seen } = setup({
      deviceList: [device(PHONE, { displayName: 'Galaxy S24', failedAlarms: 1 }), device(BROWSER, { platform: 'WEB', alarmEnabled: false, current: true })],
      handle: (s) => (limited && s.path.endsWith('/resync') ? { status: 429, body: errorBody('RATE_LIMITED') } : undefined),
    });
    expect(await screen.findByText('실패 1개')).toBeTruthy();
    const before = seen.filter((r) => r.path === '/devices').length;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Galaxy S24에 다시 보내기' })); });
    expect(writes(seen)[0]).toMatchObject({ method: 'POST', path: `/devices/${PHONE}/resync` });
    expect(await screen.findByText('Galaxy S24에 다시 확인하라고 보냈어요')).toBeTruthy();
    await waitFor(() => expect(seen.filter((r) => r.path === '/devices').length).toBeGreaterThan(before));
    limited = true;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Galaxy S24에 다시 보내기' })); });
    expect(await screen.findByText('기기마다 10분에 3번까지 다시 보낼 수 있어요. 잠시 뒤 다시 시도해 주세요.')).toBeTruthy();
  });

  it('another browser that rings says so and can be turned off from here (PUT ringer false)', async () => {
    const other = device('d0000000-0000-4000-8000-0000000000b2', { platform: 'WEB', alarmEnabled: false, current: false, displayName: '회사 PC', ringerEnabled: true });
    const t = setup({ deviceList: [...defaultDevices(), other] });
    await others();
    expect(within(row('회사 PC')).getByText('보조 울림 켜짐')).toBeTruthy();
    await act(async () => { fireEvent.click(within(row('회사 PC')).getByRole('button', { name: '회사 PC에서 보조 울림 끄기' })); });
    expect(t.calls.turnOff).toEqual([other.deviceId]); // the registration's PUT ringer false (ringing/registration.test.ts)
    expect(await screen.findByText(translate('ko', 'dev.ringerOffToast', { name: '회사 PC' }))).toBeTruthy();
  });

  it('no number before the server says it: no rings while the list fails, then the server’s limit (another plan: 10)', async () => {
    let fails = true;
    setup({ handle: (s) => (s.path === '/devices'
      ? (fails ? { status: 503, body: errorBody('UNAVAILABLE') }
        : { body: { devices: defaultDevices(), activeAlarmDevices: 1, alarmDeviceLimit: 10, activeWebRingers: 0, webRingerLimit: 3, webSessionLimit: 3 } })
      : undefined) });
    const retry = await screen.findByRole('button', { name: '다시 시도' });
    expect(screen.queryByRole('img', { name: /\d\/\d/ })).toBeNull();
    fails = false;
    fireEvent.click(retry);
    expect(await screen.findByRole('img', { name: '알람 받는 기기 1/10' })).toBeTruthy();
    expect(screen.getByRole('img', { name: '웹 로그인 1/3' })).toBeTruthy();
  });

  it('sign another device out (DELETE, asked first); same names say since when; offline sends nothing; one already gone reloads', async () => {
    const old = device('d0000000-0000-4000-8000-0000000000c1', { displayName: 'Galaxy S24', osVersion: 'Android 16', createdAt: '2026-11-03T03:00:00Z' });
    let gone = false;
    const { seen } = setup({ deviceList: [...defaultDevices(), old], handle: (s) => (gone && s.method === 'DELETE' ? { status: 404, body: errorBody('NOT_FOUND') } : undefined) });
    const list = await others();
    await waitFor(() => expect(within(list).getAllByText(/ 등록$/)).toHaveLength(2));
    expect(within(list).getByText('11월 3일 (화) 등록')).toBeTruthy();
    const signOuts = () => within(list).getAllByRole('button', { name: 'Galaxy S24에서 로그아웃' });
    fireEvent.click(signOuts()[1]!);
    let ask = await screen.findByRole('alertdialog', { name: 'Galaxy S24에서 로그아웃할까요?' });
    expect(ask.textContent).toContain('그 기기의 알람이 멈춰요.');
    fireEvent.click(within(ask).getByRole('button', { name: '취소' }));
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    try {
      fireEvent.click(signOuts()[1]!);
      await act(async () => { fireEvent.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '로그아웃' })); });
      expect(await screen.findByText('오프라인에서는 변경할 수 없어요. 연결 후 다시 시도하세요.')).toBeTruthy();
    } finally {
      Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
    }
    expect(writes(seen)).toEqual([]);
    fireEvent.click(signOuts()[1]!);
    ask = await screen.findByRole('alertdialog');
    await act(async () => { fireEvent.click(within(ask).getByRole('button', { name: '로그아웃' })); });
    const sent = writes(seen)[0];
    expect(sent).toMatchObject({ method: 'DELETE', path: `/devices/${old.deviceId}` });
    expect(sent.headers['Idempotency-Key']).toBeDefined();
    expect(await screen.findByText('Galaxy S24에서 로그아웃했어요')).toBeTruthy();
    await waitFor(() => expect(within(list).getAllByRole('listitem')).toHaveLength(1));
    expect(screen.queryByText(/ 등록$/)).toBeNull(); // one name left: nothing more to tell apart
    gone = true;
    fireEvent.click(signOuts()[0]!);
    await act(async () => { fireEvent.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '로그아웃' })); });
    expect(await screen.findByText('그 기기는 이미 목록에서 빠졌어요. 목록을 다시 불러왔어요.')).toBeTruthy();
  });

  it('no phone: what to do (the Android link), the browsers still listed', async () => {
    setup({ deviceList: [defaultDevices()[0]!] });
    expect(await screen.findByText('알람 받는 기기가 없어요')).toBeTruthy();
    expect(screen.getByRole('link', { name: translate('ko', 'web.site.android.link') }).getAttribute('href')).toMatch(/\/support\/$/);
  });
});

describe('v4 devices: ringing in this browser (W7)', () => {
  beforeEach(() => { Object.defineProperty(navigator, 'locks', { value: {}, configurable: true }); });

  it('off by default; on: three steps (limits → permission in the click → sound) → registration → on; the test ring then', async () => {
    const N = installNotification('default', () => 'granted');
    const t = setup();
    const sw = await ringSwitch();
    expect(sw.getAttribute('aria-checked')).toBe('false');
    expect((await here()).textContent).toContain('탭이 열려 있을 때만 울려요');
    expect(within(await here()).getByRole('button', { name: '시험 울림' }).hasAttribute('disabled')).toBe(true);
    fireEvent.click(sw);
    const first = await screen.findByRole('alertdialog', { name: '보조 알람이에요' });
    expect(first.textContent).toContain('1/3');
    expect(first.textContent).toContain('브라우저가 탭을 잠재우거나');
    const more = first.querySelector('details')!;
    expect(more.open).toBe(false);
    expect(more.querySelector('summary')!.textContent).toBe('자세히 보기');
    expect(more.textContent).toContain('larmu.app');
    fireEvent.click(within(first).getByRole('button', { name: '다음' }));
    expect((await screen.findByRole('alertdialog', { name: '알림 허용' })).textContent).toContain('2/3');
    fireEvent.click(within(dialog()).getByRole('button', { name: '알림 허용하기' }));
    expect(N.requestPermission).toHaveBeenCalledTimes(1); // synchronously, in the click (user gesture)
    const sound = await screen.findByRole('alertdialog', { name: '소리 시험' });
    expect(sound.textContent).toContain('3/3');
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '소리 들어보기' })); });
    expect(t.audio.plays).toBe(1);
    expect(within(sound).getByText('들렸나요?')).toBeTruthy();
    expect(ringOn(USER_ID)).toBe(false); // not yet: the registration comes first
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '들렸어요' })); });
    expect(t.calls.register).toBe(1);
    expect(ringOn(USER_ID)).toBe(true);
    expect(localStorage.getItem('larmu.ring.on.' + USER_ID)).toBe(ME);
    expect(await screen.findByText('이 브라우저에서 울리기를 켰어요')).toBeTruthy();
    const state = within(await here()).getByRole('list', { name: '이 브라우저에서 울리기' });
    expect(state.textContent).toContain('알림 허용됨');
    expect(state.textContent).toContain('소리 허용됨(이 페이지)');
    expect(state.textContent).toContain('울릴 알람 1개');
    const test = within(await here()).getByRole('button', { name: '시험 울림' });
    expect(test.hasAttribute('disabled')).toBe(false);
    await act(async () => { fireEvent.click(test); });
    expect(t.audio.plays).toBe(2);
    await waitFor(() => expect(t.seen.some((r) => r.path === '/ring-plan')).toBe(true));
  });

  it('blocked notifications: how to allow per browser, “다시 확인” until allowed; the prompt closed says so', async () => {
    let answer: NotificationPermission = 'default';
    const N = installNotification('default', () => answer);
    setup();
    fireEvent.click(await ringSwitch());
    fireEvent.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '다음' }));
    await act(async () => { fireEvent.click(within(dialog()).getByRole('button', { name: '알림 허용하기' })); });
    expect(await screen.findByText('알림 허용 창이 닫혔어요. 다시 눌러 ‘허용’을 골라 주세요.')).toBeTruthy();
    answer = 'denied';
    await act(async () => { fireEvent.click(within(dialog()).getByRole('button', { name: '알림 허용하기' })); });
    const denied = await screen.findByRole('alertdialog', { name: '알림이 차단돼 있어요' });
    expect(within(denied).getAllByRole('listitem').map((li) => li.textContent)[0]).toBe('Chrome, Edge: 주소창 왼쪽 사이트 정보 > 알림 > 허용');
    fireEvent.click(within(denied).getByRole('button', { name: '다시 확인' }));
    expect(await screen.findByText('아직 차단돼 있어요. 브라우저 설정을 바꾼 뒤 다시 확인해 주세요.')).toBeTruthy();
    N.permission = 'granted';
    fireEvent.click(within(denied).getByRole('button', { name: '다시 확인' }));
    expect(await screen.findByRole('alertdialog', { name: '소리 시험' })).toBeTruthy();
  });

  it('[M2] another browser rings (422 + activeRingers): turn that one off and ring here; refused alone: stays off', async () => {
    installNotification('granted', () => 'granted');
    let full = true;
    const other = device('d0000000-0000-4000-8000-0000000000b2', { platform: 'WEB', alarmEnabled: false, current: false, displayName: '회사 PC',
      lastSeenAt: new Date(Date.now() - 3 * 60_000).toISOString(), ringerEnabled: true });
    const t = setup({ env: testEnv({ register: () => (full ? { ok: false, reason: 'limit', code: 'RINGER_LIMIT_EXCEEDED', activeRingers: [other] as never, limit: 1 } : { ok: true, deviceId: ME }) }) });
    fireEvent.click(await ringSwitch());
    fireEvent.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '다음' }));
    fireEvent.click(within(dialog()).getByRole('button', { name: '알림 허용하기' }));
    const sound = await screen.findByRole('alertdialog', { name: '소리 시험' });
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '소리 들어보기' })); });
    await act(async () => { fireEvent.click(within(sound).getByRole('button', { name: '들렸어요' })); });
    const limit = await screen.findByRole('alertdialog', { name: '울리는 브라우저는 1개까지예요' });
    expect(limit.textContent).toContain('마지막 접속 3분 전');
    expect(ringOn(USER_ID)).toBe(false);
    full = false;
    const switchHere = within(limit).getByRole('button', { name: '회사 PC의 울림을 끄고 이 브라우저에서 울리기' });
    expect(switchHere.textContent).toBe('그 브라우저 끄고 여기서 울리기');
    await act(async () => { fireEvent.click(switchHere); });
    expect(t.calls.turnOff).toEqual([other.deviceId]);
    expect(t.calls.register).toBe(2);
    expect(ringOn(USER_ID)).toBe(true);
    expect(await screen.findByText('회사 PC의 울림을 끄고 이 브라우저에서 울려요')).toBeTruthy();
  });

  it('turning off is immediate and tells the registration; blocked later: the banner and how to fix; how many browsers ring', async () => {
    const N = installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    const [mine, phone] = defaultDevices();
    const t = setup({ deviceList: [{ ...mine, ringerEnabled: true }, phone] });
    expect((await ringSwitch()).getAttribute('aria-checked')).toBe('true');
    expect(await within(await here()).findByText('울리는 브라우저 1/1개')).toBeTruthy();
    N.permission = 'denied';
    act(() => { document.dispatchEvent(new Event('visibilitychange')); });
    expect(await within(await here()).findByText('알림이 차단돼 있어요.')).toBeTruthy();
    expect(within(await here()).getByRole('button', { name: '시험 울림' }).hasAttribute('disabled')).toBe(true);
    fireEvent.click(within(await here()).getByRole('button', { name: '고치는 법' }));
    expect(screen.getByRole('alertdialog', { name: '알림이 차단돼 있어요' })).toBeTruthy();
    fireEvent.click(within(dialog()).getByRole('button', { name: '닫기' }));
    N.permission = 'granted';
    act(() => { document.dispatchEvent(new Event('visibilitychange')); });
    await waitFor(async () => expect((await ringSwitch()).getAttribute('aria-checked')).toBe('true'));
    const sw = await ringSwitch();
    await act(async () => { fireEvent.click(sw); });
    expect(ringOn(USER_ID)).toBe(false);
    expect(t.calls.unregister).toBe(1);
    expect(await screen.findByText('이 브라우저에서 울리기를 껐어요')).toBeTruthy();
  });

  it('[M2] turning off without an answer: says so with a retry (this browser stops at once)', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    let down = true;
    const t = setup({ env: testEnv({ unregister: () => (down ? { ok: false, code: 'NO_ANSWER' } : { ok: true }) }) });
    const sw = await ringSwitch();
    await act(async () => { fireEvent.click(sw); });
    expect(ringOn(USER_ID)).toBe(false);
    const h = await here();
    expect(await within(h).findByText('이 브라우저는 이제 울리지 않지만 서버에 알리지 못했어요. 다른 브라우저에서 켜려면 다시 시도해 주세요.')).toBeTruthy();
    down = false;
    await act(async () => { fireEvent.click(within(h).getByRole('button', { name: '다시 시도' })); });
    expect(t.calls.unregister).toBe(2);
    await waitFor(() => expect(within(h).queryByText(/서버에 알리지 못했어요/)).toBeNull());
  });

  it('phone and tablet browsers: no ringing setting and nothing about it (plan 5.2), the devices still managed', async () => {
    installNotification('default', () => 'granted');
    media.set('(pointer: coarse) and (hover: none)', true);
    setup();
    const h = await here();
    expect(within(h).queryByRole('switch')).toBeNull();
    expect(within(h).queryByText('이 브라우저에서 울리기')).toBeNull();
    expect(h.textContent).not.toContain(translate('ko', 'web.ring.mobileShort'));
    expect(await screen.findByRole('switch', { name: 'Galaxy S24 알람 받기' })).toBeTruthy();
  });

  it('a phone browser with ringing left on from before and notifications blocked: no banner, no “고치는 법” either (plan 5.2)', async () => {
    installNotification('denied', () => 'denied');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    media.set('(pointer: coarse) and (hover: none)', true);
    setup();
    const h = await here();
    await screen.findByRole('switch', { name: 'Galaxy S24 알람 받기' });
    expect(within(h).queryByRole('button', { name: '고치는 법' })).toBeNull();
    expect(h.textContent).not.toContain('알림이 차단돼 있어요');
    expect(within(h).queryByRole('list', { name: '이 브라우저에서 울리기' })).toBeNull();
  });

  it('[plain HTTP] and a browser without the APIs: no switch, the reason', async () => {
    Object.defineProperty(window, 'isSecureContext', { value: false, configurable: true });
    try {
      setup({ env: testEnv({ supported: false }) });
      const h = await here();
      expect(within(h).queryByRole('switch')).toBeNull();
      expect(h.textContent).toContain(translate('ko', 'web.ring.insecureShort'));
    } finally {
      Object.defineProperty(window, 'isSecureContext', { value: true, configurable: true });
    }
  });

  it('a browser without notifications, Worker, SSE or Web Locks: no switch, the reason', async () => {
    setup({ env: testEnv({ supported: false }) });
    const h = await here();
    expect(within(h).queryByRole('switch')).toBeNull();
    expect(h.textContent).toContain('이 브라우저에서는 울릴 수 없어요');
  });
});
