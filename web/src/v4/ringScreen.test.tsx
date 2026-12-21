// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { translate } from '../i18n/strings';
import { clearRingPrefs } from '../schedules/ringPrefs';
import { backend, group, GROUP_ID, PHONE, renderApp, USER_ID } from '../test/backend';
import '../test/dom';
import { installNotification, ME, testEnv } from '../test/ringing';

/*
 * Web v4 V6 (docs/web-v4-plan.md 3.2): the ring screen on the old screen's round (ringing/useRingRound) — what
 * ringScreen.test.tsx checks on the old screen, here through the v4 sky, 끄기, N분 뒤 다시 ± and the scope under 다른 기기.
 * No group hold and no 나만 끄기 (plan 5.1).
 */
const T = (key: Parameters<typeof translate>[1], params?: Parameters<typeof translate>[2]) => translate('ko', key, params);
const OCC = 'occ-1';
const ALARM_ID = 'a1111111-1111-4111-8111-111111111111';
const iso = (ms: number) => new Date(ms).toISOString();

function due(extra: Record<string, unknown> = {}) {
  const now = Date.now();
  return {
    occurrenceId: OCC, alarmId: ALARM_ID, scheduleVersion: '1', plannedAt: iso(now - 30_000), expiresAt: iso(now + 59 * 60_000), lateRingUntil: iso(now + 9 * 60_000),
    title: '출근', scope: 'PERSONAL', localLabel: '07:00', ownState: 'NONE', snoozeCount: 0, remoteSnoozeCount: 0, memberRevision: '4', snoozeMinutes: 10,
    dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES', ...extra,
  };
}

function setup(o: { item?: () => Record<string, unknown>; env?: ReturnType<typeof testEnv>; phoneApplied?: boolean; groups?: unknown[]; serverAhead?: number;
  more?: () => Record<string, unknown>[]; path?: string } = {}) {
  installNotification('granted', () => 'granted');
  localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
  const t = o.env ?? testEnv();
  let item = o.item ?? (() => due());
  const acted: { path: string; body: Record<string, unknown> }[] = [];
  const b = backend({
    groups: o.groups,
    devices: () => (o.phoneApplied ? [{ deviceId: PHONE, platform: 'ANDROID', alarmEnabled: true, current: false, applyState: 'APPLIED', appliedRevision: '3' }] : []),
    handle: (s) => {
      if (s.path === '/ring-plan') {
        const now = Date.now();
        return { body: { userId: USER_ID, serverNow: iso(now + (o.serverAhead ?? 0)), generatedAt: iso(now), cursor: '1', from: iso(now - 3_600_000),
          to: iso(now + 172_800_000), truncated: false, items: [item(), ...(o.more?.() ?? [])] } };
      }
      if (/^\/occurrences\/[^/]+\/actions$/.test(s.path) && s.method === 'POST') {
        const body = s.body as Record<string, unknown>;
        acted.push({ path: s.path, body });
        const type = body.type as string;
        const before = item;
        item = () => ({ ...before(), ownState: type === 'DISMISS' ? 'DISMISSED' : 'SNOOZED', snoozeUntil: body.snoozeUntil, snoozeCount: type === 'SNOOZE' ? 1 : 0 });
        return { body: { occurrenceId: OCC, alarmId: ALARM_ID, accepted: true, fanOut: { status: 'SENT', targeted: 1, skipped: 0 },
          state: { occurrenceId: OCC, kind: type === 'DISMISS' ? 'DISMISSED' : 'SNOOZED', ownSnoozeCount: 0, remoteSnoozeCount: 0, revision: '5' } } };
      }
      return undefined;
    },
  });
  window.history.replaceState(null, '', o.path ?? '/groups');
  renderApp({ fetcher: b.fetcher, ringingEnv: t.env, v4: true });
  return { ...t, ...b, acted, setItem: (next: () => Record<string, unknown>) => { item = next; } };
}
/** The v4 screen (its name is the alarm's alone; the old one's title runs on into the time). */
const ringScreen = () => screen.findByRole('alertdialog', { name: '출근' }, { timeout: 3000 });
const stop = (dlg: HTMLElement) => within(dlg).getByRole('button', { name: T('app.ring.stop') });
const again = (dlg: HTMLElement, min = 10) => within(dlg).getByRole('button', { name: T('app.ring.again', { min }) });
/** 다른 기기 → 내 기기 모두. */
const allMine = (dlg: HTMLElement) => {
  fireEvent.click(within(dlg).getByRole('button', { name: T('web.dev.others') }));
  fireEvent.click(within(dlg).getByRole('radio', { name: T('web.wr.scopeAll') }));
};
const serverChanged = (t: ReturnType<typeof setup>) => act(async () => { t.calls.handlers.at(-1)!.onEnvelope(); await new Promise((r) => setTimeout(r, 1_100)); });

