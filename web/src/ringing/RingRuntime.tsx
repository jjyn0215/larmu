import { useEffect, useMemo, useRef, useState } from 'react';
import type { ApiClient } from '../api';
import { apiBaseUrl } from '../app/config';
import { useT } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { useIsMobileBrowser } from '../platform/media';
import { ringOffSet, subscribeRingPrefs } from '../schedules/ringPrefs';
import { useSession } from '../session/SessionProvider';
import { useRingingEnv } from './env';
import { Leadership, ringerLockName, type ChannelLike } from './leader';
import { useNotificationPermission } from './permission';
import { emitMissed, emitRing } from './ringBus';
import { RingSetupDialog, type RingerRefusal } from './RingSetupDialog';
import type { RoundStore } from './roundStore';
import { openRoundStoreOnce } from './storageOpen';
import { RingScheduler, type TimerHandle } from './scheduler';
import { ringDevice, setRingOn, useRingOn } from './settings';

/** Asking the registration again after it could not be read or written: 1 min, doubling, at most 15 min (and when back online). */
const RETRY_FIRST_MS = 60_000;
const RETRY_MAX_MS = 15 * 60_000;

/**
 * Runs the W8 scheduler while this browser rings: signed in, “이 브라우저에서 울리기” on, notifications allowed, not a phone or
 * tablet browser, the APIs there — and, W11, only in the leader tab of this browser (Web Lock, epoch-fenced round store; the
 * other tabs follow and take over when it goes or freezes). The leader checks the server registration (S1-d), at the start of
 * its leadership and on a `/ring-plan` 403 RINGER_NOT_ENABLED (review M1): the server makes a new browser row at every web
 * sign-in, so
 * - this browser's row is registered → ring (and keep that row as the one registered);
 * - the row registered here is now off → turned off elsewhere: off here too, said once;
 * - a different row (signed in again) → register it without a word; the plan limit refusing it (422) → the limit step, where
 *   closing turns ringing off here and “그 브라우저 끄고 여기서 울리기” switches.
 * Also unlocks the page's sound on the first click or key press. W9 draws the ring screen from the decisions.
 */
