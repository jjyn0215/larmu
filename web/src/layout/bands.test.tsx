// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { StrictMode } from 'react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { translate } from '../i18n/strings';
import { navigate } from '../router/router';
import { clearRingPrefs } from '../schedules/ringPrefs';
import { backend, renderApp, USER_ID } from '../test/backend';
import { renderUi } from '../test/dom';
import { installNotification, ME, testEnv } from '../test/ringing';
import { BANDS, Band, BandsProvider, BandStack, isRequired, stackBands, type BandKind } from './Bands';

/*
 * The bands above the page (web polish 2026-12-03): the required ones (필수 안내 — what the PRD asks to be seen when it is
 * there) are open whatever else is there; the user's “one band at a time” is for the others (보조 안내), the rest of which fold
 * behind “{n}개 더 보기”. One table says which is which (Bands.tsx BANDS); these tests go over every combination of it.
 */

const T = (key: Parameters<typeof translate>[1], params?: Parameters<typeof translate>[2]) => translate('ko', key, params);
const KINDS: BandKind[] = BANDS.map((b) => b.kind);
const REQUIRED = KINDS.filter(isRequired);
const OTHERS = KINDS.filter((k) => !isRequired(k));
/** Every combination of the bands, each in the table's order (2^8 = 256, the empty one included). */
const COMBOS: BandKind[][] = Array.from({ length: 1 << KINDS.length }, (_, mask) => KINDS.filter((_, i) => mask & (1 << i)));
/** Shown: nothing around it is hidden (a folded band's slot is). */
const visible = (el: Element) => el.closest('[hidden]') === null;
const band = (text: string) => <div className="note glass wband" role="status"><b>{text}</b></div>;
const shown = () => Array.from(document.querySelectorAll<HTMLElement>('.band-slot:not([hidden])')).map((s) => s.textContent);

describe('the table (Bands.tsx BANDS): which bands the PRD asks to be seen at once', () => {
  it('required: missed alarms (PRD 11), blocked notifications (PRD 4 Web banner), a sign-in that signed another browser out (FR-031) — first, each with the PRD’s words', () => {
    expect(REQUIRED).toEqual(['missed', 'ringDenied', 'replaced']);
    expect(OTHERS).toEqual(['access', 'offline', 'unreachable', 'soundLocked', 'snoozed']);
    const words = Object.fromEntries(BANDS.flatMap((b) => ('required' in b ? [[b.kind, b.required]] : [])));
    expect(words.missed).toContain('놓친 알람 즉시 표시');
    expect(words.ringDenied).toContain('알림 차단');
    expect(words.replaced).toContain('replaced[]');
    expect(KINDS.slice(0, REQUIRED.length)).toEqual(REQUIRED); // the required ones stack first
    expect(new Set(KINDS).size).toBe(KINDS.length);
  });

  it('every combination: each required band open; of the others the first open, the rest folded until “더 보기”; table order whatever the arrival', () => {
    for (const kinds of COMBOS) {
      // Arriving in the reverse of the table's order: where a band stacks is the table's doing, not its owner's timing.
      const entries = kinds.map((kind, i) => ({ kind, at: kinds.length - i }));
      const others = kinds.filter((k) => !isRequired(k));
      const folded = stackBands(entries, false);
      expect(folded.bands.map((b) => b.entry.kind)).toEqual(kinds);
      expect(folded.bands.filter((b) => b.shown).map((b) => b.entry.kind), kinds.join()).toEqual([...kinds.filter(isRequired), ...others.slice(0, 1)]);
      expect(folded.folded, kinds.join()).toBe(Math.max(0, others.length - 1));
      const opened = stackBands(entries, true);
      expect(opened.bands.every((b) => b.shown), kinds.join()).toBe(true);
      expect(opened.folded).toBe(folded.folded);
    }
  });

  it('several of one kind (a snooze per round) stack by arrival and fold like the others', () => {
    const { bands, folded } = stackBands([{ kind: 'snoozed', at: 1 }, { kind: 'missed', at: 3 }, { kind: 'snoozed', at: 0 }, { kind: 'offline', at: 2 }], false);
    expect(bands.map((b) => [b.entry.kind, b.entry.at, b.shown])).toEqual([['missed', 3, true], ['offline', 2, true], ['snoozed', 0, false], ['snoozed', 1, false]]);
    expect(folded).toBe(2);
  });
});