describe('v4 ring screen', () => {
  beforeEach(() => { Object.defineProperty(navigator, 'locks', { value: {}, configurable: true }); });
  afterEach(() => {
    document.documentElement.classList.remove('v4');
    delete (globalThis as { Notification?: unknown }).Notification;
    localStorage.clear();
    clearRingPrefs(USER_ID);
  });

  it('an alertdialog only its buttons end: the name focused, Esc ignored; the sky, the time, 끄기, N분 뒤 다시; 이 브라우저만 by default', async () => {
    const t = setup();
    const dlg = await ringScreen();
    expect(document.querySelector('.wring')).toBeNull(); // not the old screen
    const name = within(dlg).getByRole('heading', { level: 1, name: '출근' });
    await waitFor(() => expect(document.activeElement).toBe(name));
    fireEvent.keyDown(document.activeElement!, { key: 'Escape' });
    expect(screen.getByRole('alertdialog', { name: '출근' })).toBeTruthy();
    expect(dlg.closest('.ring4')!.querySelector('.ring-sky .ring-dawn')).toBeTruthy();
    expect(dlg.closest('.ring4')!.querySelector('.ring-sky .ring-sun')).toBeTruthy();
    expect(stop(dlg)).toBeTruthy();
    expect(again(dlg)).toBeTruthy();
    // Where it acts: this browser, and 내 기기 모두 behind 다른 기기 (closed).
    expect(dlg.querySelector('.ring-foot')!.textContent).toContain(T('wr.scopeHere'));
    const other = within(dlg).getByRole('button', { name: T('web.dev.others') });
    expect(other.getAttribute('aria-expanded')).toBe('false');
    expect(within(dlg).queryByRole('radio')).toBeNull();
    fireEvent.click(other);
    const scope = within(dlg).getByRole('radiogroup', { name: T('web.wr.scope') });
    expect(within(scope).getByRole('radio', { name: T('wr.scopeHere') }).getAttribute('aria-checked')).toBe('true');
    expect(within(scope).getByRole('radio', { name: T('web.wr.scopeAll') }).getAttribute('aria-describedby')).toBeTruthy(); // 온라인일 때만
    // Arrows choose, as a radio group.
    fireEvent.keyDown(within(scope).getByRole('radio', { name: T('wr.scopeHere') }), { key: 'ArrowDown' });
    expect(within(scope).getByRole('radio', { name: T('web.wr.scopeAll') }).getAttribute('aria-checked')).toBe('true');
    expect(dlg.querySelector('.ring-foot')!.textContent).toContain(T('web.wr.scopeAll'));
    // No group hold, no badges; the backup line last.
    expect(dlg.textContent).not.toContain(T('app.ring.justMeStop'));
    expect(dlg.textContent).not.toContain(T('app.ring.left', { n: 3 }));
    const ps = [...dlg.querySelectorAll('p')].filter((p) => !p.classList.contains('vh'));
    expect(ps.at(-1)!.textContent).toBe(T('web.top.on'));
    expect(t.audio.ringing).toBe(false);
    expect(t.notes).toEqual([]);
  });

  it('[web-check bug 1] the big line is the planned time alone, the date over it — never the server’s whole label', async () => {
    const planned = Date.parse('2026-12-03T07:53:00Z'); // 16:53 in Seoul
    setup({ item: () => due({ localLabel: '2026. 12. 3. (목) 16:53', plannedAt: iso(planned) }) });
    const dlg = await ringScreen();
    expect(dlg.querySelector('.ring-time')!.textContent).toBe('16:53');
    expect(dlg.querySelector('.ring-date')!.textContent).toBe('12월 3일 목요일');
    expect(dlg.textContent).not.toContain('2026. 12. 3.');
    expect(dlg.getAttribute('aria-describedby')).toBe(dlg.querySelector('.ring-time')!.id);
  });

  it('N분 뒤 다시 starts at the alarm’s length; −/+ step for this snooze only, said politely; the server told that length', async () => {
    const t = setup();
    const dlg = await ringScreen();
    const live = dlg.querySelector('[aria-live="polite"]')!;
    fireEvent.click(within(dlg).getByRole('button', { name: T('app.ring.longer') }));
    expect(again(dlg, 15)).toBeTruthy();
    expect(live.textContent).toBe(T('app.ring.again', { min: 15 }));
    for (let i = 0; i < 4; i++) fireEvent.click(within(dlg).getByRole('button', { name: T('app.ring.shorter') }));
    expect(again(dlg, 3)).toBeTruthy();
    allMine(dlg);
    await act(async () => { fireEvent.click(again(dlg, 3)); });
    await waitFor(() => expect(t.acted).toHaveLength(1));
    const body = t.acted[0].body as { clientActionAt: string; snoozeUntil: string };
    expect(Date.parse(body.snoozeUntil) - Date.parse(body.clientActionAt)).toBe(3 * 60_000);
  });

  it('only lengths that fit before the close (on the server’s clock); none left: 더 미룰 수 없어요', async () => {
    setup({ serverAhead: 6 * 60_000, item: () => due({ expiresAt: iso(Date.now() + 14 * 60_000) }) });
    let dlg = await ringScreen();
    expect(again(dlg, 5)).toBeTruthy();
    expect((within(dlg).getByRole('button', { name: T('app.ring.longer') }) as HTMLButtonElement).disabled).toBe(true);
    cleanup();
    localStorage.clear();
    setup({ item: () => due({ expiresAt: iso(Date.now() + 30_000) }) });
    dlg = await ringScreen();
    expect(within(dlg).queryByRole('button', { name: /뒤 다시/ })).toBeNull();
    expect(dlg.textContent).toContain(T('app.ring.noMore'));
  });

  it('a group alarm: its orb and name under the alarm’s; 끄기 holds nothing and sends nothing (the web never sends to the group)', async () => {
    const t = setup({ item: () => due({ scope: 'GROUP', groupId: GROUP_ID }), groups: [group('MEMBER', '산악회')] });
    const dlg = await ringScreen();
    await waitFor(() => expect(dlg.querySelector('.ring-group')?.textContent).toBe('산악회'));
    expect(dlg.querySelector('.ring-group .orb')).toBeTruthy();
    await act(async () => { fireEvent.click(stop(dlg)); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(t.acted).toEqual([]);
    expect(document.body.textContent).not.toContain(T('app.ring.justMeStop'));
  });

  it('dismiss here: nothing sent, the screen closes and the round does not ring again here', async () => {
    const t = setup();
    const dlg = await ringScreen();
    await act(async () => { fireEvent.click(stop(dlg)); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(await screen.findByText(T('web.wr.dismissedHereMaybe'))).toBeTruthy();
    expect(t.acted).toEqual([]);
    await serverChanged(t);
    expect(screen.queryByRole('alertdialog')).toBeNull();
  });

  it('“휴대폰은 따로 울려요” after dismissing here, only when an Android device has the alarm applied', async () => {
    const t = setup({ phoneApplied: true });
    const dlg = await ringScreen();
    // The screen asks where the alarm is applied as it opens: pressed after that answer (a person is never quicker).
    await waitFor(() => expect(t.seen.some((r) => r.path === `/alarms/${ALARM_ID}/devices`)).toBe(true));
    await act(async () => { await new Promise((r) => setTimeout(r, 0)); });
    await act(async () => { fireEvent.click(stop(dlg)); });
    expect(await screen.findByText(T('web.wr.dismissedHere'))).toBeTruthy();
  });

  it('snooze here: the band counts down to the next round; “스누즈 끝내기” ends it', async () => {
    const t = setup();
    const dlg = await ringScreen();
    await act(async () => { fireEvent.click(again(dlg)); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(await screen.findByText(T('wr.snoozedHere', { min: 10 }))).toBeTruthy();
    const band = (await screen.findByText(/에 다시 울려요$/)).closest('[role="status"]') as HTMLElement;
    expect(t.acted).toEqual([]);
    await act(async () => { fireEvent.click(within(band).getByRole('button', { name: T('wr.endSnooze') })); });
    await waitFor(() => expect(screen.queryByText(/에 다시 울려요/)).toBeNull());
  });

  it('내 기기 모두: 끄기 is SELF DISMISS with its action ID, N분 뒤 다시 SELF SNOOZE; the screen closes', async () => {
    let t = setup();
    let dlg = await ringScreen();
    allMine(dlg);
    await act(async () => { fireEvent.click(stop(dlg)); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(t.acted[0].path).toBe(`/occurrences/${OCC}/actions`);
    expect(t.acted[0].body).toMatchObject({ type: 'DISMISS', requestedScope: 'SELF_DEVICES', baseMemberRevision: '4' });
    expect(t.acted[0].body.actionId).toEqual(expect.any(String));
    expect(await screen.findByText(T('web.wr.dismissedAllDevices'))).toBeTruthy();
    cleanup();
    localStorage.clear();
    clearRingPrefs(USER_ID);
    t = setup();
    dlg = await ringScreen();
    allMine(dlg);
    await act(async () => { fireEvent.click(again(dlg)); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(t.acted[0].body).toMatchObject({ type: 'SNOOZE', requestedScope: 'SELF_DEVICES' });
    expect(await screen.findByText(T('wr.snoozedAll', { min: 10 }))).toBeTruthy();
  });

  it('offline: 내 기기 모두 is not sent (said why, on the screen: it is over the toasts); 이 브라우저만 still works', async () => {
    const t = setup();
    const dlg = await ringScreen();
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    try {
      act(() => { window.dispatchEvent(new Event('offline')); });
      allMine(dlg);
      fireEvent.click(again(dlg));
      expect((await within(dlg).findByRole('alert')).textContent).toBe(T('web.wr.needOnline'));
      expect(t.acted).toEqual([]);
      // Closing 다른 기기 goes back to this browser.
      fireEvent.click(within(dlg).getByRole('button', { name: T('web.dev.others') }));
      await act(async () => { fireEvent.click(stop(dlg)); });
      await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
      expect(t.acted).toEqual([]);
    } finally {
      Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
    }
  });

  it('[V6 review P1-1] one round after another: the same modal layer, the next name takes focus, Tab goes round inside it', async () => {
    const t = setup({ more: () => [due({ occurrenceId: 'occ-2', alarmId: 'a2222222-2222-4222-8222-222222222222', title: '약', plannedAt: iso(Date.now() - 10_000) })] });
    const dlg = await ringScreen();
    const layer = dlg.closest('.ring4') as HTMLElement;
    await waitFor(() => expect(document.activeElement).toBe(within(dlg).getByRole('heading', { level: 1, name: '출근' })));
    await act(async () => { fireEvent.click(stop(dlg)); });
    const next = await screen.findByRole('alertdialog', { name: '약' });
    expect(next).toBe(dlg); // the same panel, its contents changed
    expect(next.closest('.ring4')).toBe(layer);
    expect(layer.hasAttribute('data-modal-layer')).toBe(true);
    await waitFor(() => expect(document.activeElement).toBe(within(next).getByRole('heading', { level: 1, name: '약' })));
    expect(document.querySelector('.app')!.closest('[inert]')).toBeTruthy(); // the page under it still inert
    // Tab from the last control goes to the first, both in the panel.
    const controls = [...next.querySelectorAll<HTMLElement>('button:not([disabled])')].filter((b) => !b.closest('[hidden]'));
    controls.at(-1)!.focus();
    fireEvent.keyDown(controls.at(-1)!, { key: 'Tab' });
    expect(next.contains(document.activeElement)).toBe(true);
    expect(document.activeElement).toBe(controls[0]);
    await act(async () => { fireEvent.click(stop(next)); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(t.acted).toEqual([]);
  });

  it('[V6 review P1-2] a ring over an open dialog: the dialog stays (inert under it); when the ring ends focus goes back into it', async () => {
    // The ring comes once the dialog is open (the server says it is due), not at a time on the clock: on a slow runner a
    // ring 1.5 s ahead came before the dialog opened, and a dialog opened over the ring is not under it.
    const later = Date.now() + 3_600_000;
    const t = setup({ path: '/devices', item: () => due({ occurrenceId: 'occ-later', plannedAt: iso(later), expiresAt: iso(later + 59 * 60_000), lateRingUntil: iso(later + 9 * 60_000) }) });
    fireEvent.click(await screen.findByRole('button', { name: '웹 브라우저 이름 바꾸기' }));
    const named = await screen.findByRole('dialog', { name: '기기 이름 바꾸기' });
    const input = within(named).getByRole('textbox', { name: '기기 이름' });
    fireEvent.change(input, { target: { value: '회사 노트북' } });
    await waitFor(() => expect(document.activeElement).toBe(input));
    expect(screen.queryByRole('alertdialog')).toBeNull();
    t.setItem(() => due());
    await serverChanged(t);
    const dlg = await ringScreen();
    expect(named.isConnected).toBe(true); // not closed
    await waitFor(() => expect(named.closest('[inert]')).toBeTruthy());
    await waitFor(() => expect(document.activeElement).toBe(within(dlg).getByRole('heading', { level: 1, name: '출근' })));
    fireEvent.keyDown(document.activeElement!, { key: 'Escape' }); // neither the ring nor the dialog under it closes
    expect(screen.getByRole('alertdialog', { name: '출근' })).toBeTruthy();
    await act(async () => { fireEvent.click(stop(dlg)); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(screen.getByRole('dialog', { name: '기기 이름 바꾸기' })).toBe(named);
    expect(named.closest('[inert]')).toBeNull();
    await waitFor(() => expect(document.activeElement).toBe(input));
    expect((input as HTMLInputElement).value).toBe('회사 노트북');
  });

  it('the phone dismissed (server state): the screen closes and says why', async () => {
    const t = setup();
    await ringScreen();
    t.setItem(() => due({ ownState: 'DISMISSED' }));
    await serverChanged(t);
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(await screen.findByText(T('wr.stoppedPhone'))).toBeTruthy();
  });

  it('two at once: one at a time, 이어서 on top (said politely)', async () => {
    let more: Record<string, unknown>[] = [];
    const t = setup({ more: () => more });
    const dlg = await ringScreen();
    const live = dlg.querySelector('[aria-live="polite"]')!;
    more = [due({ occurrenceId: 'occ-2', alarmId: 'a2222222-2222-4222-8222-222222222222', title: '약', plannedAt: iso(Date.now() - 10_000) })];
    await serverChanged(t);
    const plate = await within(dlg).findByText(/^이어서 .*약$/, { selector: '.ring-plate' });
    await waitFor(() => expect(live.textContent).toBe(plate.textContent));
  });

  it('with sound on: plays and notifies once per round; the locked page gets “소리 켜기”; both stop on dismiss', async () => {
    const t = setup({ env: testEnv({ output: true }) });
    const dlg = await ringScreen();
    expect(within(dlg).getByRole('button', { name: T('wr.soundOn') })).toBeTruthy(); // the page's audio waits for a click
    await act(async () => { fireEvent.click(within(dlg).getByRole('button', { name: T('wr.soundOn') })); });
    await waitFor(() => expect(t.audio.ringing).toBe(true));
    await waitFor(() => expect(within(dlg).queryByRole('button', { name: T('wr.soundOn') })).toBeNull());
    expect(t.notes).toEqual([expect.objectContaining({ title: '출근', tag: `${OCC}#0`, requireInteraction: true, closed: false })]);
    await act(async () => { fireEvent.click(stop(dlg)); });
    await waitFor(() => expect(t.audio.ringing).toBe(false));
    expect(t.notes[0].closed).toBe(true);
  });
});
