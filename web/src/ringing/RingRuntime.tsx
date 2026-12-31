import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { ActionIds, newIdempotencyKey, selfAction, type ApiClient } from '../api';
import { apiBaseUrl } from '../app/config';
import { useUiV4 } from '../app/uiV4Context';
import { useI18n } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { useIsMobileBrowser } from '../platform/media';
import { isOnline } from '../platform/online';
import { readPref, writePref } from '../platform/prefs';
import { ringOffSet, subscribeRingPrefs } from '../schedules/ringPrefs';
import { announceServerChange, subscribeAlarmsChanged } from '../schedules/alarmSync';
import { useSession } from '../session/SessionProvider';
import type { CommandOutcome, RingCommand } from './commands';
import { useRingingEnv } from './env';
import { Leadership, ringerLockName, type ChannelLike } from './leader';
import { EMPTY_VIEW, type RingView, type StoppedRound } from './ledger';
import { ringOutput } from './output';
import { RingBands } from './RingBands';
import { RingScreen } from './RingScreen';
import { useNotificationPermission } from './permission';
import { emitMissed, emitRing } from './ringBus';
import { RingSetupDialog, type RingerRefusal } from './RingSetupDialog';
import type { RoundStore } from './roundStore';
import { openRoundStoreOnce } from './storageOpen';
import { RingScheduler, type TimerHandle } from './scheduler';
import { ringDevice, setRingOn, useRingOn } from './settings';
import { apiLanguage } from '../i18n/languages';

/** Asking the registration again after it could not be read or written: 1 min, doubling, at most 15 min (and when back online). */
const RETRY_FIRST_MS = 60_000;
const RETRY_MAX_MS = 15 * 60_000;
/** The background-tab hint was shown in this browser (W12, once). */
const HIDDEN_HINT = 'ring.hiddenHint';

/** A press in a tab that follows waits this long for the leader to take it (ack), and then this long for the result. */
export const ASK_TIMEOUT_MS = 10_000;
export const ASK_WORK_TIMEOUT_MS = 60_000;

