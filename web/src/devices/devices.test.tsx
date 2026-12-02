// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { alarm, backend, BROWSER, defaultDevices, device, errorBody, PHONE, renderApp, type BackendOptions } from '../test/backend';
import '../test/dom';
import type { Seen } from '../api/testing';
import { translate } from '../i18n/strings';
import { validDeviceName } from './deviceName';

function setup(o: Partial<BackendOptions> = {}) {
  const b = backend(o);
  window.history.replaceState(null, '', '/devices');
  renderApp({ fetcher: b.fetcher });
  return b;
}
const writes = (seen: Seen[]) => seen.filter((r) => r.method !== 'GET');

describe('W5 devices', () => {
  it('browser rows are helpers outside the plan’s alarm devices; only this session’s row says “this browser” (W-D7, O1)', async () => {
    const [mine, phone] = defaultDevices();
    setup({ deviceList: [{ ...mine, lastSeenAt: new Date().toISOString() }, phone,
      device('d0000000-0000-4000-8000-0000000000b2', { platform: 'WEB', alarmEnabled: false, current: false })] });
    // Web v2 step 4: two groups — the phones that receive alarms (counted), then the browsers (backup ringing, not counted).
    const phones = await screen.findByRole('table', { name: '알람 받는 기기' });
    const browsers = screen.getByRole('table', { name: '웹 브라우저' });
    expect((await screen.findByRole('heading', { name: '알람 받는 기기' })).closest('.sec-head')!.textContent).toBe('알람 받는 기기1/3'); // web-simple: the count on the group's line, no subtitle or plan line
    expect(screen.queryByText(translate('ko', 'plan.freeLine', { devices: 3, ringers: 1, sessions: 1 }))).toBeNull();
    const names = (table: HTMLElement) => within(table).getAllByRole('row').slice(1).map((r) => within(r).getByRole('rowheader').querySelector('.nm')!.firstChild!.textContent);
    expect(names(phones)).toEqual(['Galaxy S24']);
    expect(names(browsers)).toEqual(['웹 브라우저', '웹 브라우저']);
    const [here, other] = within(browsers).getAllByRole('row').slice(1);
    // Only this session's row is marked, beside its name; only this browser knows whether it rings (design W.webRowSub).
    expect(within(here!).getByText('이 브라우저').className).toBe('here'); // small plain words, no pill (copy-diet §2)
    expect(within(other!).queryByText('이 브라우저')).toBeNull();
    expect(within(browsers).queryByText('탭이 열려 있을 때만 울려요')).toBeNull(); // said once, by the ringing panel (web v3)
    expect(within(browsers).queryByRole('switch')).toBeNull(); // a browser is no alarm device
    expect(within(here!).getByText('꺼짐')).toBeTruthy(); // its backup ringing
    expect(within(here!).getByText('지금')).toBeTruthy(); // last seen under a minute ago (not Intl's “현재 분”)
    const phone1 = within(phones).getAllByRole('row')[1]!;
    expect(within(phone1).getByText('Android 16')).toBeTruthy();
    expect(within(phone1).getByText('적용됨')).toBeTruthy();
    expect(within(phone1).getByRole('button', { name: 'Galaxy S24 이름 바꾸기' })).toBeTruthy();
  });

  it('receiving on and off from the web (decision 2026-10-23, design web-devices): PATCH alarmEnabled with CSRF and key', async () => {
    const off = device('d0000000-0000-4000-8000-0000000000a2', { displayName: 'Galaxy A40', alarmEnabled: false });
    const { seen } = setup({ deviceList: [...defaultDevices(), off] });
    fireEvent.click(await screen.findByRole('switch', { name: 'Galaxy S24 알람 받기' }));
    expect(await screen.findByText('Galaxy S24에서는 알람을 받지 않아요')).toBeTruthy();
    const first = writes(seen)[0];
    expect(first).toMatchObject({ method: 'PATCH', path: `/devices/${PHONE}`, body: { alarmEnabled: false } });
    expect(first.headers).toMatchObject({ 'X-CSRF-Token': 'csrf-1' });
    expect(first.headers['Idempotency-Key']).toBeDefined();
    const a40 = screen.getByRole('switch', { name: 'Galaxy A40 알람 받기' });
    expect(a40.getAttribute('aria-checked')).toBe('false');
    await act(async () => { fireEvent.click(a40); });
    expect(writes(seen)[1]).toMatchObject({ method: 'PATCH', path: `/devices/${off.deviceId}`, body: { alarmEnabled: true } });
    expect(await screen.findByText('Galaxy A40에서 알람을 받아요')).toBeTruthy();
    await waitFor(() => expect(screen.getByRole('switch', { name: 'Galaxy A40 알람 받기' }).getAttribute('aria-checked')).toBe('true'));
  });

  it('one past the limit: the limit dialog (422 DEVICE_LIMIT_EXCEEDED), before sending when the list is full and when the server says so', async () => {
    const three = [1, 2, 3].map((i) => device(`d0000000-0000-4000-8000-00000000000${i}`, { displayName: `폰 ${i}` }));
    const fourth = device('d0000000-0000-4000-8000-000000000004', { displayName: '폰 4', alarmEnabled: false });
    let full = false;
    const { seen } = setup({ deviceList: [...three, fourth],
      handle: (s) => (full && s.method === 'PATCH' ? { status: 422, body: errorBody('DEVICE_LIMIT_EXCEEDED') } : undefined) });
    await waitFor(async () => expect((await screen.findByRole('heading', { name: '알람 받는 기기' })).closest('.sec-head')!.textContent).toBe('알람 받는 기기3/3'));
    const lists = () => seen.filter((r) => r.path === '/devices').length;
    const before = lists();
    fireEvent.click(screen.getByRole('switch', { name: '폰 4 알람 받기' }));
    const dialog = await screen.findByRole('alertdialog', { name: '알람 받을 기기는 3대까지예요' });
    expect(dialog.textContent).not.toContain('422'); // the code is for diagnostics (copy-diet §2)
    expect(writes(seen)).toEqual([]);
    // Decided from the list alone: the list is read again, it may be out of date (review R2).
    await waitFor(() => expect(lists()).toBeGreaterThan(before));
    fireEvent.click(within(dialog).getByRole('button', { name: '확인' }));
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    // Another device turned one off meanwhile (the list says two), but the server still counts three.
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

  it('rename (G3): the server rule is checked first; a valid name is PATCHed trimmed', async () => {
    const { seen } = setup();
    fireEvent.click(await screen.findByRole('button', { name: 'Galaxy S24 이름 바꾸기' }));
    const dialog = await screen.findByRole('dialog', { name: '기기 이름 바꾸기' });
    const input = within(dialog).getByRole('textbox', { name: '기기 이름' });
    expect(document.activeElement).toBe(input);
    fireEvent.change(input, { target: { value: '   ' } });
    fireEvent.click(within(dialog).getByRole('button', { name: '저장' }));
    expect(await within(dialog).findByRole('alert')).toBeTruthy();
    expect(input.getAttribute('aria-invalid')).toBe('true');
    expect(writes(seen)).toEqual([]);
    fireEvent.change(input, { target: { value: '  거실 폰 ' } });
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '저장' })); });
    expect(writes(seen)[0]).toMatchObject({ method: 'PATCH', path: `/devices/${PHONE}`, body: { displayName: '거실 폰' } });
    expect(await screen.findByText('이름을 거실 폰(으)로 바꿨어요')).toBeTruthy();
    const row = screen.getByRole('button', { name: '거실 폰 이름 바꾸기' }).closest('tr')!;
    expect(within(row).getByText('적용됨')).toBeTruthy(); // the PATCH answer has no G1 counts: keep the list's
  });

  it('rename answered 400 INVALID_DEVICE_NAME keeps the dialog with the rule', async () => {
    setup({ handle: (s) => (s.method === 'PATCH' ? { status: 400, body: errorBody('INVALID_DEVICE_NAME') } : undefined) });
    fireEvent.click(await screen.findByRole('button', { name: '웹 브라우저 이름 바꾸기' }));
    const dialog = await screen.findByRole('dialog', { name: '기기 이름 바꾸기' });
    fireEvent.change(within(dialog).getByRole('textbox', { name: '기기 이름' }), { target: { value: '회사 PC' } });
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '저장' })); });
    expect(within(dialog).getByRole('alert').textContent).toBe('1~40자로, 줄바꿈 같은 제어 문자 없이 입력해 주세요.');
    expect(screen.getByRole('dialog', { name: '기기 이름 바꾸기' })).toBeTruthy();
  });

  it('a phone with alarms not applied gets “다시 보내기” (G12): POST resync, then the list again; 429 says the limit', async () => {
    let limited = false;
    const { seen } = setup({
      deviceList: [device(PHONE, { displayName: 'Galaxy S24', failedAlarms: 1 }), device(BROWSER, { platform: 'WEB', alarmEnabled: false, current: true })],
      handle: (s) => (limited && s.path.endsWith('/resync') ? { status: 429, body: errorBody('RATE_LIMITED') } : undefined),
    });
    expect(await screen.findByText('실패 1개')).toBeTruthy();
    const before = seen.filter((r) => r.path === '/devices').length;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Galaxy S24에 다시 보내기' })); });
    expect(writes(seen)[0]).toMatchObject({ method: 'POST', path: `/devices/${PHONE}/resync`, body: undefined });
    expect(await screen.findByText('Galaxy S24에 다시 확인하라고 보냈어요')).toBeTruthy();
    await waitFor(() => expect(seen.filter((r) => r.path === '/devices').length).toBeGreaterThan(before));
    limited = true;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Galaxy S24에 다시 보내기' })); });
    expect(await screen.findByText('기기마다 10분에 3번까지 다시 보낼 수 있어요. 잠시 뒤 다시 시도해 주세요.')).toBeTruthy();
  });

  it('name rule matches the server (trim, 1–40 code points, no control characters)', () => {
    expect(validDeviceName('  폰 ')).toBe('폰');
    expect(validDeviceName('')).toBeNull();
    expect(validDeviceName('😀'.repeat(40))).toBe('😀'.repeat(40));
    expect(validDeviceName('😀'.repeat(41))).toBeNull();
    expect(validDeviceName('a\nb')).toBeNull();
    // S1-d3: no bidi controls, zero-width characters, line/paragraph separators or unpaired surrogates either.
    for (const bad of ['PC\u202Egnp', 'P\u200BC', '👨\u200D💻', 'a\u2028b', 'a\u2029b', 'a\uD800b', 'a\uDC00']) expect(validDeviceName(bad)).toBeNull();
    expect(validDeviceName('Chrome · Windows')).toBe('Chrome · Windows');
  });
});