describe('the stack on the page: one at a time for the others, the required ones always', () => {
  it('the others: the first shows; the rest fold behind “{n}개 더 보기”; gone when none is there', async () => {
    const { rerender } = renderUi(
      <BandsProvider>
        <BandStack />
        <Band kind="snoozed">{band('snoozed')}</Band>
        <Band kind="soundLocked">{band('soundLocked')}</Band>
        <Band kind="offline">{band('offline')}</Band>
      </BandsProvider>,
    );
    await waitFor(() => expect(shown()).toEqual(['offline']));
    const more = screen.getByRole('button', { name: '2개 더 보기' });
    expect(more.getAttribute('aria-expanded')).toBe('false');
    fireEvent.click(more);
    expect(shown()).toEqual(['offline', 'soundLocked', 'snoozed']);
    fireEvent.click(screen.getByRole('button', { name: '접기' }));
    expect(shown()).toEqual(['offline']);

    rerender(<BandsProvider><BandStack /></BandsProvider>);
    await waitFor(() => expect(document.querySelector('.bands')).toBeNull());
    expect(screen.queryByRole('button', { name: /더 보기/ })).toBeNull();
  });

  it('[review: FR-031 hidden behind another band] every combination as rendered: each required band is seen, at most one other, “{n}개 더 보기” counts the rest', () => {
    for (const kinds of COMBOS) {
      const others = kinds.filter((k) => !isRequired(k));
      const { unmount } = renderUi(
        <BandsProvider>
          <BandStack />
          {/* Owners register in the reverse of the table's order (the others before the required ones). */}
          {[...kinds].reverse().map((kind) => <Band key={kind} kind={kind}>{band(kind)}</Band>)}
        </BandsProvider>,
      );
      for (const kind of kinds.filter(isRequired)) expect(visible(screen.getByText(kind)), `${kind} in ${kinds.join()}`).toBe(true);
      expect(others.filter((kind) => visible(screen.getByText(kind))), kinds.join()).toEqual(others.slice(0, 1));
      const more = screen.queryByRole('button', { name: /개 더 보기$/ });
      expect(more?.textContent ?? null, kinds.join()).toBe(others.length > 1 ? T('web.bands.more', { n: others.length - 1 }) : null);
      if (more) {
        fireEvent.click(more);
        for (const kind of kinds) expect(visible(screen.getByText(kind)), `${kind} opened in ${kinds.join()}`).toBe(true);
      }
      unmount();
    }
    // 256 renders: past vitest's 5 s default on a CI runner (2026-12-13, GitHub Actions), well inside on the dev LXC.
  }, 30_000);

  it('a required band that comes later still shows at once, and one that goes leaves the others as they were', async () => {
    const view = (kinds: BandKind[]) => (
      <BandsProvider>
        <BandStack />
        {kinds.map((kind) => <Band key={kind} kind={kind}>{band(kind)}</Band>)}
      </BandsProvider>
    );
    const { rerender } = renderUi(view(['access', 'offline', 'snoozed']));
    await waitFor(() => expect(shown()).toEqual(['access']));
    rerender(view(['access', 'offline', 'snoozed', 'replaced']));
    await waitFor(() => expect(shown()).toEqual(['replaced', 'access']));
    rerender(view(['access', 'offline', 'snoozed', 'replaced', 'missed', 'ringDenied']));
    await waitFor(() => expect(shown()).toEqual(['missed', 'ringDenied', 'replaced', 'access']));
    expect(screen.getByRole('button', { name: '2개 더 보기' })).toBeTruthy();
    rerender(view(['offline', 'snoozed', 'missed']));
    await waitFor(() => expect(shown()).toEqual(['missed', 'offline']));
    expect(screen.getByRole('button', { name: '1개 더 보기' })).toBeTruthy();
  });

  it('[StrictMode] React’s development double call of refs and effects settles (it once rendered for ever)', async () => {
    renderUi(
      <StrictMode>
        <BandsProvider>
          <BandStack />
          <Band kind="offline">{band('offline')}</Band>
          <Band kind="snoozed">{band('snoozed')}</Band>
          <Band kind="missed">{band('missed')}</Band>
        </BandsProvider>
      </StrictMode>,
    );
    await waitFor(() => expect(shown()).toEqual(['missed', 'offline']));
  });
});

