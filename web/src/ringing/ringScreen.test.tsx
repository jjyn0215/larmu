// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { translate } from '../i18n/strings';
import { backend, group, GROUP_ID, PHONE, renderApp, USER_ID } from '../test/backend';
import '../test/dom';
import { clearRingPrefs, setRingHere } from '../schedules/ringPrefs';
import { installNotification, ME, testEnv } from '../test/ringing';
import { memoryRoundStore } from './roundStore';
import { setRingOn } from './settings';

const T = (key: Parameters<typeof translate>[1], params?: Parameters<typeof translate>[2]) => translate('ko', key, params);
const OCC = 'occ-1';
const ALARM_ID = 'a1111111-1111-4111-8111-111111111111';
const iso = (ms: number) => new Date(ms).toISOString();

/** A ring-plan item due now (in its late window), as the server sends it. */
function due(extra: Record<string, unknown> = {}) {
  const now = Date.now();
  return {
    occurrenceId: OCC, alarmId: ALARM_ID, scheduleVersion: '1', plannedAt: iso(now - 30_000), expiresAt: iso(now + 59 * 60_000), lateRingUntil: iso(now + 9 * 60_000),
    title: '출근', scope: 'PERSONAL', localLabel: '07:00', ownState: 'NONE', snoozeCount: 0, remoteSnoozeCount: 0, memberRevision: '4', snoozeMinutes: 10,
    dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES', ...extra,
  };
}

/** Ringing on in this browser, one item due now; [item] may change (the server's state), [acted] records SELF actions. */
function setup(o: { item?: () => Record<string, unknown>; env?: ReturnType<typeof testEnv>; phoneApplied?: boolean; groups?: unknown[];
  /** `/ring-plan` gets no answer after the first “내 기기 모두” was accepted. */
  readFailsAfterAct?: boolean;
  /** The server's clock is this far ahead of the PC's (ms). */
  serverAhead?: number;
  /** More items of the plan (another alarm). */
  more?: () => Record<string, unknown>[] } = {}) {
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
        if (o.readFailsAfterAct && acted.length) return 'offline';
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
  window.history.replaceState(null, '', '/groups');
  renderApp({ fetcher: b.fetcher, ringingEnv: t.env });
  return { ...t, ...b, acted, setItem: (next: () => Record<string, unknown>) => { item = next; } };
}
const ringScreen = () => screen.findByRole('alertdialog', { name: /^출근/ });
/** 끄기 and N분 뒤 다시 (the app's D words), and the scope line's choice. */
const stop = (dlg: HTMLElement) => within(dlg).getByRole('button', { name: T('app.ring.stop') });
const again = (dlg: HTMLElement, min = 10) => within(dlg).getByRole('button', { name: T('app.ring.again', { min }) });
const allMine = (dlg: HTMLElement) => fireEvent.click(within(dlg).getByRole('radio', { name: T('web.wr.scopeAll') }));
/** The server changed (an SSE event): the leader reads the plan again. */
const serverChanged = (t: ReturnType<typeof setup>) => act(async () => { t.calls.handlers.at(-1)!.onEnvelope(); await new Promise((r) => setTimeout(r, 1_100)); });