/** The toast for a ring the server stopped (my own “all my devices” and this browser's presses say so themselves). */
function stopMessage(stopped: StoppedRound[]): 'wr.stoppedPhone' | 'wr.snoozedPhone' | 'wr.stoppedGroup' | 'wr.snoozedGroup' | null {
  const s = stopped.find((x) => x.by === 'phone' || x.by === 'group');
  if (!s) return null;
  if (s.by === 'group') return s.kind === 'dismiss' ? 'wr.stoppedGroup' : 'wr.snoozedGroup';
  return s.kind === 'dismiss' ? 'wr.stoppedPhone' : 'wr.snoozedPhone';
}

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
 * W9: the leader turns its ledger into the view every tab draws — the ring screen and the bands — and carries out every press
 * (another tab's arrives on the channel and gets an answer); with sound and notifications on (`env.output`) it alone plays and
 * notifies, silenced at once when the page is frozen and resumed only if it still leads after waking. Also unlocks the page's
 * sound on the first click or key press.
 */
export function RingRuntime({ api, userId, onAccountMismatch }: { api: ApiClient; userId: string; onAccountMismatch(): void }) {
  const { t, lang } = useI18n();
  const toast = useToast();
  // Read when used (review L1): a language change must not restart the scheduler.
  const tRef = useRef(t);
  tRef.current = t;
  const langRef = useRef(lang);
  langRef.current = lang;
  const toastRef = useRef(toast);
  toastRef.current = toast;
  const env = useRingingEnv();
  const { sessionEnded, sessionGeneration } = useSession();
  const mobile = useIsMobileBrowser();
  const uiV4 = useUiV4();
  const v4 = useV4Ringing();
  /**
   * What the old screens are showing while web v4's module was not there in time (V6 review P2): that round's screen, and the
   * setup asked then, stay as they are until they end — a module that arrives later takes over from the next one.
   */
  const oldShown = useRef<{ round: string | null; setup: boolean }>({ round: null, setup: false });
  const [on, setOn] = useRingOn(userId);
  const permission = useNotificationPermission();
  const registration = useMemo(() => env.registration(api), [env, api]);
  const [refused, setRefused] = useState<RingerRefusal | null>(null);
  const [view, setView] = useState<RingView>(EMPTY_VIEW);
  const commandRef = useRef<((command: RingCommand) => Promise<CommandOutcome>) | null>(null);
  const run = useCallback((command: RingCommand) => commandRef.current?.(command) ?? Promise.resolve<CommandOutcome>({ ok: false, reason: 'noLeader' }), []);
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
    /** The leader's last view (for a tab that says hello) and its commands' bookkeeping. */
    let lastView: RingView = EMPTY_VIEW;
    const ids = new ActionIds(newIdempotencyKey);
    /** Occurrences this browser sent “all my devices” for (their server stop is then not the phone's). */
    const sent = new Set<string>();
    const pending = new Map<string, { settle(outcome: CommandOutcome): void; acked(): void }>();
    const output = ringOutput({
      enabled: env.output, audio: env.audio, notify: env.notify, focus: () => window.focus(),
      title: (r) => r.item.title.trim() || tRef.current('ring.generic'), body: (r) => tRef.current('web.wn.ringBody', { time: r.item.localLabel }),
      missedBody: (r) => tRef.current('web.wn.missedBody', { time: r.item.localLabel }),
      onMissedNotified: (id) => { void scheduler?.act('missedNotified', id, 0); },
    });

    const verify = () => { void leadership?.verify(); };
    /** The leader's view (here = true, W11 review M3): only it plays and notifies; the other tabs get the screen over the channel. */
    const showView = (next: RingView) => {
      lastView = next;
      setView(next);
      if (leading === null) return;
      output.show(next);
      leadership?.share({ type: 'view', epoch: leading, view: next });
    };
    const tellStops = (stopped: StoppedRound[]) => {
      const key = stopMessage(stopped);
      if (key) toastRef.current.show(tRef.current(key));
    };
    /** The leader carries out a press (its own, or another tab's). */
    const execute = async (command: RingCommand): Promise<CommandOutcome> => {
      const s = scheduler;
      if (!s) return { ok: false, reason: 'noLeader' };
      if (command.kind === 'snoozeHere') return s.snooze(command.occurrenceId, command.cycle, command.minutes);
      if (command.kind !== 'all') return (await s.act(command.kind, command.occurrenceId, command.cycle)) ? { ok: true } : { ok: false, reason: 'gone' };
      const round = lastView.ringing.find((r) => r.occurrenceId === command.occurrenceId && r.cycle === command.cycle);
      if (!round) return { ok: false, reason: 'gone' };
      if (!isOnline()) return { ok: false, reason: 'offline' };
      // One action ID per (occurrence, round, action): a press again — here or in another tab — is the same action on the server.
      const body = selfAction(round.item, command.type, command.cycle, new Date(s.serverNow()), ids, command.type === 'SNOOZE' ? command.minutes : undefined);
      const had = sent.has(command.occurrenceId);
      sent.add(command.occurrenceId); // before the answer: a refresh racing it must not call it the phone's
      const r = await api.act(command.occurrenceId, body);
      if (!r.ok) {
        if (!had) sent.delete(command.occurrenceId);
        void s.refresh();
        return { ok: false, reason: 'failed', code: r.code };
      }
      // Accepted: that round stops here at once (review L3) — dismissed, or the next cycle at the server's until — and the answer
      // goes back now (L2); the plan is read again in the background.
      const until = r.value.state.snoozeUntil ?? body.snoozeUntil;
      await s.act(command.type === 'DISMISS' ? 'allDismissed' : 'allSnoozed', command.occurrenceId, command.cycle, until ? Date.parse(until) : undefined);
      void s.refresh();
      return { ok: true };
    };
    commandRef.current = (command) => {
      if (leading !== null) return execute(command);
      const l = leadership;
      if (!l) return Promise.resolve({ ok: false, reason: 'noLeader' });
      const id = newIdempotencyKey();
      return new Promise<CommandOutcome>((resolve) => {
        const giveUp = () => { pending.delete(id); resolve({ ok: false, reason: 'noLeader' }); };
        let timer = setTimeout(giveUp, ASK_TIMEOUT_MS);
        pending.set(id, {
          settle: (outcome) => { clearTimeout(timer); pending.delete(id); resolve(outcome); },
          // The leader has it (review L2): its server request may take a while — wait for that, not for a dead leader.
          acked: () => { clearTimeout(timer); timer = setTimeout(giveUp, ASK_WORK_TIMEOUT_MS); },
        });
        l.ask({ type: 'ask', id, command });
      });
    };
    const run = () => {
      if (scheduler || leading === null || !store) return;
      const s = new RingScheduler({
        api, userId, uiLanguage: () => apiLanguage(langRef.current), startTimer: env.startTimer, openEvents: env.openEvents(apiBaseUrl), isOff: (id) => ringOffSet(userId).has(id),
        // Decided here, shown in every tab of this browser (W9's ring screen follows them; sound and notification stay here).
        onRing: (decisions) => { emitRing(decisions, true); leadership?.share({ type: 'ring', epoch: leading ?? 0, decisions }); },
        onMissed: (missed) => { emitMissed(missed, true); leadership?.share({ type: 'missed', epoch: leading ?? 0, missed }); },
        onView: showView, onStopped: (stopped) => { tellStops(stopped); leadership?.share({ type: 'stops', epoch: leading ?? 0, stopped }); },
        sentHere: (id) => sent.has(id),
        onAccountMismatch, onRingerDisabled: () => { halt(); void check(); },
        sessionGeneration, onSessionRevoked: sessionEnded, onServerChange: announceServerChange, store, epoch: leading, onFenced: verify, doc: document, win: window, wakeFirst: stolen,
      });
      scheduler = s;
      const offPrefs = subscribeRingPrefs(() => s.reevaluate());
      // An alarm written in this browser (any tab): the server does not tell this web device about its own writes.
      const offAlarms = subscribeAlarmsChanged((source) => { if (source !== 'server') void s.refresh(); });
      unsubscribe = () => { offPrefs(); offAlarms(); };
      wait = RETRY_FIRST_MS;
      s.start();
    };
    const halt = () => { unsubscribe(); unsubscribe = () => {}; scheduler?.stop(); scheduler = null; output.stop(); };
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
    // The tab closes (or goes to the back/forward cache): its notifications go with it (review S2) — a new leader shows its own.
    const onHide = () => output.stop();
    // Page Lifecycle: a frozen page goes silent at once; woken, it sounds again only if it still leads (another tab may have taken over).
    const onFreeze = () => output.freeze();
    const onResume = () => { void leadership?.verify().then(() => { if (leading !== null) output.thaw(); }); };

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
        onShare: (message) => {
          if (message.type === 'ring') emitRing(message.decisions, false);
          else if (message.type === 'missed') emitMissed(message.missed, false);
          else if (message.type === 'view') setView(message.view);
          else tellStops(message.stopped);
        },
        onAsk: (message) => {
          if (message.type === 'hello') { if (leading !== null) leadership?.share({ type: 'view', epoch: leading, view: lastView }); return; }
          leadership?.answer({ type: 'ack', id: message.id });
          void execute(message.command).then((outcome) => leadership?.answer({ type: 'answer', id: message.id, outcome }));
        },
        onAnswer: (message) => {
          if (message.type === 'ack') pending.get(message.id)?.acked();
          else pending.get(message.id)?.settle(message.outcome);
        },
      });
      leadership.start();
      leadership.ask({ type: 'hello' }); // a tab opened while something rings shows it too
      // Beats and stale checks run on a Worker timer: a hidden tab keeps beating, a frozen one stops (and is taken over).
      ticker = env.startTimer((message) => { if (message.type === 'tick') void leadership?.tick(); });
    })();
    window.addEventListener('online', online);
    document.addEventListener('visibilitychange', verify);
    document.addEventListener('freeze', onFreeze);
    document.addEventListener('resume', onResume);
    window.addEventListener('pageshow', onShow);
    window.addEventListener('pagehide', onHide);
    return () => {
      live = false;
      recheck.current = null;
      commandRef.current = null;
      clearTimeout(retry);
      for (const p of [...pending.values()]) p.settle({ ok: false, reason: 'noLeader' });
      window.removeEventListener('online', online);
      document.removeEventListener('visibilitychange', verify);
      document.removeEventListener('freeze', onFreeze);
      document.removeEventListener('resume', onResume);
      window.removeEventListener('pageshow', onShow);
      window.removeEventListener('pagehide', onHide);
      halt();
      setView(EMPTY_VIEW);
      leadership?.stop();
      ticker?.terminate();
      channel?.close();
      store?.close();
    };
  }, [active, api, userId, env, registration, onAccountMismatch, sessionEnded, sessionGeneration]);

  // W12: the first time a ringing tab goes to the background, say once (per browser) what still stops it — on return, since a
  // toast shown while hidden is never seen.
  useEffect(() => {
    if (!active || readPref(HIDDEN_HINT) !== null) return;
    let wasHidden = document.visibilityState === 'hidden';
    const onChange = () => {
      if (document.visibilityState === 'hidden') { wasHidden = true; return; }
      if (!wasHidden || readPref(HIDDEN_HINT) !== null) return;
      writePref(HIDDEN_HINT, '1');
      toastRef.current.show(tRef.current('web.ring.hiddenHint'));
    };
    document.addEventListener('visibilitychange', onChange);
    return () => document.removeEventListener('visibilitychange', onChange);
  }, [active]);

  useEffect(() => {
    if (!active) return;
    // On the click, not the press: unlocking takes the sound band away (RingBands) and the page under it moves up, so on a
    // press it moved between the press and the release and the click landed on what came up (web V8, the server smoke). The
    // press already gave the page its user activation, which the click is within.
    const unlock = () => { if (env.audio.state() === 'locked') void env.audio.unlock(); };
    document.addEventListener('click', unlock, true);
    document.addEventListener('keydown', unlock, true);
    return () => {
      document.removeEventListener('click', unlock, true);
      document.removeEventListener('keydown', unlock, true);
    };
  }, [active, env]);

  if (!active) return null;
  // Web v4 on: its ring screen and setup (the old ones if its module cannot be had in time, for what they started showing).
  const first = view.ringing[0];
  const round = first ? `${first.occurrenceId}#${first.cycle}` : null;
  if (!v4.waiting && !v4.mod) oldShown.current = { round, setup: refused !== null };
  if (oldShown.current.round !== round) oldShown.current.round = null;
  if (!refused) oldShown.current.setup = false;
  const ScreenV4 = v4.mod && round !== oldShown.current.round ? v4.mod.RingScreenV4 : null;
  const Setup = v4.mod && !oldShown.current.setup ? v4.mod.RingSetupV4 : RingSetupDialog;
  return (
    <>
      <RingBands api={api} view={view} audio={env.audio} soundOutput={env.output} run={run} />
      {!view.ringing.length || v4.waiting ? null : ScreenV4
        ? <ScreenV4 api={api} rounds={view.ringing} clockOffsetMs={view.clockOffsetMs} audio={env.audio} soundOutput={env.output} run={run} />
        : <RingScreen api={api} rounds={view.ringing} clockOffsetMs={view.clockOffsetMs} audio={env.audio} soundOutput={env.output} run={run} top={uiV4} />}
      {refused && !v4.waiting ? (
        <Setup env={env} registration={registration} start="limit" refused={refused}
          onClose={() => { setRefused(null); setOn(null); }}
          onDone={(deviceId, from) => {
            setRefused(null);
            setOn(deviceId);
            recheck.current?.();
            if (from) toast.show(t('wrl.switched', { name: from }));
          }} />
      ) : null}
    </>
  );
}