describe('the real bands at once in the app: the required ones stay open', () => {
  beforeEach(() => { Object.defineProperty(navigator, 'locks', { value: {}, configurable: true }); });
  afterEach(() => {
    delete (globalThis as { Notification?: unknown }).Notification;
    clearRingPrefs(USER_ID);
    Object.defineProperty(navigator, 'onLine', { value: true, configurable: true });
  });
  const iso = (ms: number) => new Date(ms).toISOString();

  it('a missed alarm, blocked notifications and the browser this sign-in signed out, over offline and the locked sound', async () => {
    installNotification('granted', () => 'granted'); // the runtime runs; the banner is told notifications are blocked (shell below)
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    const env = testEnv({ output: true }); // the page's sound starts locked: its band
    // and stays locked: a click unlocks it (RingRuntime), and the clicks below would take the band away; here the browser
    // does not let it start (the unlock timeout, recheck L-α), as the band is still there to show behind “더 보기”.
    env.audio.unlock = async () => env.audio.state();
    const t0 = Date.now() - 20 * 60_000; // past the late window, before it expires: missed
    const missed = {
      occurrenceId: 'occ-1', alarmId: 'a1111111-1111-4111-8111-111111111111', scheduleVersion: '1', plannedAt: iso(t0), lateRingUntil: iso(t0 + 10 * 60_000),
      expiresAt: iso(t0 + 60 * 60_000), title: '출근', scope: 'PERSONAL', localLabel: '07:00', ownState: 'NONE', snoozeCount: 0, remoteSnoozeCount: 0,
      memberRevision: '4', snoozeMinutes: 9, dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES',
    };
    const b = backend({
      signedIn: false, webSession: { replaced: [{ deviceName: '회사 PC', lastSeenAt: '2026-10-23T09:00:00Z', wasRinging: true }] },
      handle: (s) => (s.path === '/ring-plan' ? { body: { userId: USER_ID, serverNow: iso(Date.now()), generatedAt: iso(Date.now()), cursor: '1',
        from: iso(Date.now() - 3_600_000), to: iso(Date.now() + 172_800_000), truncated: false, items: [missed] } } : undefined),
    });
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher, ringingEnv: env.env, shell: { ringEnabled: true, notificationPermission: 'denied' } });
    await screen.findByRole('heading', { level: 1, name: 'Larmu 로그인' });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Google로 계속하기' })); });
    await screen.findByRole('heading', { level: 1, name: '그룹' });
    await screen.findByText(T('web.missed.title', { n: 1 }));
    // The connection's band is one at a time (an expired access check, else offline: ConnectionBand); offline here.
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true });
    act(() => { window.dispatchEvent(new Event('offline')); });
    await screen.findByText(T('web.conn.offlineB'));

    const slot = (kind: BandKind) => document.querySelector<HTMLElement>(`.band-slot[data-band="${kind}"]`);
    await waitFor(() => { for (const kind of ['missed', 'ringDenied', 'replaced', 'offline', 'soundLocked'] as const) expect(slot(kind)?.textContent).toBeTruthy(); });
    for (const text of [T('web.missed.title', { n: 1 }), T('web.top.denied'), T('wso.replaced', { name: '회사 PC' }), T('wso.replacedRinger')]) {
      expect(visible(screen.getByText(text, { exact: false })), text).toBe(true);
    }
    expect(Array.from(document.querySelectorAll<HTMLElement>('.band-slot:not([hidden])')).map((s) => s.dataset.band)).toEqual(['missed', 'ringDenied', 'replaced', 'offline']);
    expect(slot('soundLocked')!.hidden).toBe(true);
    fireEvent.click(screen.getByRole('button', { name: T('web.bands.more', { n: 1 }) }));
    expect(visible(screen.getByText(T('wr.soundLockedB').trim()))).toBe(true);
    // Back on the schedules, the same: they follow the person across pages until their own buttons close them.
    fireEvent.click(screen.getByRole('button', { name: T('web.bands.less') }));
    act(() => navigate('/schedules'));
    await screen.findByRole('heading', { level: 1, name: '일정' });
    for (const text of [T('web.missed.title', { n: 1 }), T('web.top.denied'), T('wso.replaced', { name: '회사 PC' })]) expect(visible(screen.getByText(text, { exact: false })), text).toBe(true);
  });
});
