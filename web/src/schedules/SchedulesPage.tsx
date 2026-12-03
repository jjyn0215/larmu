import { lazy, Suspense, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type FocusEvent } from 'react';
import { fetchPlan, newIdempotencyKey, type Alarm, type SchedulePlan } from '../api';
import { focusElement } from '../a11y/focus';
import type { RouteDef } from '../app/routes';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { LoadProblem } from '../components/LoadProblem';
import { Segmented } from '../components/Segmented';
import { useI18n } from '../i18n/I18nProvider';
import { useShellStatus } from '../layout/shellStatus';
import { useToast } from '../layout/Toaster';
import { useIsMobileBrowser, useMediaQuery } from '../platform/media';
import { isOnline, useOnline } from '../platform/online';
import { useWidthAtLeast } from '../platform/useWidth';
import { leaveFreely, navigate, setLeaveGuard, useSearchParam } from '../router/router';
import { participationOf, useParticipationActions } from '../participation/participation';
import { useProfile, useSession } from '../session/SessionProvider';
import type { Conflict } from './ConflictDialog';
import { blankContent, contentOf, ruleOf, sameContent, type Content } from './content';
import { isSpent, onAgain, openedContent, scheduledFor } from './once';
import { announceAlarmsChanged, useAlarmsChangedElsewhere } from './alarmSync';
import { nextByAlarm, useAlarmDevices, useLoad, useScheduleData } from './data';
import { addDays, isoDayOf, makeFormats } from './format';
import type { PeekEdit } from './SchedulePeek';
import { ScheduleList, ScheduleTable } from './ScheduleTable';
import { usePeek } from './usePeek';
import { WeekCalendar } from './WeekCalendar';
import { apiLanguage } from '../i18n/languages';

/** Loaded the first time a save conflicts (rare), keeping the first load small; then kept for its closing motion. */
const ConflictDialog = lazy(() => import('./ConflictDialog').then((m) => ({ default: m.ConflictDialog })));
/** Loaded when a peek first opens (a link with `?peek=` waits for it too). */
const SchedulePeek = lazy(() => import('./SchedulePeek').then((m) => ({ default: m.SchedulePeek })));


/** By wall time, then by title in the language shown (docs/i18n-plan.md 2.5: the collation of the UI language, not the browser's). */
const byTime = (collator: Intl.Collator) => (a: Alarm, b: Alarm) =>
  a.definition.schedule.localTime.localeCompare(b.definition.schedule.localTime) || collator.compare(a.definition.title, b.definition.title);

/** The peek for [a]: the server's content as the base; a one-time alarm whose time went by opens off, as shown (DI-05). */
const fresh = (a: Alarm): PeekEdit => {
  const start = openedContent(a, Date.now());
  return { alarmId: a.definition.alarmId, base: contentOf(a), baseRevision: a.definition.revision, draft: start, start };
};

/** Plain date at 00:00 UTC as an instant: a window edge wide enough for any display zone (±14 h). */
const utcMidnight = (date: string) => `${date}T00:00:00Z`;

/** Panel width (content box) from which the schedules are a table; below it, a list. */
export const SCHEDULE_TABLE_MIN = 640;
/** Where the panel cannot be measured: the list up to this viewport width. */
export const SCHEDULE_LIST = '(max-width: 719px)';

/**
 * W2 schedules (design web.js schedulesPage): table ⇄ week calendar of the server's projection (`/alarms`, `/plan` with
 * the account's display zone, locale and hour cycle; `/alarms/{id}/plan` and `/devices` in the peek). Edits are CAS writes
 * (`baseRevision`) made only online; a 409 opens the comparison. The web computes no occurrence.
 */