/** How long the ring screen waits for web v4's module before it shows the old one (it loads with the page, long before). */
const V4_WAIT_MS = 3_000;

type V4Ringing = typeof import('../v4/Ringing');

/**
 * Web v4's ring screen and setup (v4/Ringing), loaded as soon as the page shows web v4 — before anything rings — and kept for
 * the page. `waiting` while it loads (at most [V4_WAIT_MS]: then, or if it cannot be had, the old ones show — ringing never
 * waits longer); with web v4 off nothing is loaded and nothing waits.
 */
function useV4Ringing(): { mod: V4Ringing | null; waiting: boolean } {
  const v4 = useUiV4();
  const [state, setState] = useState<{ mod: V4Ringing | null; waiting: boolean }>({ mod: null, waiting: v4 });
  useEffect(() => {
    if (!v4) return;
    let alive = true;
    const giveUp = setTimeout(() => { if (alive) setState((s) => (s.mod ? s : { mod: null, waiting: false })); }, V4_WAIT_MS);
    import('../v4/Ringing').then(
      (m) => { if (alive) setState({ mod: m, waiting: false }); },
      () => { if (alive) setState({ mod: null, waiting: false }); },
    );
    return () => { alive = false; clearTimeout(giveUp); };
  }, [v4]);
  return v4 ? state : { mod: null, waiting: false };
}