describe('W9 ring screen (sound and notifications off by default)', () => {
  beforeEach(() => { Object.defineProperty(navigator, 'locks', { value: {}, configurable: true }); });
  afterEach(() => { delete (globalThis as { Notification?: unknown }).Notification; localStorage.clear(); clearRingPrefs(USER_ID); });

  it('a due round opens an alertdialog only its buttons end: title focused, Esc ignored, scope on each button; no sound or notification', async () => {
    const t = setup();
    const dlg = await ringScreen();
    await waitFor(() => expect(document.activeElement).toBe(within(dlg).getByRole('heading')));
    fireEvent.keyDown(document.activeElement!, { key: 'Escape' });
    expect(screen.getByRole('alertdialog', { name: /^출근/ })).toBeTruthy();
    expect(again(dlg)).toBeTruthy();
    expect(stop(dlg)).toBeTruthy();
    // Where it acts, in one line: this browser by default (PRD 4: the web's default scope).
    const scope = within(dlg).getByRole('radiogroup', { name: T('web.wr.scope') });
    expect(within(scope).getByRole('radio', { name: T('wr.scopeHere') }).getAttribute('aria-checked')).toBe('true');

    expect(within(dlg).getByRole('heading').textContent).not.toContain(T('wr.assist')); // no badges on top (copy-diet §2)
    expect(dlg.querySelector('.badge')).toBeNull();
    // web-simple: the time, the name, the buttons with their scopes — no sentences (the phone, when it stops, the scopes' fine print).
    expect(dlg.textContent).not.toContain(T('wr.phoneMaybe'));
    expect(dlg.getAttribute('aria-describedby')).toBeNull();
    expect(dlg.textContent).not.toContain(T('app.ring.left', { n: 3 })); // the count shows once one is used
    expect(dlg.textContent).not.toContain(T('wr.autoStopIn', { n: 10 }));
    expect(dlg.querySelector('details')).toBeNull();
    // PRD 11 (웹 보조 울림 과신): a backup alarm, in the status bar's words — one small line, last.
    const backup = dlg.querySelector('.wr-backup')!;
    expect(backup.textContent).toBe(T('web.top.on'));
    expect([...dlg.querySelectorAll('p')].at(-1)).toBe(backup);
    expect(t.audio.ringing).toBe(false);
    expect(t.notes).toEqual([]);
  });

  it('[web-check bug 1] the big line is the planned time alone, the date under it — never the server’s whole label', async () => {
    const planned = Date.parse('2026-12-03T07:53:00Z'); // 16:53 in Seoul
    setup({ item: () => due({ localLabel: '2026. 12. 3. (목) 16:53', plannedAt: iso(planned) }) });
    const dlg = await ringScreen();
    expect(dlg.querySelector('.wr-time')!.textContent).toBe('16:53');
    expect(dlg.querySelector('.wr-date')!.textContent).toBe('12월 3일 목요일');
    expect(dlg.textContent).not.toContain('2026. 12. 3.');
    expect(within(dlg).getByRole('heading').textContent).toContain('출근');
  });

  it('N분 뒤 다시 starts at the alarm’s length; −/+ step through 1–30 for this snooze only, the server told that length', async () => {
    const t = setup();
    const dlg = await ringScreen();
    fireEvent.click(within(dlg).getByRole('button', { name: T('app.ring.longer') }));
    expect(again(dlg, 15)).toBeTruthy();
    for (let i = 0; i < 4; i++) fireEvent.click(within(dlg).getByRole('button', { name: T('app.ring.shorter') }));
    expect(again(dlg, 3)).toBeTruthy();
    allMine(dlg);
    await act(async () => { fireEvent.click(again(dlg, 3)); });
    await waitFor(() => expect(t.acted).toHaveLength(1));
    const body = t.acted[0].body as { clientActionAt: string; snoozeUntil: string };
    expect(Date.parse(body.snoozeUntil) - Date.parse(body.clientActionAt)).toBe(3 * 60_000);
  });

  it('only lengths that end before the occurrence closes are offered; none left: 더 미룰 수 없어요', async () => {
    setup({ item: () => due({ expiresAt: iso(Date.now() + 4 * 60_000) }) });
    let dlg = await ringScreen();
    expect(again(dlg, 3), 'the alarm’s 10 does not fit: the longest below it').toBeTruthy();
    expect((within(dlg).getByRole('button', { name: T('app.ring.longer') }) as HTMLButtonElement).disabled).toBe(true);
    cleanup();
    setup({ item: () => due({ expiresAt: iso(Date.now() + 30_000) }) });
    dlg = await ringScreen();
    expect(within(dlg).queryByRole('button', { name: /뒤 다시/ })).toBeNull();
    expect(dlg.textContent).toContain(T('app.ring.noMore'));
  });

  it('[Codex M4] the lengths that fit are counted on the server’s clock, not this PC’s', async () => {
    // The PC is 6 minutes behind: on its clock 14 minutes are left, on the server's 8 — the alarm's 10 does not fit there.
    setup({ serverAhead: 6 * 60_000, item: () => due({ expiresAt: iso(Date.now() + 14 * 60_000) }) });
    const dlg = await ringScreen();
    expect(again(dlg, 5)).toBeTruthy();
    expect((within(dlg).getByRole('button', { name: T('app.ring.longer') }) as HTMLButtonElement).disabled).toBe(true);
  });

  it('[Codex M4] the leader checks the length again when it carries a snooze here out: a shorter one, said; none: 더 미룰 수 없어요', async () => {
    let t = setup({ item: () => due({ expiresAt: iso(Date.now() + 12 * 60_000) }) });
    await ringScreen();
    let ch = t.channels[0];
    // Another tab's screen, a few seconds old, asks for 30: on the server's time now only 10 ends before the close.
    await act(async () => {
      ch.onmessage?.({ data: { type: 'ask', id: 'q1', command: { kind: 'snoozeHere', occurrenceId: OCC, cycle: 0, minutes: 30 } } } as MessageEvent);
      await new Promise((r) => setTimeout(r, 0));
    });
    await waitFor(() => expect(ch.sent).toContainEqual({ type: 'answer', id: 'q1', outcome: { ok: true, minutes: 10 } }));
    cleanup();
    localStorage.clear();
    t = setup({ item: () => due({ expiresAt: iso(Date.now() + 50_000) }) });
    await ringScreen();
    ch = t.channels[0];
    await act(async () => {
      ch.onmessage?.({ data: { type: 'ask', id: 'q2', command: { kind: 'snoozeHere', occurrenceId: OCC, cycle: 0, minutes: 1 } } } as MessageEvent);
      await new Promise((r) => setTimeout(r, 0));
    });
    await waitFor(() => expect(ch.sent).toContainEqual({ type: 'answer', id: 'q2', outcome: { ok: false, reason: 'closes' } }));
    expect(screen.getByRole('alertdialog', { name: /^출근/ }), 'still ringing: nothing was snoozed').toBeTruthy();
  });

  it('[Codex L6] the minutes −/+ chose and a new 이어서 line are said politely', async () => {
    let more: Record<string, unknown>[] = [];
    const t = setup({ more: () => more });
    const dlg = await ringScreen();
    const live = dlg.querySelector('[aria-live="polite"]')!;
    expect(live.textContent).toBe('');
    fireEvent.click(within(dlg).getByRole('button', { name: T('app.ring.longer') }));
    expect(live.textContent).toBe(T('app.ring.again', { min: 15 }));
    fireEvent.click(within(dlg).getByRole('button', { name: T('app.ring.shorter') }));
    expect(live.textContent).toBe(T('app.ring.again', { min: 10 }));
    more = [due({ occurrenceId: 'occ-2', alarmId: 'a2222222-2222-4222-8222-222222222222', title: '약', plannedAt: iso(Date.now() - 10_000) })];
    await serverChanged(t);
    await waitFor(() => expect(dlg.querySelector('.wr-next')?.textContent).toContain('약'));
    expect(live.textContent).toBe(dlg.querySelector('.wr-next')!.textContent);
  });

  it('a group alarm shows its group under the name; nothing is held (the web never sends to the group)', async () => {
    const t = setup({ item: () => due({ scope: 'GROUP', groupId: GROUP_ID }), groups: [group('MEMBER', '산악회')] });
    const dlg = await ringScreen();
    await waitFor(() => expect(dlg.querySelector('.wr-group')?.textContent).toBe('산악회'));
    await act(async () => { fireEvent.click(stop(dlg)); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(t.acted).toEqual([]);
    expect(document.body.textContent).not.toContain(T('app.ring.justMeStop'));
  });

  it('“휴대폰은 따로 울려요” after dismissing here, only when an Android device has the alarm applied (the toast, web-simple)', async () => {
    setup({ phoneApplied: true });
    const dlg = await ringScreen();
    await act(async () => { fireEvent.click(stop(dlg)); });
    expect(await screen.findByText(T('web.wr.dismissedHere'))).toBeTruthy();
  });

  it('dismiss — this browser only: nothing sent, the screen closes and the round does not ring again here', async () => {
    const t = setup();
    const dlg = await ringScreen();
    await act(async () => { fireEvent.click(stop(dlg)); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(await screen.findByText(T('web.wr.dismissedHereMaybe'))).toBeTruthy();
    expect(t.acted).toEqual([]);
    await serverChanged(t); // the same item again: still dismissed here
    expect(screen.queryByRole('alertdialog')).toBeNull();
  });

  it('snooze — this browser only: the band counts down to the next round; “스누즈 끝내기” ends it here', async () => {
    const t = setup();
    const dlg = await ringScreen();
    await act(async () => { fireEvent.click(again(dlg)); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(await screen.findByText(T('wr.snoozedHere', { min: 10 }))).toBeTruthy();
    const band = (await screen.findByText(/에 다시 울려요$/)).closest('[role="status"]') as HTMLElement;
    expect(band.textContent).not.toContain(T('wr.snzByHere').trim()); // web-simple: the toast said it; the band is when
    expect(t.acted).toEqual([]);
    await act(async () => { fireEvent.click(within(band).getByRole('button', { name: T('wr.endSnooze') })); });
    await waitFor(() => expect(screen.queryByText(/에 다시 울려요/)).toBeNull());
  });

  it('“내 기기 모두 해제”: SELF on the server with its action ID; the plan then says dismissed and the screen closes (not “the phone”)', async () => {
    const t = setup();
    const dlg = await ringScreen();
    allMine(dlg);
    await act(async () => { fireEvent.click(stop(dlg)); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(t.acted).toHaveLength(1);
    expect(t.acted[0].path).toBe(`/occurrences/${OCC}/actions`);
    expect(t.acted[0].body).toMatchObject({ type: 'DISMISS', requestedScope: 'SELF_DEVICES', baseMemberRevision: '4' });
    expect(t.acted[0].body.actionId).toEqual(expect.any(String));
    expect(await screen.findByText(T('web.wr.dismissedAllDevices'))).toBeTruthy();
    expect(screen.queryByText(T('wr.stoppedPhone'))).toBeNull();
  });

  it('“내 기기 모두 스누즈”: the band says it was all my devices (sent from here), not the phone', async () => {
    const t = setup();
    const dlg = await ringScreen();
    allMine(dlg);
    await act(async () => { fireEvent.click(again(dlg)); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(t.acted[0].body).toMatchObject({ type: 'SNOOZE', requestedScope: 'SELF_DEVICES' });
    const band = (await screen.findByText(/에 다시 울려요$/)).closest('[role="status"]') as HTMLElement;
    expect(band.textContent).not.toContain(T('wr.snzByPhone').trim());
    expect(await screen.findByText(T('wr.snoozedAll', { min: 10 }))).toBeTruthy(); // said once, by the toast
  });

  it('offline: “내 기기 모두” is not sent; “이 브라우저만” still works', async () => {
    const t = setup();
    const dlg = await ringScreen();
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    try {
      act(() => { window.dispatchEvent(new Event('offline')); });
      allMine(dlg);
      fireEvent.click(again(dlg));
      expect(await screen.findByText(T('web.wr.needOnline'))).toBeTruthy();
      expect(t.acted).toEqual([]);
    } finally {
      Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
    }
  });

  it('the phone dismissed (server state): the screen closes and says why', async () => {
    const t = setup();
    await ringScreen();
    t.setItem(() => due({ ownState: 'DISMISSED' }));
    await serverChanged(t);
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(await screen.findByText(T('wr.stoppedPhone'))).toBeTruthy();
  });

  it('a group snooze in force: the screen closes, says so, and the band says the group snoozed it', async () => {
    const t = setup();
    await ringScreen();
    t.setItem(() => due({ remoteStopped: { type: 'SNOOZE', until: iso(Date.now() + 5 * 60_000) } }));
    await serverChanged(t);
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(await screen.findByText(T('wr.snoozedGroup'))).toBeTruthy();
    const band = (await screen.findByText(/에 다시 울려요/)).closest('[role="status"]') as HTMLElement;
    expect(band.textContent).not.toContain(T('wr.snzByGroup').trim()); // the toast above said it
  });

  it('with sound and notifications on (after W11): the leader plays and notifies once per round (tag, requireInteraction); both stop on dismiss', async () => {
    const t = setup({ env: testEnv({ output: true }) });
    const dlg = await ringScreen();
    await act(async () => { await t.audio.unlock(); });
    expect(t.audio.ringing).toBe(true);
    expect(t.notes).toEqual([expect.objectContaining({ title: '출근', tag: `${OCC}#0`, body: T('web.wn.ringBody', { time: '07:00' }), requireInteraction: true, closed: false })]);
    await act(async () => { fireEvent.click(stop(dlg)); });
    await waitFor(() => expect(t.audio.ringing).toBe(false));
    expect(t.notes[0].closed).toBe(true);
  });

  it('the sound band goes on the first click, not the press: what the press was on stays put until the click lands', async () => {
    const later = Date.now() + 3_600_000;
    const t = setup({ env: testEnv({ output: true }), item: () => due({ plannedAt: iso(later), lateRingUntil: iso(later + 9 * 60_000), expiresAt: iso(later + 59 * 60_000) }) });
    const band = await screen.findByText(T('wr.soundLockedB').trim());
    fireEvent.pointerDown(document.body);
    fireEvent.mouseDown(document.body);
    await act(async () => { await Promise.resolve(); });
    expect(t.audio.state()).toBe('locked');
    expect(band.isConnected).toBe(true);
    await act(async () => { fireEvent.click(document.body); });
    await waitFor(() => expect(screen.queryByText(T('wr.soundLockedB').trim())).toBeNull());
    expect(t.audio.state()).toBe('ok');
  });

  it('the ringing alarm turned off in this browser (peek row, another tab): the screen closes and the sound stops at once', async () => {
    const t = setup({ env: testEnv({ output: true }) });
    await ringScreen();
    await act(async () => { await t.audio.unlock(); });
    expect(t.audio.ringing).toBe(true);
    act(() => { setRingHere(USER_ID, ALARM_ID, false); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(t.audio.ringing).toBe(false);
    expect(t.notes[0].closed).toBe(true);
  });

  const later = () => due({ plannedAt: iso(Date.now() + 3_600_000), lateRingUntil: iso(Date.now() + 4_200_000), expiresAt: iso(Date.now() + 7_200_000) });
  const hide = (state: 'hidden' | 'visible') => act(() => {
    Object.defineProperty(document, 'visibilityState', { value: state, configurable: true });
    document.dispatchEvent(new Event('visibilitychange'));
  });

  it('[W12] the first time a ringing tab goes to the background, on return it says once what stops it', async () => {
    const t = setup({ item: later });
    await waitFor(() => expect(t.seen.some((r) => r.path === '/ring-plan')).toBe(true)); // the runtime is up and ringing here
    try {
      hide('hidden');
      expect(screen.queryByText(T('web.ring.hiddenHint'))).toBeNull(); // not while nobody looks
      hide('visible');
      const first = await screen.findByText(T('web.ring.hiddenHint'));
      expect(localStorage.getItem('larmu.ring.hiddenHint')).toBe('1');
      hide('hidden');
      hide('visible');
      expect(screen.getByText(T('web.ring.hiddenHint'))).toBe(first); // the same toast, not shown again
    } finally {
      Object.defineProperty(document, 'visibilityState', { value: 'visible', configurable: true });
    }
  });

  it('[W12] a tab that does not ring here (turned off) says nothing when it goes to the background', async () => {
    const t = setup({ item: later });
    await waitFor(() => expect(t.seen.some((r) => r.path === '/ring-plan')).toBe(true)); // the runtime is up and ringing here
    act(() => { setRingOn(USER_ID, null); });
    try {
      hide('hidden');
      hide('visible');
      await act(async () => { await new Promise((r) => setTimeout(r, 50)); });
      expect(screen.queryByText(T('web.ring.hiddenHint'))).toBeNull();
      expect(localStorage.getItem('larmu.ring.hiddenHint')).toBeNull();
    } finally {
      Object.defineProperty(document, 'visibilityState', { value: 'visible', configurable: true });
    }
  });

  it('[review S2] the tab closes (pagehide): its notification closes and the sound stops', async () => {
    const t = setup({ env: testEnv({ output: true }) });
    await ringScreen();
    await act(async () => { await t.audio.unlock(); });
    expect(t.notes).toHaveLength(1);
    act(() => { window.dispatchEvent(new Event('pagehide')); });
    expect(t.notes[0].closed).toBe(true);
    expect(t.audio.ringing).toBe(false);
  });

  it('[review L3] “내 기기 모두 해제” accepted: the round stops at once, even if reading the plan again fails', async () => {
    const t = setup({ env: testEnv({ output: true }), readFailsAfterAct: true });
    const dlg = await ringScreen();
    await act(async () => { await t.audio.unlock(); });
    allMine(dlg);
    await act(async () => { fireEvent.click(stop(dlg)); });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(t.audio.ringing).toBe(false);
    expect(t.notes[0].closed).toBe(true);
  });

  it('a frozen page goes silent at once; woken, it sounds again only if it still leads', async () => {
    const t = setup({ env: testEnv({ output: true }) });
    await ringScreen();
    act(() => { document.dispatchEvent(new Event('freeze')); });
    expect(t.audio.suspended).toBe(true);
    await act(async () => { document.dispatchEvent(new Event('resume')); await new Promise((r) => setTimeout(r, 0)); });
    expect(t.audio.suspended).toBe(false);
    act(() => { document.dispatchEvent(new Event('freeze')); });
    t.calls.lockTaken(); // another tab took over while this one was frozen: the lock and a larger epoch
    await t.stores[0].acquireEpoch();
    await act(async () => { document.dispatchEvent(new Event('resume')); await new Promise((r) => setTimeout(r, 0)); });
    expect(t.audio.suspended).toBe(true);
    expect(t.audio.ringing).toBe(false);
  });
});

describe('W9 across tabs (W11 channel)', () => {
  beforeEach(() => { Object.defineProperty(navigator, 'locks', { value: {}, configurable: true }); });
  afterEach(() => { delete (globalThis as { Notification?: unknown }).Notification; localStorage.clear(); clearRingPrefs(USER_ID); });

  it('a tab that follows shows the leader’s view; its press goes to the leader and the answer comes back', async () => {
    const env = testEnv({ lockElsewhere: true, output: true });
    setup({ env });
    await waitFor(() => expect(env.channels).toHaveLength(1));
    const ch = env.channels[0];
    expect(ch.sent).toContainEqual({ type: 'hello' });
    const now = Date.now();
    const round = { occurrenceId: OCC, alarmId: ALARM_ID, cycle: 0, item: due(), startedAt: now, endsAt: now + 600_000, lateMinutes: 0, resumed: false, snoozesLeft: 3 };
    act(() => { ch.onmessage?.({ data: { type: 'view', epoch: 1, view: { ringing: [round], snoozed: [], missed: [] } } } as MessageEvent); });
    const dlg = await ringScreen();
    expect(env.audio.ringing).toBe(false); // a tab that follows never plays
    expect(env.notes).toEqual([]);
    fireEvent.click(stop(dlg));
    const ask = await waitFor(() => { const m = ch.sent.find((x) => (x as { type: string }).type === 'ask') as { id: string; command: unknown }; expect(m).toBeTruthy(); return m; });
    expect(ask.command).toEqual({ kind: 'dismissHere', occurrenceId: OCC, cycle: 0 });
    await act(async () => {
      ch.onmessage?.({ data: { type: 'answer', id: ask.id, outcome: { ok: true } } } as MessageEvent);
      ch.onmessage?.({ data: { type: 'view', epoch: 1, view: { ringing: [], snoozed: [], missed: [] } } } as MessageEvent);
    });
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    expect(await screen.findByText(T('web.wr.dismissedHereMaybe'))).toBeTruthy();
  });

  it('[review L2] a following tab waits past 10 s once the leader took the press (its server request may be slow)', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      const env = testEnv({ lockElsewhere: true });
      setup({ env });
      await waitFor(() => expect(env.channels).toHaveLength(1));
      const ch = env.channels[0];
      const now = Date.now();
      const round = { occurrenceId: OCC, alarmId: ALARM_ID, cycle: 0, item: due(), startedAt: now, endsAt: now + 600_000, lateMinutes: 0, resumed: false, snoozesLeft: 3 };
      act(() => { ch.onmessage?.({ data: { type: 'view', epoch: 1, view: { ringing: [round], snoozed: [], missed: [] } } } as MessageEvent); });
      const dlg = await ringScreen();
      allMine(dlg);
      fireEvent.click(stop(dlg));
      const ask = await waitFor(() => { const m = ch.sent.find((x) => (x as { type: string }).type === 'ask') as { id: string }; expect(m).toBeTruthy(); return m; });
      act(() => { ch.onmessage?.({ data: { type: 'ack', id: ask.id } } as MessageEvent); });
      await act(async () => { await vi.advanceTimersByTimeAsync(15_000); });
      expect(screen.queryByText(T('web.ring.noLeader'))).toBeNull();
      act(() => { ch.onmessage?.({ data: { type: 'answer', id: ask.id, outcome: { ok: true } } } as MessageEvent); });
      expect(await screen.findByText(T('web.wr.dismissedAllDevices'))).toBeTruthy();
    } finally {
      vi.useRealTimers();
    }
  });

  it('the leader carries out another tab’s press and answers it; a tab that says hello gets the view', async () => {
    const t = setup();
    await ringScreen();
    const ch = t.channels[0];
    const before = ch.sent.length;
    act(() => { ch.onmessage?.({ data: { type: 'hello' } } as MessageEvent); });
    expect(ch.sent.slice(before)).toEqual([expect.objectContaining({ type: 'view', view: expect.objectContaining({ ringing: [expect.objectContaining({ occurrenceId: OCC })] }) })]);
    await act(async () => {
      ch.onmessage?.({ data: { type: 'ask', id: 'q1', command: { kind: 'snoozeHere', occurrenceId: OCC, cycle: 0 } } } as MessageEvent);
      await new Promise((r) => setTimeout(r, 0));
    });
    await waitFor(() => expect(ch.sent).toContainEqual({ type: 'answer', id: 'q1', outcome: { ok: true, minutes: 10 } }));
    // The press was taken first (review L2): an ack before the answer.
    const ackAt = ch.sent.findIndex((m) => (m as { type: string; id?: string }).type === 'ack' && (m as { id: string }).id === 'q1');
    expect(ackAt).toBeGreaterThanOrEqual(0);
    expect(ackAt).toBeLessThan(ch.sent.findIndex((m) => (m as { type: string; id?: string }).type === 'answer' && (m as { id: string }).id === 'q1'));
    await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
    // The same press again (the round moved on): nothing happens, the answer says so.
    await act(async () => { ch.onmessage?.({ data: { type: 'ask', id: 'q2', command: { kind: 'snoozeHere', occurrenceId: OCC, cycle: 0 } } } as MessageEvent); });
    await waitFor(() => expect(ch.sent).toContainEqual({ type: 'answer', id: 'q2', outcome: { ok: false, reason: 'gone' } }));
  });
});

describe('W10 late and missed alarms', () => {
  beforeEach(() => { Object.defineProperty(navigator, 'locks', { value: {}, configurable: true }); });
  afterEach(() => { delete (globalThis as { Notification?: unknown }).Notification; localStorage.clear(); clearRingPrefs(USER_ID); });
  const at = (minutesAgo: number) => {
    const t0 = Date.now() - minutesAgo * 60_000;
    return { plannedAt: iso(t0), lateRingUntil: iso(t0 + 10 * 60_000), expiresAt: iso(t0 + 60 * 60_000) };
  };

  it('back inside the late window (+10 min): rings once and says how late, without naming a cause', async () => {
    setup({ item: () => due(at(3.5)) }); // 3.5 minutes: not on a minute boundary (the clock correction moves it by ms)
    const dlg = await ringScreen();
    expect(dlg.textContent).toContain(T('web.wr.lateShort', { n: 3 }));
  });

  it('past the late window but before it expires (+60 min): no ring — a band and one notification without sound; “확인” hides it', async () => {
    const t = setup({ item: () => due(at(20)), env: testEnv({ output: true }) });
    // Web v2 step 6: one band, “이 브라우저에서 놓친 알람 1개”; which and why behind “보기”.
    const band = (await screen.findByText(T('web.missed.title', { n: 1 }))).closest('[role="status"]') as HTMLElement;
    fireEvent.click(within(band).getByRole('button', { name: T('web.missed.show') }));
    expect(band.textContent).toContain('07:00 출근');
    expect(band.textContent).not.toContain(T('wr.missed')); // web-simple: which and when, no explanation
    expect(screen.queryByRole('alertdialog')).toBeNull();
    expect(t.audio.ringing).toBe(false);
    expect(t.notes).toEqual([expect.objectContaining({ title: '출근', tag: `${OCC}#missed`, body: T('web.wn.missedBody', { time: '07:00' }) })]);
    expect(t.notes[0].requireInteraction).toBeUndefined();
    await act(async () => { fireEvent.click(within(band).getByRole('button', { name: T('web.missed.close') })); });
    await waitFor(() => expect(screen.queryByText(T('web.missed.title', { n: 1 }))).toBeNull());
    await serverChanged(t); // read again: still acknowledged
    expect(screen.queryByText(T('web.missed.title', { n: 1 }))).toBeNull();
  });

  it('[Codex fix2 H1] the missed band shows at once above the others, a required band (PRD 11), never folded; the backup alarm line stays', async () => {
    setup({ item: () => due(at(20)) });
    const title = await screen.findByText(T('web.missed.title', { n: 1 }));
    const ringLine = screen.getByRole('note', { name: T('web.top.ringLabel') });
    expect(ringLine.textContent).toBe(T('web.top.on'));
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    try {
      act(() => { window.dispatchEvent(new Event('offline')); });
      await screen.findByText(T('web.conn.offlineB'));
      // Missed first and open; offline is the first of the bands that may fold, so it shows too and nothing is folded.
      const slots = () => Array.from(document.querySelectorAll<HTMLElement>('.band-slot:not([hidden])')).map((el) => el.textContent ?? '');
      expect(slots()).toHaveLength(2);
      expect(slots()[0]).toContain(T('web.missed.title', { n: 1 }));
      expect(slots()[1]).toContain(T('web.conn.offlineB'));
      expect(screen.queryByRole('button', { name: T('web.bands.more', { n: 1 }) })).toBeNull();
      expect(title.checkVisibility?.() ?? true).toBe(true);
      expect(screen.getByRole('note', { name: T('web.top.ringLabel') })).toBe(ringLine); // a status line, not a band: still there
    } finally {
      Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
      act(() => { window.dispatchEvent(new Event('online')); });
    }
  });

  it('[review L5] the missed alarm\'s notification is shown once — not again after a reload', async () => {
    const store = memoryRoundStore();
    const env = testEnv({ output: true, store });
    const t = setup({ item: () => due(at(20)), env });
    await screen.findByText(T('web.missed.title', { n: 1 }));
    await waitFor(() => expect(t.notes).toHaveLength(1));
    await waitFor(async () => expect([...(await store.all()).values()][0].missedNotified).toBe(true));
    cleanup(); // reloaded: the same browser (store), a new page
    renderApp({ fetcher: t.fetcher, ringingEnv: env.env });
    await screen.findByText(T('web.missed.title', { n: 1 }));
    await act(async () => { await new Promise((r) => setTimeout(r, 50)); });
    expect(t.notes).toHaveLength(1);
  });

  it('dismissed on the phone before this browser could ring: not a missed alarm here', async () => {
    const t = setup({ item: () => due({ ...at(20), ownState: 'DISMISSED' }) });
    await waitFor(() => expect(t.seen.some((r) => r.path === '/ring-plan')).toBe(true));
    await act(async () => { await new Promise((r) => setTimeout(r, 50)); });
    expect(screen.queryByText(T('wr.missed'))).toBeNull();
  });
});