describe('S1-d ringing browsers on the devices page', () => {
  it('another browser that rings shows “보조 울림 켜짐” and can be turned off from here (PUT ringer false)', async () => {
    const other = device('d0000000-0000-4000-8000-0000000000b2', { platform: 'WEB', alarmEnabled: false, current: false, displayName: '회사 PC', ringerEnabled: true });
    const { seen } = setup({ deviceList: [...defaultDevices(), other] });
    const row = (await screen.findByRole('button', { name: '회사 PC에서 보조 울림 끄기' })).closest('tr')!;
    expect(within(row).getByText('보조 울림 켜짐')).toBeTruthy();
    await act(async () => { fireEvent.click(within(row).getByRole('button', { name: '회사 PC에서 보조 울림 끄기' })); });
    expect(seen.find((r) => r.method === 'PUT')).toMatchObject({ path: `/devices/${other.deviceId}/ringer`, body: { enabled: false } });
    expect(await screen.findByText(translate('ko', 'dev.ringerOffToast', { name: '회사 PC' }))).toBeTruthy(); // the key, not its wording
  });

  it('no number before the server says it: no empty {n} without a list, no “0대” when the list failed before a 422', async () => {
    const three = [1, 2, 3].map((i) => device(`d0000000-0000-4000-8000-00000000000${i}`, { displayName: `폰 ${i}`, alarmEnabled: i !== 3 }));
    let listFails = true;
    const b = backend({ deviceList: three, handle: (s) => {
      if (s.path === '/devices' && listFails) return { status: 503, body: errorBody('UNAVAILABLE') };
      if (s.method === 'PATCH' && s.path.endsWith('3')) return { status: 422, body: errorBody('DEVICE_LIMIT_EXCEEDED') };
      return undefined;
    } });
    // 폰 3's answer waits until the list has failed again.
    let answer3 = () => {};
    const held = new Promise<void>((r) => { answer3 = r; });
    const fetcher = (async (input: RequestInfo | URL, init?: RequestInit) => {
      if (init?.method === 'PATCH' && String(input).endsWith('3')) await held;
      return b.fetcher(input, init);
    }) as typeof fetch;
    window.history.replaceState(null, '', '/devices');
    renderApp({ fetcher });
    const retry = await screen.findByRole('button', { name: '다시 시도' });
    expect(document.body.textContent).not.toMatch(/대에 세지 않아요|대에 안 셈|무료 플랜/); // no list yet: no line with an empty number
    listFails = false;
    fireEvent.click(retry);
    await waitFor(async () => expect((await screen.findByRole('heading', { name: '알람 받는 기기' })).closest('.sec-head')!.textContent).toBe('알람 받는 기기2/3'));
    fireEvent.click(screen.getByRole('switch', { name: '폰 3 알람 받기' }));
    listFails = true;
    await act(async () => { fireEvent.click(screen.getByRole('switch', { name: '폰 1 알람 받기' })); }); // saved; reading the list again fails
    await screen.findByRole('button', { name: '다시 시도' });
    await act(async () => { answer3(); });
    const dialog = await screen.findByRole('alertdialog');
    expect(dialog.textContent).toContain('알람 받을 기기는 3대까지예요'); // the last list's number
    expect(dialog.textContent).not.toContain('0대');
  });

  it('the device limit comes from the server (plan): n of the limit, and a dialog decided from it', async () => {
    const four = [1, 2, 3].map((i) => device(`d0000000-0000-4000-8000-00000000000${i}`, { displayName: `폰 ${i}` }));
    setup({ deviceList: [...four, device('d0000000-0000-4000-8000-000000000004', { displayName: '폰 4', alarmEnabled: false })],
      handle: (s) => (s.path === '/devices' ? { body: { devices: [...four, device('d0000000-0000-4000-8000-000000000004', { displayName: '폰 4', alarmEnabled: false })],
        activeAlarmDevices: 3, alarmDeviceLimit: 3 } } : undefined) });
    await waitFor(async () => expect((await screen.findByRole('heading', { name: '알람 받는 기기' })).closest('.sec-head')!.textContent).toBe('알람 받는 기기3/3'));
    fireEvent.click(screen.getByRole('switch', { name: '폰 4 알람 받기' }));
    expect(await screen.findByRole('alertdialog')).toBeTruthy();
  });

  it('the limit as the server gives it (another plan: 10), and no plan line at all (web-simple)', async () => {
    setup({ handle: (s) => (s.path === '/devices' ? { body: { devices: defaultDevices(), activeAlarmDevices: 1, alarmDeviceLimit: 10, activeWebRingers: 0,
      webRingerLimit: 3, webSessionLimit: 3 } } : undefined) });
    await waitFor(async () => expect((await screen.findByRole('heading', { name: '알람 받는 기기' })).closest('.sec-head')!.textContent).toBe('알람 받는 기기1/10'));
    expect(screen.queryByText(/무료 플랜/)).toBeNull();
  });

  it('another device can be removed (DELETE, confirmed first); this browser cannot; same names say since when (2026-12-02)', async () => {
    const old = device('d0000000-0000-4000-8000-0000000000c1', { displayName: 'Galaxy S24', osVersion: 'Android 16', createdAt: '2026-11-03T03:00:00Z' });
    const { seen } = setup({ deviceList: [...defaultDevices(), old] });
    const phones = await screen.findByRole('table', { name: '알람 받는 기기' });
    // Two rows with one name: each says since when; a name of its own says nothing more.
    await waitFor(() => expect(within(phones).getAllByText(/ 등록$/)).toHaveLength(2));
    expect(within(phones).getByText('11월 3일 (화) 등록')).toBeTruthy();
    const browsers = screen.getByRole('table', { name: '웹 브라우저' });
    expect(within(browsers).queryByRole('button', { name: /지우기$/ })).toBeNull(); // this browser signs out instead
    expect(within(browsers).queryByText(/ 등록$/)).toBeNull();
    const removes = within(phones).getAllByRole('button', { name: 'Galaxy S24 지우기' });
    fireEvent.click(removes[1]!);
    const dialog = await screen.findByRole('alertdialog', { name: '기기를 지울까요?' });
    expect(dialog.textContent).toContain('Galaxy S24에서 로그아웃돼요. 다시 쓰려면 그 기기에서 로그인하세요.');
    fireEvent.click(within(dialog).getByRole('button', { name: '취소' }));
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(writes(seen)).toEqual([]);
    fireEvent.click(within(phones).getAllByRole('button', { name: 'Galaxy S24 지우기' })[1]!);
    await act(async () => { fireEvent.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '지우기' })); });
    const sent = writes(seen)[0];
    expect(sent).toMatchObject({ method: 'DELETE', path: `/devices/${old.deviceId}` });
    expect(sent.headers['Idempotency-Key']).toBeDefined();
    expect(await screen.findByText('Galaxy S24에서 로그아웃했어요')).toBeTruthy();
    await waitFor(() => expect(within(screen.getByRole('table', { name: '알람 받는 기기' })).getAllByRole('row')).toHaveLength(2));
    expect(screen.queryByText(/ 등록$/)).toBeNull(); // one name left: nothing more to tell apart
  });

  it('removing offline sends nothing; a device already gone reloads the list', async () => {
    const other = device('d0000000-0000-4000-8000-0000000000c2', { displayName: 'Pixel 8' });
    const { seen } = setup({ deviceList: [...defaultDevices(), other],
      handle: (s) => (s.method === 'DELETE' ? { status: 404, body: errorBody('NOT_FOUND') } : undefined) });
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    try {
      fireEvent.click(await screen.findByRole('button', { name: 'Pixel 8 지우기' }));
      await act(async () => { fireEvent.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '지우기' })); });
      expect(await screen.findByText('오프라인에서는 변경할 수 없어요. 연결 후 다시 시도하세요.')).toBeTruthy();
    } finally {
      Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
    }
    expect(writes(seen)).toEqual([]);
    fireEvent.click(screen.getByRole('button', { name: 'Pixel 8 지우기' }));
    await act(async () => { fireEvent.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '지우기' })); });
    expect(await screen.findByText('그 기기는 이미 목록에서 빠졌어요. 목록을 다시 불러왔어요.')).toBeTruthy();
    expect(writes(seen)).toHaveLength(1);
  });
});

