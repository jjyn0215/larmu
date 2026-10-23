// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { alarm, backend, BROWSER, defaultDevices, device, errorBody, PHONE, renderApp, type BackendOptions } from '../test/backend';
import '../test/dom';
import type { Seen } from '../api/testing';
import { validDeviceName } from './deviceName';

function setup(o: Partial<BackendOptions> = {}) {
  const b = backend(o);
  window.history.replaceState(null, '', '/devices');
  renderApp({ fetcher: b.fetcher });
  return b;
}
const writes = (seen: Seen[]) => seen.filter((r) => r.method !== 'GET');

describe('W5 devices', () => {
  it('browser rows are helpers outside the five; only this session’s row says “this browser” (W-D7, O1)', async () => {
    const [mine, phone] = defaultDevices();
    setup({ deviceList: [{ ...mine, lastSeenAt: new Date().toISOString() }, phone,
      device('d0000000-0000-4000-8000-0000000000b2', { platform: 'WEB', alarmEnabled: false, current: false })] });
    const table = await screen.findByRole('table', { name: '내 기기' });
    expect(screen.getByText('알람 받을 기기 1/5대 · 웹 브라우저는 보조 알람이라 5대에 세지 않아요')).toBeTruthy();
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows.map((r) => within(r).getByRole('rowheader').querySelector('.nm')!.textContent)).toEqual(['웹 브라우저 · 이 브라우저', 'Galaxy S24', '웹 브라우저']);
    expect(within(rows[0]).getByText('보조 알람 · 탭이 열려 있을 때만')).toBeTruthy();
    expect(within(rows[0]).getByText('5대에 안 셈')).toBeTruthy();
    expect(within(rows[0]).queryByRole('switch')).toBeNull();
    expect(within(rows[0]).getByText('지금')).toBeTruthy(); // last seen under a minute ago (not Intl's “현재 분”)
    expect(within(rows[1]).getByText('Android 16 · Larmu 1.0.0')).toBeTruthy();
    expect(within(rows[1]).getByText('적용됨')).toBeTruthy();
  });

  it('receiving off after a confirmation (PATCH alarmEnabled:false, CSRF, key); an off phone has no switch — turning on is in its app', async () => {
    const { seen } = setup();
    fireEvent.click(await screen.findByRole('switch', { name: 'Galaxy S24 알람 받기' }));
    const dialog = await screen.findByRole('alertdialog', { name: 'Galaxy S24에서 알람 받기를 끌까요?' });
    expect(dialog.textContent).toContain('다시 켜기는 그 기기의 Larmu 앱에서 해요.');
    await act(async () => { fireEvent.click(within(dialog).getByRole('button', { name: '끄기' })); });
    const patch = writes(seen)[0];
    expect(patch).toMatchObject({ method: 'PATCH', path: `/devices/${PHONE}`, body: { alarmEnabled: false } });
    expect(patch.headers).toMatchObject({ 'X-CSRF-Token': 'csrf-1' });
    expect(patch.headers['Idempotency-Key']).toBeDefined();
    expect(await screen.findByText('Galaxy S24에서는 알람을 받지 않아요')).toBeTruthy();
    expect(await screen.findByText('꺼짐 · 켜기는 그 기기의 앱에서')).toBeTruthy();
    expect(screen.queryByRole('switch', { name: 'Galaxy S24 알람 받기' })).toBeNull();
    expect(seen.some((r) => r.method === 'PATCH' && (r.body as { alarmEnabled?: boolean }).alarmEnabled === true)).toBe(false);
  });

  it('cancelling the confirmation sends nothing; offline sends nothing', async () => {
    const { seen } = setup();
    fireEvent.click(await screen.findByRole('switch', { name: 'Galaxy S24 알람 받기' }));
    fireEvent.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '취소' }));
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    try {
      fireEvent.click(screen.getByRole('switch', { name: 'Galaxy S24 알람 받기' }));
      await act(async () => { fireEvent.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: '끄기' })); });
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
    expect(await screen.findByText('실패 · 실패 1개')).toBeTruthy();
    const before = seen.filter((r) => r.path === '/devices').length;
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Galaxy S24에 다시 보내기' })); });
    expect(writes(seen)[0]).toMatchObject({ method: 'POST', path: `/devices/${PHONE}/resync`, body: undefined });
    expect(await screen.findByText('Galaxy S24에 다시 확인하라고 보냈어요 · 연결되면 적용 상태가 바뀌어요')).toBeTruthy();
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