export default function SchedulesPage({ route }: { route: RouteDef }) {
  const { t, lang } = useI18n();
  const order = useMemo(() => byTime(new Intl.Collator(lang)), [lang]);
  const { api } = useSession();
  const profile = useProfile();
  const toast = useToast();
  const online = useOnline();
  const mobile = useIsMobileBrowser();
  const shell = useShellStatus();
  const f = useMemo(() => makeFormats(t, lang, profile), [t, lang, profile]);
  const view = useMemo(() => ({ displayZoneId: profile.displayZoneId, formatLocale: profile.formatLocale, hourCycle: profile.hourCycle, uiLanguage: apiLanguage(lang) }),
    [profile.displayZoneId, profile.formatLocale, profile.hourCycle, lang]);
  const data = useScheduleData(api, view);

  // A minute tick keeps “today”, “in 50 minutes” and past/next current.
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 60_000);
    return () => clearInterval(timer);
  }, []);

  // The loaded list, with the answers of this page's own writes applied on top until the next full load.
  const loadedAlarms = data.alarms.status === 'ok' ? data.alarms.value : null;
  const [local, setAlarms] = useState<{ from: Alarm[]; list: Alarm[] } | null>(null);
  const alarms = useMemo(() => (local && local.from === loadedAlarms ? local.list : loadedAlarms ? [...loadedAlarms].sort(order) : null), [local, loadedAlarms, order]);
  const alarmsById = useMemo(() => new Map((alarms ?? []).map((a) => [a.definition.alarmId, a])), [alarms]);
  const upsert = useCallback((a: Alarm) => {
    if (!loadedAlarms) return;
    setAlarms((cur) => {
      const list = cur && cur.from === loadedAlarms ? cur.list : loadedAlarms;
      return { from: loadedAlarms, list: [...list.filter((x) => x.definition.alarmId !== a.definition.alarmId), a].sort(order) };
    });
  }, [loadedAlarms, order]);
  /** Take [alarmId] out of the list shown until the next full load (deleted here). */
  const drop = useCallback((alarmId: string) => {
    if (!loadedAlarms) return;
    setAlarms((cur) => {
      const list = cur && cur.from === loadedAlarms ? cur.list : [...loadedAlarms].sort(order);
      return { from: loadedAlarms, list: list.filter((x) => x.definition.alarmId !== alarmId) };
    });
  }, [loadedAlarms, order]);
  const groups = useMemo(() => new Map((data.groups.status === 'ok' ? data.groups.value : []).map((g) => [g.groupId, g])), [data.groups]);
  const next = useMemo(() => nextByAlarm(data.plan.status === 'ok' ? data.plan.value : undefined, now), [data.plan, now]);
  const ids = useMemo(() => (alarms ?? []).map((a) => a.definition.alarmId), [alarms]);
  const deviceState = useAlarmDevices(api, ids);

  const [viewParam, setViewParam] = useSearchParam('view');
  const mode = viewParam === 'calendar' ? 'calendar' : 'table';
  const [showOff, setShowOff] = useState(false);
  const today = f.today(now);
  const weekStart = addDays(today, -((isoDayOf(today) - f.week[0] + 7) % 7));
  const week = useMemo(() => Array.from({ length: 7 }, (_, i) => addDays(weekStart, i)), [weekStart]);
  const weekPlan = useLoad<SchedulePlan>(
    () => (mode === 'calendar' ? fetchPlan(api, { ...view, from: utcMidnight(addDays(weekStart, -1)), to: utcMidnight(addDays(weekStart, 8)) })
      : Promise.resolve({ ok: false as const, status: null, kind: 'BACKOFF' as const, code: 'NOT_SHOWN' })),
    [api, mode, weekStart, view],
  );

  // Another tab of this browser wrote an alarm, or this tab comes back after a while (web-check bug 6): read again.
  useAlarmsChangedElsewhere(() => {
    data.alarms.reload();
    data.plan.reload();
    if (mode === 'calendar') weekPlan.reload();
  });

  // ------------------------------------------------------------------ peek
  const { peek, openPeek, closePeek } = usePeek();
  const [edit, setEdit] = useState<PeekEdit | null>(null);
  const pendingEdit = useRef<PeekEdit | null>(null);
  useEffect(() => {
    if (peek === null) { setEdit(null); return; }
    if (peek === 'new') {
      setEdit((e) => {
        if (e && e.alarmId === null) return e;
        const blank = blankContent(profile.displayZoneId, today);
        return { alarmId: null, base: blank, baseRevision: null, draft: blank, start: blank };
      });
      return;
    }
    const alarm = alarmsById.get(peek);
    if (!alarm) {
      // Gone: nothing left to save. Deleted here: its own toast said so.
      if (alarms !== null) { if (!deletedHere.current.has(peek)) toast.show(t('web.alarmGone')); leaveFreely(closePeek); }
      return;
    }
    setEdit((e) => {
      const pending = pendingEdit.current;
      if (pending && pending.alarmId === peek) { pendingEdit.current = null; return pending; }
      if (e && e.alarmId === peek) {
        // Same alarm: follow a newer server revision only when nothing is being edited (a save would compare on 409).
        if (e.baseRevision === alarm.definition.revision || !sameContent(e.draft, e.start)) return e;
      }
      return fresh(alarm);
    });
  }, [peek, alarmsById]);

  /**
   * Unsaved changes in the peek (step 3 carried over, design/web-v2 일정 피크 “이탈 확인”): closing it, opening another alarm,
   * another page, Back, or closing the browser tab asks first. “계속 편집” keeps everything as it was.
   */
  const dirty = peek !== null && edit !== null && !sameContent(edit.draft, edit.start);
  const dirtyRef = useRef(dirty);
  dirtyRef.current = dirty;
  const [leaving, setLeaving] = useState<{ go(): void } | null>(null);
  useEffect(() => {
    if (!dirty) return;
    const off = setLeaveGuard({
      blocks: (to) => to.pathname !== route.path || new URLSearchParams(to.search).get('peek') !== peek,
      ask: (go) => setLeaving({ go }),
    });
    const onUnload = (e: BeforeUnloadEvent) => { e.preventDefault(); e.returnValue = ''; };
    window.addEventListener('beforeunload', onUnload);
    return () => { off(); window.removeEventListener('beforeunload', onUnload); };
  }, [dirty, peek, route.path]);
  /** The peek's close (button, Esc, the scrim): asked here, so its history entry stays as it was when the person keeps editing. */
  const requestClose = useCallback(() => {
    if (dirtyRef.current) setLeaving({ go: () => leaveFreely(closePeek) });
    else closePeek();
  }, [closePeek]);

  // ------------------------------------------------------------------ writes (online only, CAS)
  const [saving, setSaving] = useState(false);
  const [conflict, setConflict] = useState<Conflict | null>(null);
  /** Whether a conflict was ever shown (the dialog stays mounted after its first load). */
  const conflicted = useRef(false);
  if (conflict) conflicted.current = true;
  const keys = useRef(new Map<string, string>());
  /** One Idempotency-Key per logical write: the same content repeated after no answer reuses it. */
  const keyFor = (signature: string) => {
    let key = keys.current.get(signature);
    if (!key) { key = newIdempotencyKey(); keys.current.set(signature, key); }
    return key;
  };

  /** The plans (next ring, the week) read again: an alarm changed. */
  const reloadPlans = useCallback(() => {
    data.plan.reload();
    if (mode === 'calendar') weekPlan.reload();
  }, [data.plan, weekPlan, mode]);
  const afterWrite = useCallback((alarm: Alarm) => {
    upsert(alarm);
    reloadPlans();
    deviceState.refresh(alarm.definition.alarmId);
    announceAlarmsChanged();
  }, [upsert, reloadPlans, deviceState]);

  /** [start]: what the peek opened with (its save only), to tell an off it showed from an off the user chose. */
  const write = async (alarm: Alarm | null, base: Content, baseRevision: string | null, content: Content, toggle?: boolean, start?: Content): Promise<boolean> => {
    if (!isOnline()) { toast.show(t(toggle === undefined ? 'web.offlineSave' : 'web.offlineWrite')); return false; }
    const typed = { ...content, title: content.title.trim() || t('alarm.default') };
    // A peek's save: a one-time alarm whose time today has passed goes to tomorrow, as on Android (web-check bug 2).
    const c = toggle === undefined ? scheduledFor(typed, alarm ? base : null, Date.now()) : typed;
    const signature = JSON.stringify([alarm?.definition.alarmId ?? 'new', baseRevision, c]);
    setSaving(true);
    try {
      const result = alarm
        ? await api.updateAlarm(alarm.definition.alarmId, { title: c.title, schedule: ruleOf(c), baseRevision: baseRevision ?? alarm.definition.revision }, keyFor(signature))
        : await api.createAlarm({ scope: 'PERSONAL', title: c.title, schedule: ruleOf(c) }, keyFor(signature));
      if (result.ok) {
        const saved = result.value;
        afterWrite(saved);
        if (!alarm) { pendingEdit.current = fresh(saved); leaveFreely(() => openPeek(saved.definition.alarmId)); } // saved: the new alarm's peek
        else setEdit((e) => (e && e.alarmId === saved.definition.alarmId && (toggle === undefined || sameContent(e.draft, e.start)) ? fresh(saved) : e));
        toast.show(t(toggle === undefined ? 'web.toast.saved' : toggle ? 'web.toast.on' : 'web.toast.off'));
        return true;
      }
      if (alarm && result.status === 409 && result.code === 'REVISION_CONFLICT' && result.error?.latestAlarm) {
        const latest = result.error.latestAlarm;
        upsert(latest);
        reloadPlans(); // the row shows the latest: its next ring must too (web-check bug 5)
        // DI-05 review: the base stays the server's (on). A spent one-time alarm opened off: that off is mine while the latest is
        // spent too (a change elsewhere does not switch it back on); switched on or moved ahead there, the latest's on stands —
        // my edit never asked for off.
        const shownOff = start !== undefined && !start.enabled && base.enabled && !c.enabled;
        const mine = shownOff && !isSpent(latest, Date.now()) ? { ...c, enabled: base.enabled } : c;
        setConflict({ alarmId: alarm.definition.alarmId, base, baseRevision: baseRevision ?? alarm.definition.revision, mine, draft: content, start, latest });
        return false;
      }
      if (result.status === 404 || result.status === 410) {
        toast.show(t('web.alarmGone'));
        data.alarms.reload();
        return false;
      }
      if (result.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: result.code }));
      return false;
    } finally {
      setSaving(false);
    }
  };

  // W4: participation and remote consent (server answers replace the alarm's participation).
  const part = useParticipationActions(api);
  const join = async (alarm: Alarm, on: boolean) => {
    const updated = await part.setJoined(alarm, on);
    if (!updated) return;
    upsert(updated);
    reloadPlans();
    deviceState.refresh(alarm.definition.alarmId);
    announceAlarmsChanged();
  };
  const revokeConsent = async (alarm: Alarm, type: 'DISMISS' | 'SNOOZE') => {
    const updated = await part.revoke(alarm, type);
    if (updated) { upsert(updated); announceAlarmsChanged(); }
  };
  const setSound = async (alarm: Alarm, sound: string) => {
    const updated = await part.setSound(alarm, sound);
    if (updated) { upsert(updated); data.plan.reload(); announceAlarmsChanged(); }
  };

  // On: a one-time alarm whose time went by (shown off, DI-05) moves to today or tomorrow, so on means it rings.
  const toggle = (alarm: Alarm, on: boolean) => {
    const base = contentOf(alarm);
    void write(alarm, base, alarm.definition.revision, on ? onAgain(base, Date.now()) : { ...base, enabled: false }, on);
  };

  const savePeek = () => {
    if (!edit) return;
    void write(edit.alarmId ? alarmsById.get(edit.alarmId) ?? null : null, edit.base, edit.baseRevision, edit.draft, undefined, edit.start);
  };

  const keepLatest = () => {
    if (!conflict) return;
    const latest = conflict.latest;
    setConflict(null);
    setEdit((e) => (e && e.alarmId === conflict.alarmId ? fresh(latest) : e));
    toast.show(t('web.cf.keptToast'));
  };
  const applyConflict = async (content: Content) => {
    if (!conflict) return;
    const latest = conflict.latest;
    // Picks that make the latest again: nothing to save (no PATCH, no new revision).
    if (sameContent(content, contentOf(latest))) { keepLatest(); return; }
    // Saved on the latest revision with the latest as the new base (shared DraftPolicy.resolved); another 409 compares again.
    const ok = await write(latest, contentOf(latest), latest.definition.revision, content);
    if (ok) setConflict((c) => (c && c.alarmId === latest.definition.alarmId && c.latest === latest ? null : c));
  };
  /**
   * “Edit again” / Esc: my draft and its ORIGINAL base and revision stay as they were (design README H3, shared
   * DraftPolicy.reedit — the base never moves to the latest here). Saving again sends the old revision, the server answers
   * 409 again and the comparison comes back; nothing is ever saved that the user did not pick.
   */
  const reedit = () => {
    if (!conflict) return;
    // The editor gets back exactly what the user had typed (not the trimmed / defaulted title that was sent).
    const kept: PeekEdit = { alarmId: conflict.alarmId, base: conflict.base, baseRevision: conflict.baseRevision, draft: conflict.draft ?? conflict.mine,
      start: conflict.start ?? conflict.base };
    setConflict(null);
    if (peek === conflict.alarmId) setEdit(kept);
    else { pendingEdit.current = kept; openPeek(conflict.alarmId); }
  };

  // ------------------------------------------------------------------ delete (user decision 2026-12-03, as the app's list)
  /** Alarms deleted from this page: their peek closes without “this alarm is gone”. */
  const deletedHere = useRef(new Set<string>());
  /** A group alarm waiting for “삭제” in the dialog (the app asks first: it goes for every member, no undo). */
  const [asking, setAsking] = useState<Alarm | null>(null);
  /**
   * Deletes [alarm] on the server (CAS on its revision). A personal one goes at once with 실행 취소, which makes it again as a
   * new alarm with its rule, sound and snooze (the app's undo); a group one only after the dialog, and never undone (the
   * server keeps the tombstone, NFR-004). Offline: nothing happens, said once.
   */
  const remove = (alarm: Alarm, confirmed = false) => {
    const group = alarm.definition.scope !== 'PERSONAL';
    if (!isOnline()) { toast.show(t(group ? 'offline.groupDelete' : 'web.offlineWrite')); return; }
    if (group && !confirmed) { setAsking(alarm); return; }
    void (async () => {
      const id = alarm.definition.alarmId;
      setSaving(true);
      try {
        const result = await api.deleteAlarm(id, alarm.definition.revision, keyFor(JSON.stringify(['delete', id, alarm.definition.revision])));
        if (!result.ok && result.status === 409 && result.error?.latestAlarm) {
          // Changed elsewhere first: nothing deleted, the latest shown (a delete is never made on a version the user did not see).
          upsert(result.error.latestAlarm);
          reloadPlans();
          toast.show(t('web.del.changed'));
          return;
        }
        if (!result.ok && result.status !== 404 && result.status !== 410) {
          if (result.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: result.code }));
          return;
        }
        deletedHere.current.add(id);
        if (peek === id) leaveFreely(closePeek);
        drop(id);
        reloadPlans();
        announceAlarmsChanged();
        if (group || !result.ok) { toast.show(t(result.ok ? 'da.toast' : 'web.alarmGone')); return; }
        toast.show(t('da.toast'), { label: t('snack.undo'), run: () => { void restore(alarm); } });
      } finally {
        setSaving(false);
      }
    })();
  };
  /** 실행 취소 of a personal delete: the same rule, title, sound and snooze, as a new alarm (shared TodayViewModel.undo). */
  const restore = async (alarm: Alarm) => {
    const failed = () => toast.show(t('app.undoFailed'));
    if (!isOnline()) { failed(); return; }
    const before = contentOf(alarm);
    const made = await api.createAlarm({ scope: 'PERSONAL', title: before.title, schedule: ruleOf(before) }, newIdempotencyKey());
    if (!made.ok) { if (made.kind !== 'REAUTH') failed(); return; }
    let saved = made.value;
    const was = participationOf(alarm);
    const now = participationOf(saved);
    if (was.snoozeMinutes !== now.snoozeMinutes || (was.sound ?? null) !== (now.sound ?? null)) {
      const p = await api.setParticipation(saved.definition.alarmId, {
        optedIn: true, snoozeMinutes: was.snoozeMinutes, dismissScope: now.dismissScope, snoozeScope: now.snoozeScope,
        allowRemoteDismiss: now.allowRemoteDismiss, allowRemoteSnooze: now.allowRemoteSnooze, baseRevision: now.revision,
        ...(was.sound ? { sound: was.sound } : {}),
      }, newIdempotencyKey());
      if (p.ok) saved = { ...saved, participation: p.value };
      else failed(); // the alarm is back; only its sound or snooze length is the default
    }
    afterWrite(saved);
  };

  // ------------------------------------------------------------------ render
  const peekAlarm = edit?.alarmId ? alarmsById.get(edit.alarmId) ?? null : null;
  const ringHere = mobile ? 'hidden' : shell.ringEnabled && shell.notificationPermission === 'granted' ? 'on' : 'off';
  const loading = data.alarms.status === 'loading' && alarms === null;
  // The table needs about 640px; a narrower panel (a phone, a drawer band, beside an open peek) gets the list.
  const [panel, setPanel] = useState<HTMLElement | null>(null);
  const tableFits = useWidthAtLeast(panel, SCHEDULE_TABLE_MIN);
  const narrowFallback = useMediaQuery(SCHEDULE_LIST);
  const asList = tableFits !== null ? !tableFits : narrowFallback;
  const newButton = useRef<HTMLButtonElement>(null);
  /** The open button of [alarmId] in the table or list now shown (`data-peek-open`). */
  const rowOpen = (alarmId: string | null) => (alarmId && panel
    ? [...panel.querySelectorAll<HTMLElement>('[data-peek-open]')].find((b) => b.dataset.peekOpen === alarmId) ?? null : null);
  /**
   * Focus after the peek closes when its opener is gone (a table row that became a list row): that alarm's row as shown now,
   * else “새 개인 일정”, else the page heading.
   */
  const peekReturn = () => rowOpen(edit?.alarmId ?? null) ?? (newButton.current?.isConnected ? newButton.current : null)
    ?? document.getElementById('sched-title');
  /** The row control that had focus last (an alarm's open button or switch), so a switch of table ⇄ list keeps it. */
  const rowFocus = useRef<{ el: Element; alarmId: string; control: 'open' | 'switch' } | null>(null);
  const onPanelFocus = (e: FocusEvent) => {
    const target = e.target as Element;
    const alarmId = target.closest('tr, li.sched-item')?.querySelector<HTMLElement>('[data-peek-open]')?.dataset.peekOpen;
    rowFocus.current = alarmId ? { el: target, alarmId, control: target.getAttribute('role') === 'switch' ? 'switch' : 'open' } : null;
  };
  useLayoutEffect(() => {
    // The table and the list are different elements: the one that had focus is gone with the switch — focus the same
    // control of the same alarm, unless focus has gone somewhere else since.
    const was = rowFocus.current;
    if (!was || was.el.isConnected) return;
    const active = document.activeElement;
    if (active && active !== document.body) return;
    const open = rowOpen(was.alarmId);
    focusElement((was.control === 'switch' ? open?.closest('tr, li')?.querySelector<HTMLElement>('[role="switch"]') : null) ?? open);
  }, [asList]);
  const empty = alarms !== null && alarms.length === 0;
  const rowsProps = {
    alarms: alarms ?? [], groups, next, planStatus: data.plan.status, devices: deviceState.devices, f, selected: peek, onOpen: openPeek,
    onToggle: toggle, onJoin: (a: Alarm, on: boolean) => { void join(a, on); }, busy: part.busy, now,
  };

  return (
    <>
      {/* The title and its one action on the first line, the view below (design/web-v2 일정 목록). */}
      <div className="web-head">
        <div>
          <h1 id="sched-title" tabIndex={-1}>{t(route.title)}</h1>
        </div>
        <Button ref={newButton} variant="primary" icon="plus" onClick={() => openPeek('new')}>{t('web.newPersonal')}</Button>
      </div>
      <div className="sched-tools">
        <Segmented label={t('web.viewLabel')} value={mode} onChange={(v) => setViewParam(v === 'table' ? null : v, { replace: true })}
          options={[{ value: 'table', label: t('web.viewList') }, { value: 'calendar', label: t('web.viewWeek') }]} />
      </div>

      <section ref={setPanel} className="panel glass sched-panel" aria-labelledby="sched-title" aria-busy={loading || undefined} onFocus={onPanelFocus}>
        {data.alarms.status === 'error' && alarms === null ? (
          <LoadProblem failure={data.alarms.failure} onRetry={data.alarms.reload} />
        ) : loading ? (
          <p className="muted" role="status">{t('web.loading')}</p>
        ) : mode === 'calendar' ? (
          <WeekCalendar week={week} today={today} plan={weekPlan} alarms={alarmsById} groups={groups} f={f} showOff={showOff} onShowOff={setShowOff}
            onOpen={openPeek} onRetry={weekPlan.reload} now={now} />
        ) : empty ? (
          // No alarm yet: the reason and the one next step, in the place the list would be (design/web-v2 오류·빈 상태).
          <div className="empty-state">
            <p>{t('web.empty.alarms')}</p>
            <Button variant="primary" icon="plus" onClick={() => openPeek('new')}>{t('web.newPersonal')}</Button>
          </div>
        ) : asList ? <ScheduleList {...rowsProps} /> : <ScheduleTable {...rowsProps} />}
      </section>

      {/* web-simple: what the web can do and how to read the apply states are in the help (top bar), the table's “ⓘ” only. */}

      {peek !== null && edit ? (
        <Suspense fallback={null}><SchedulePeek api={api} userId={profile.userId} alarm={peekAlarm} group={peekAlarm?.definition.groupId ? groups.get(peekAlarm.definition.groupId) : undefined}
          edit={edit} f={f} view={view} online={online} saving={saving} ringHere={ringHere}
          onDraft={(draft) => setEdit((e) => (e ? { ...e, draft } : e))} onReset={() => setEdit((e) => (e ? { ...e, draft: e.start } : e))}
          onSave={savePeek} onToggleEnabled={(on) => peekAlarm && toggle(peekAlarm, on)} onRingSetup={() => navigate('/devices?ring=setup')} onClose={requestClose} now={now}
          onJoin={(on) => { if (peekAlarm) void join(peekAlarm, on); }} onRevoke={(type) => { if (peekAlarm) void revokeConsent(peekAlarm, type); }}
          onSound={(sound) => { if (peekAlarm) void setSound(peekAlarm, sound); }} onDelete={() => { if (peekAlarm) remove(peekAlarm); }}
          partBusy={peekAlarm ? part.busy.has(peekAlarm.definition.alarmId) : false} returnFallback={peekReturn} /></Suspense>
      ) : null}

      <Dialog open={asking !== null} role="alertdialog" onClose={() => setAsking(null)}
        title={asking ? t('da.title', { name: asking.definition.title.trim() || t('alarm.groupDefault') }) : ''} description={t('da.bodyGroup')}
        actions={<>
          <Button onClick={() => setAsking(null)}>{t('common.cancel')}</Button>
          <Button variant="danger-solid" onClick={() => { const a = asking; setAsking(null); if (a) remove(a, true); }}>{t('da.confirm')}</Button>
        </>} />

      <Dialog open={leaving !== null} role="alertdialog" onClose={() => setLeaving(null)} title={t('web.leave.title')}
        actions={<>
          <Button onClick={() => setLeaving(null)}>{t('web.leave.stay')}</Button>
          <Button variant="danger-solid" onClick={() => { const next = leaving; setLeaving(null); next?.go(); }}>{t('web.leave.discard')}</Button>
        </>} />

      {conflicted.current ? (
        <Suspense fallback={null}>
          <ConflictDialog conflict={conflict} f={f} online={online} saving={saving} onApply={(c) => { void applyConflict(c); }} onKeepLatest={keepLatest} onReedit={reedit} />
        </Suspense>
      ) : null}
    </>
  );
}