describe('W5 resend from the schedule peek (design web.js peek devices)', () => {
  it('only a device that could not schedule it gets “다시 보내기”; after it the device states are read again', async () => {
    const A = 'a5555555-5555-4555-8555-555555555555';
    const b = backend({
      alarms: [alarm(A, { title: '운동' })],
      devices: () => [
        { deviceId: PHONE, platform: 'ANDROID', alarmEnabled: true, current: false, displayName: 'Galaxy S24', applyState: 'FAILED' },
        { deviceId: 'd2', platform: 'ANDROID', alarmEnabled: true, current: false, applyState: 'APPLIED', appliedRevision: '12' },
      ],
    });
    window.history.replaceState(null, '', `/schedules?peek=${A}`);
    renderApp({ fetcher: b.fetcher });
    const peek = await screen.findByRole('region', { name: '일정 사이드 피크' });
    const resend = await within(peek).findByRole('button', { name: 'Galaxy S24에 다시 보내기' });
    expect(within(peek).getAllByRole('button', { name: /에 다시 보내기$/ })).toHaveLength(1);
    expect(within(peek).getByText('Android 기기')).toBeTruthy();
    const reads = () => b.seen.filter((r) => r.path === `/alarms/${A}/devices`).length;
    const before = reads();
    await act(async () => { fireEvent.click(resend); });
    expect(b.seen.find((r) => r.method === 'POST')).toMatchObject({ path: `/devices/${PHONE}/resync` });
    await waitFor(() => expect(reads()).toBeGreaterThan(before));
  });
});