export function RingRuntime({ api, userId, onAccountMismatch }: { api: ApiClient; userId: string; onAccountMismatch(): void }) {
  const t = useT();
  const toast = useToast();
  // Read when used (review L1): a language change must not restart the scheduler.
  const tRef = useRef(t);
  tRef.current = t;
  const toastRef = useRef(toast);
  toastRef.current = toast;
  const env = useRingingEnv();
  const { sessionEnded } = useSession();
  const mobile = useIsMobileBrowser();
  const [on, setOn] = useRingOn(userId);
  const permission = useNotificationPermission();
  const registration = useMemo(() => env.registration(api), [env, api]);
  const [refused, setRefused] = useState<RingerRefusal | null>(null);
  /** Asks the registration again (after the limit step registered this browser). */
  const recheck = useRef<(() => void) | null>(null);
  const active = on && permission === 'granted' && !mobile && env.supported();

  useEffect(() => {
    if (!active) return;
    let live = true;
    let scheduler: RingScheduler | null = null;
    let unsubscribe = () => {};
    let retry: ReturnType<typeof setTimeout> | undefined;
    let wait = RETRY_FIRST_MS;
    let checking = false;
    let leadership: Leadership | null = null;
    /** The epoch this tab leads with; null while it follows. */
    let leading: number | null = null;
    /** This leadership was taken from a silent leader: the scheduler starts as if woken (review L-c). */
    let stolen = false;
    let ticker: TimerHandle | null = null;
    let store: RoundStore | null = null;
    let channel: ChannelLike | null = null;

    const verify = () => { void leadership?.verify(); };
    const run = () => {
      if (scheduler || leading === null || !store) return;
      const s = new RingScheduler({
        api, userId, startTimer: env.startTimer, openEvents: env.openEvents(apiBaseUrl), isOff: (id) => ringOffSet(userId).has(id),
        // Decided here, shown in every tab of this browser (W9's ring screen follows them; sound and notification stay here).
        onRing: (decisions) => { emitRing(decisions, true); leadership?.share({ type: 'ring', epoch: leading ?? 0, decisions }); },
        onMissed: (missed) => { emitMissed(missed, true); leadership?.share({ type: 'missed', epoch: leading ?? 0, missed }); },
        onAccountMismatch, onRingerDisabled: () => { halt(); void check(); },
        onSessionRevoked: sessionEnded, store, epoch: leading, onFenced: verify, doc: document, win: window, wakeFirst: stolen,
      });
      scheduler = s;
      unsubscribe = subscribeRingPrefs(() => s.reevaluate());
      wait = RETRY_FIRST_MS;
      s.start();
    };
    const halt = () => { unsubscribe(); unsubscribe = () => {}; scheduler?.stop(); scheduler = null; };
    const later = () => {
      clearTimeout(retry);
      retry = setTimeout(() => { void check(); }, wait);
      wait = Math.min(wait * 2, RETRY_MAX_MS);
    };
    /** The rule above, by the leader only; without an answer (offline, server down) it asks again later and when back online. */
    const check = async () => {
      if (checking || !live || leading === null) return;
      checking = true;
      try {
        if (ringDevice(userId) === null) return; // turned off in another tab meanwhile
        const status = await registration.status();
        if (!live || leading === null) return;
        if (!status) {
          // No answer (offline, server down): ring by this browser's setting from what it has (W8 cache) — only a clear answer
          // (turned off, 403) turns ringing off (review H2). The plan's read tells when the server is back.
          later();
          run();
          return;
        }
        if (status.enabled) {
          if (ringDevice(userId) !== status.deviceId) setRingOn(userId, status.deviceId);
          run();
          return;
        }
        if (ringDevice(userId) === status.deviceId) {
          setRingOn(userId, null);
          toastRef.current.show(tRef.current('web.ring.offElsewhere'));
          return;
        }
        const r = await registration.register();
        if (!live || leading === null) return;
        if (r.ok) { setRingOn(userId, r.deviceId); run(); }
        else if (r.reason === 'limit') setRefused({ others: r.activeRingers, limit: r.limit });
        else later();
      } finally {
        checking = false;
      }
    };
    recheck.current = () => { void check(); };
    const online = () => { if (!scheduler) void check(); };
    const onShow = (event: PageTransitionEvent) => { if (event.persisted) leadership?.restored(); };

    (async () => {
      // Without the shared ledger one round could ring in two tabs or again after a reload: no in-memory stand-in (2.4, review
      // L1). Refused for good (some private windows): not supported here — off, and the server told. Another failure (after
      // one retry, review L-b): only this page stays silent and says so; the next load tries again.
      const opening = await openRoundStoreOnce(env.openStore, userId);
      if (!opening.ok) {
        if (!live) return;
        if (opening.refused) {
          setRingOn(userId, null);
          void registration.unregister();
          toastRef.current.show(tRef.current('web.ring.noStorage'));
        } else {
          toastRef.current.show(tRef.current('web.ring.storageFailed'));
        }
        return;
      }
      const opened = opening.store;
      if (!live) { opened.close(); return; }
      store = opened;
      channel = env.channel(`larmu:${userId}`);
      leadership = new Leadership({
        locks: env.locks(), name: ringerLockName(userId), store: opened, channel, now: () => Date.now(), staleMs: env.leaderStaleMs,
        onLead: (epoch, fromSilent) => { halt(); leading = epoch; stolen = fromSilent; wait = RETRY_FIRST_MS; void check(); },
        onFollow: () => { leading = null; clearTimeout(retry); halt(); },
        onShare: (message) => { if (message.type === 'ring') emitRing(message.decisions, false); else emitMissed(message.missed, false); },
      });
      leadership.start();
      // Beats and stale checks run on a Worker timer: a hidden tab keeps beating, a frozen one stops (and is taken over).
      ticker = env.startTimer((message) => { if (message.type === 'tick') void leadership?.tick(); });
    })();
    window.addEventListener('online', online);
    document.addEventListener('visibilitychange', verify);
    document.addEventListener('resume', verify); // Page Lifecycle: woken from frozen
    window.addEventListener('pageshow', onShow);
    return () => {
      live = false;
      recheck.current = null;
      clearTimeout(retry);
      window.removeEventListener('online', online);
      document.removeEventListener('visibilitychange', verify);
      document.removeEventListener('resume', verify);
      window.removeEventListener('pageshow', onShow);
      halt();
      leadership?.stop();
      ticker?.terminate();
      channel?.close();
      store?.close();
    };
  }, [active, api, userId, env, registration, onAccountMismatch, sessionEnded]);

  useEffect(() => {
    if (!active) return;
    const unlock = () => { if (env.audio.state() === 'locked') void env.audio.unlock(); };
    document.addEventListener('pointerdown', unlock, true);
    document.addEventListener('keydown', unlock, true);
    return () => {
      document.removeEventListener('pointerdown', unlock, true);
      document.removeEventListener('keydown', unlock, true);
    };
  }, [active, env]);

  if (!refused || !active) return null;
  return (
    <RingSetupDialog env={env} registration={registration} start="limit" refused={refused}
      onClose={() => { setRefused(null); setOn(null); }}
      onDone={(deviceId, from) => {
        setRefused(null);
        setOn(deviceId);
        recheck.current?.();
        if (from) toast.show(t('wrl.switched', { name: from }));
      }} />
  );
}
