// @vitest-environment jsdom
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { translate } from '../i18n/strings';
import { clearRingPrefs } from '../schedules/ringPrefs';
import { backend, renderApp, USER_ID } from '../test/backend';
import '../test/dom';
import { installNotification, ME, testEnv } from '../test/ringing';

/*
 * V6 review P2: web v4's ring module comes late (after the 3 s the runtime waits): the round already on the old screen stays
 * there until it ends; the next round is v4's.
 */
const gate = vi.hoisted(() => { let open!: () => void; const arrived = new Promise<void>((r) => { open = r; }); return { open, arrived }; });
vi.mock('./Ringing', async (importOriginal) => { await gate.arrived; return importOriginal(); });

const T = (key: Parameters<typeof translate>[1]) => translate('ko', key);
const iso = (ms: number) => new Date(ms).toISOString();
const due = (occurrenceId: string, alarmId: string, title: string, ago: number) => {
  const now = Date.now();
  return {
    occurrenceId, alarmId, scheduleVersion: '1', plannedAt: iso(now - ago), expiresAt: iso(now + 59 * 60_000), lateRingUntil: iso(now + 9 * 60_000),
    title, scope: 'PERSONAL', localLabel: '07:00', ownState: 'NONE', snoozeCount: 0, remoteSnoozeCount: 0, memberRevision: '4', snoozeMinutes: 10,
    dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES',
  };
};

describe('v4 ring module late', () => {
  beforeEach(() => { Object.defineProperty(navigator, 'locks', { value: {}, configurable: true }); });
  afterEach(() => {
    document.documentElement.classList.remove('v4');
    delete (globalThis as { Notification?: unknown }).Notification;
    localStorage.clear();
    clearRingPrefs(USER_ID);
  });

  it('the round shown on the old screen stays there when the module arrives; the next round is v4’s', async () => {
    installNotification('granted', () => 'granted');
    localStorage.setItem('larmu.ring.on.' + USER_ID, ME);
    const items = [due('occ-1', 'a1111111-1111-4111-8111-111111111111', '출근', 30_000), due('occ-2', 'a2222222-2222-4222-8222-222222222222', '약', 10_000)];
    const b = backend({ handle: (s) => {
      if (s.path !== '/ring-plan') return undefined;
      const now = Date.now();
      return { body: { userId: USER_ID, serverNow: iso(now), generatedAt: iso(now), cursor: '1', from: iso(now - 3_600_000), to: iso(now + 172_800_000), truncated: false, items } };
    } });
    window.history.replaceState(null, '', '/groups');
    renderApp({ fetcher: b.fetcher, ringingEnv: testEnv().env, v4: true });
    // Nothing for up to 3 s, then the old screen (the module is not there).
    const old = await screen.findByRole('alertdialog', { name: /^출근/ }, { timeout: 6_000 });
    expect(old.classList.contains('wring')).toBe(true);
    await act(async () => { gate.open(); await new Promise((r) => setTimeout(r, 300)); });
    // The module came: this round keeps its screen.
    expect(screen.getByRole('alertdialog', { name: /^출근/ })).toBe(old);
    expect(document.querySelector('.ring4')).toBeNull();
    await act(async () => { fireEvent.click(within(old).getByRole('button', { name: T('app.ring.stop') })); });
    // The next round: v4's screen.
    const next = await screen.findByRole('alertdialog', { name: '약' });
    expect(next.closest('.ring4')).toBeTruthy();
    await waitFor(() => expect(document.querySelector('.wring')).toBeNull());
  }, 15_000);
});
