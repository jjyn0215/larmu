import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { fetchPlan, newIdempotencyKey, type Alarm, type SchedulePlan } from '../api';
import { useI18n } from '../i18n/I18nProvider';
import { apiLanguage } from '../i18n/languages';
import { useShellStatus } from '../layout/shellStatus';
import { useToast } from '../layout/Toaster';
import { participationOf, useParticipationActions } from '../participation/participation';
import { useIsMobileBrowser } from '../platform/media';
import { isOnline, useOnline } from '../platform/online';
import { leaveFreely, setLeaveGuard, useSearchParam } from '../router/router';
import { useProfile, useSession } from '../session/SessionProvider';
import { announceAlarmsChanged, useAlarmsChangedElsewhere } from './alarmSync';
import type { Conflict } from './ConflictDialog';
import { blankContent, contentOf, ruleOf, sameContent, type Content } from './content';
import { nextByAlarm, useAlarmDevices, useLoad, useScheduleData } from './data';
import { addDays, isoDayOf, makeFormats } from './format';
import { isSpent, onAgain, openedContent, scheduledFor, wallInstant } from './once';
import type { PeekEdit } from './SchedulePeek';
import { usePeek } from './usePeek';

/** By wall time, then by title in the language shown (docs/i18n-plan.md 2.5: the collation of the UI language, not the browser's). */
const byTime = (collator: Intl.Collator) => (a: Alarm, b: Alarm) =>
  a.definition.schedule.localTime.localeCompare(b.definition.schedule.localTime) || collator.compare(a.definition.title, b.definition.title);

/** The peek for [a]: the server's content as the base; a one-time alarm whose time went by opens off, as shown (DI-05). */
export const freshEdit = (a: Alarm): PeekEdit => {
  const start = openedContent(a, Date.now());
  return { alarmId: a.definition.alarmId, base: contentOf(a), baseRevision: a.definition.revision, draft: start, start };
};

/** Plain date at 00:00 UTC as an instant: a window edge wide enough for any display zone (±14 h). */
const utcMidnight = (date: string) => `${date}T00:00:00Z`;

export type SchedulesState = ReturnType<typeof useSchedules>;

/**
 * The schedules screen's logic (web v4 plan 3.1: one hook for the old page and the v4 screen): the server's projection
 * (`/alarms`, `/plan` with the account's display zone, locale and hour cycle) with this page's writes on top, the minute
 * clock, the list ⇄ week view and its week, the peek (`?peek=<id|new>`) and its working copy with the unsaved-changes guard,
 * the CAS writes made only online (save, on/off, join, consent revoke, sound), the 409 comparison, and delete with undo.
 * The web computes no occurrence.
 */
export function useSchedules(routePath: string, { fromToday = false }: {
  /**
   * The plan from today's 00:00 in the display zone (not the server's default, now): today's rings that already went by too
   * (the v4 today band and inspector). The next rings are the same either way (nextByAlarm skips what went by).
   */
  fromToday?: boolean;
} = {}) {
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
  // A minute tick keeps “today”, “in 50 minutes” and past/next current.
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 60_000);
    return () => clearInterval(timer);
  }, []);
  const today = f.today(now);
  const planWindow = useCallback(() => ({
    from: new Date(wallInstant(f.today(), '00:00', profile.displayZoneId)).toISOString(),
    to: new Date(Date.now() + 7 * 86_400_000).toISOString(),
  }), [f, profile.displayZoneId]);
  const data = useScheduleData(api, view, fromToday ? planWindow : undefined, fromToday ? today : '');

  // The loaded list with the answers of this page's own writes on top (data.ts useAlarmList: kept over reads asked before them).
  const listed = data.alarms.status === 'ok' ? data.alarms.value : null;
  const alarms = useMemo(() => (listed ? [...listed].sort(order) : null), [listed, order]);
  const alarmsById = useMemo(() => new Map((alarms ?? []).map((a) => [a.definition.alarmId, a])), [alarms]);
  const { upsert, drop } = data.alarms;
  const groups = useMemo(() => new Map((data.groups.status === 'ok' ? data.groups.value : []).map((g) => [g.groupId, g])), [data.groups]);
  const next = useMemo(() => nextByAlarm(data.plan.status === 'ok' ? data.plan.value : undefined, now), [data.plan, now]);
  const ids = useMemo(() => (alarms ?? []).map((a) => a.definition.alarmId), [alarms]);
  const deviceState = useAlarmDevices(api, ids);

  const [viewParam, setViewParam] = useSearchParam('view');
  const mode: 'table' | 'calendar' = viewParam === 'calendar' ? 'calendar' : 'table';
  const setMode = useCallback((v: 'table' | 'calendar') => setViewParam(v === 'table' ? null : v, { replace: true }), [setViewParam]);
  const [showOff, setShowOff] = useState(false);
  /** Weeks away from this one (the v4 week moves; the old page's stays on this week). */
  const [weekShift, setWeekShift] = useState(0);
  /** Another week ([by] weeks on, back with a negative), or this week again with 0. */
  const moveWeek = useCallback((by: number) => setWeekShift((w) => (by === 0 ? 0 : w + by)), []);
  const weekStart = addDays(today, -((isoDayOf(today) - f.week[0] + 7) % 7) + 7 * weekShift);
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
  /** Alarms deleted from this page: their peek closes without “this alarm is gone”. */
  const deletedHere = useRef(new Set<string>());
  /** What a new alarm opens with besides the blank one (the v4 week: the day and time pressed). */
  const newSeed = useRef<Partial<Content> | null>(null);
  const seeded = (): PeekEdit => {
    const blank = { ...blankContent(profile.displayZoneId, today), ...newSeed.current };
    return { alarmId: null, base: blank, baseRevision: null, draft: blank, start: blank };
  };
  useEffect(() => {
    if (peek === null) { setEdit(null); newSeed.current = null; return; }
    if (peek === 'new') {
      setEdit((e) => (e && e.alarmId === null ? e : seeded()));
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
      return freshEdit(alarm);
    });
  }, [peek, alarmsById]);
  /**
   * A new alarm's group (web v4 editor): one I own or administer, or null — personal (the old page makes personal ones only).
   * A new alarm opened again starts personal.
   */
  const [newGroup, setNewGroup] = useState<string | null>(null);
  useEffect(() => { if (peek !== 'new') setNewGroup(null); }, [peek]);
  /** The groups a new alarm can go to: mine to manage, not closed. */
  const manageable = useMemo(() => [...groups.values()].filter((g) => !g.archived && (g.role === 'OWNER' || g.role === 'ADMIN')), [groups]);
  const setDraft = useCallback((draft: Content) => setEdit((e) => (e ? { ...e, draft } : e)), []);
  /**
   * A new alarm, opened with [seed] over the blank one (a day and a time): saved as it opens. A new one already open starts
   * again from the seed unless it was changed.
   */
  const openNew = useCallback((seed?: Partial<Content>) => {
    newSeed.current = seed ?? null;
    if (peek !== 'new') { openPeek('new'); return; }
    setEdit((e) => (e && e.alarmId === null && !sameContent(e.draft, e.start) ? e : seeded()));
  }, [peek, openPeek, profile.displayZoneId, today]);
  const resetDraft = useCallback(() => setEdit((e) => (e ? { ...e, draft: e.start } : e)), []);

  /**
   * Unsaved changes in the peek (step 3 carried over, design/web-v2 일정 피크 “이탈 확인”): closing it, opening another alarm,
   * another page, Back, or closing the browser tab asks first. “계속 편집” keeps everything as it was.
   */
  const dirty = peek !== null && edit !== null && (!sameContent(edit.draft, edit.start) || (peek === 'new' && newGroup !== null));
  const dirtyRef = useRef(dirty);
  dirtyRef.current = dirty;
  const [leaving, setLeaving] = useState<{ go(): void } | null>(null);
  useEffect(() => {
    if (!dirty) return;
    const off = setLeaveGuard({
      blocks: (to) => to.pathname !== routePath || new URLSearchParams(to.search).get('peek') !== peek,
      ask: (go) => setLeaving({ go }),
    });
    const onUnload = (e: BeforeUnloadEvent) => { e.preventDefault(); e.returnValue = ''; };
    window.addEventListener('beforeunload', onUnload);
    return () => { off(); window.removeEventListener('beforeunload', onUnload); };
  }, [dirty, peek, routePath]);
  /** The peek's close (button, Esc, the scrim): asked here, so its history entry stays as it was when the person keeps editing. */
  const requestClose = useCallback(() => {
    if (dirtyRef.current) setLeaving({ go: () => leaveFreely(closePeek) });
    else closePeek();
  }, [closePeek]);
  /** “계속 편집”: nothing changes. */
  const stay = useCallback(() => setLeaving(null), []);
  /** “변경 버리기”: where the person was going. */
  const discard = useCallback(() => { const go = leaving; setLeaving(null); go?.go(); }, [leaving]);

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
    const group = alarm ? null : newGroup;
    const signature = JSON.stringify([alarm?.definition.alarmId ?? 'new', baseRevision, c, ...(group ? [group] : [])]);
    setSaving(true);
    try {
      const result = alarm
        ? await api.updateAlarm(alarm.definition.alarmId, { title: c.title, schedule: ruleOf(c), baseRevision: baseRevision ?? alarm.definition.revision }, keyFor(signature))
        : await api.createAlarm(group ? { scope: 'GROUP', groupId: group, title: c.title, schedule: ruleOf(c) } : { scope: 'PERSONAL', title: c.title, schedule: ruleOf(c) }, keyFor(signature));
      if (result.ok) {
        const saved = result.value;
        afterWrite(saved);
        if (!alarm) { pendingEdit.current = freshEdit(saved); leaveFreely(() => openPeek(saved.definition.alarmId)); } // saved: the new alarm's peek
        else setEdit((e) => (e && e.alarmId === saved.definition.alarmId && (toggle === undefined || sameContent(e.draft, e.start)) ? freshEdit(saved) : e));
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
  /** My snooze length for it (5, 10 or 15 minutes; a participation write, on all my devices). */
  const setSnooze = async (alarm: Alarm, minutes: number) => {
    const updated = await part.setSnooze(alarm, minutes);
    if (updated) { upsert(updated); announceAlarmsChanged(); }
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
    setEdit((e) => (e && e.alarmId === conflict.alarmId ? freshEdit(latest) : e));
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
        // Bound to the account that deleted it (Codex H1): another account signed in, or none, and the toast goes (Toaster).
        const owner = profile.userId;
        toast.show(t('da.toast'), { label: t('snack.undo'), owner, run: () => { void restore(alarm, owner); } });
      } finally {
        setSaving(false);
      }
    })();
  };
  /** The group alarm asked about: deleted (the dialog's “삭제”). */
  const confirmRemove = () => { const a = asking; setAsking(null); if (a) remove(a, true); };
  /**
   * 실행 취소 of a personal delete: the same rule, title, sound and snooze, as a new alarm (shared TodayViewModel.undo) — only in
   * the account that deleted it, [owner] (Codex H1). The cookie is the browser's: another tab may have signed in as someone else
   * before this one heard of it, at any moment until the request arrives — so the requests name [owner] and the server makes
   * nothing when the session they carry is another account's (409 ACCOUNT_MISMATCH, also on a repeat after a renewed CSRF token).
   */
  const restore = async (alarm: Alarm, owner: string) => {
    const failed = () => toast.show(t('app.undoFailed'));
    if (!isOnline()) { failed(); return; }
    const before = contentOf(alarm);
    const made = await api.createAlarm({ scope: 'PERSONAL', title: before.title, schedule: ruleOf(before) }, newIdempotencyKey(), { expectUser: owner });
    if (!made.ok) { if (made.kind !== 'REAUTH') failed(); return; }
    let saved = made.value;
    const was = participationOf(alarm);
    const now = participationOf(saved);
    if (was.snoozeMinutes !== now.snoozeMinutes || (was.sound ?? null) !== (now.sound ?? null)) {
      const p = await api.setParticipation(saved.definition.alarmId, {
        optedIn: true, snoozeMinutes: was.snoozeMinutes, dismissScope: now.dismissScope, snoozeScope: now.snoozeScope,
        allowRemoteDismiss: now.allowRemoteDismiss, allowRemoteSnooze: now.allowRemoteSnooze, baseRevision: now.revision,
        ...(was.sound ? { sound: was.sound } : {}),
      }, newIdempotencyKey(), { expectUser: owner });
      if (p.ok) saved = { ...saved, participation: p.value };
      else failed(); // the alarm is back; only its sound or snooze length is the default
    }
    afterWrite(saved);
  };

  const peekAlarm = edit?.alarmId ? alarmsById.get(edit.alarmId) ?? null : null;
  const ringHere: 'on' | 'off' | 'hidden' = mobile ? 'hidden' : shell.ringEnabled && shell.notificationPermission === 'granted' ? 'on' : 'off';
  const loading = data.alarms.status === 'loading' && alarms === null;
  const empty = alarms !== null && alarms.length === 0;

  return {
    api, profile, f, view, online, now, data, alarms, alarmsById, groups, next, deviceState,
    mode, setMode, showOff, setShowOff, today, week, weekPlan, weekShift, moveWeek,
    peek, openPeek, openNew, edit, setDraft, resetDraft, peekAlarm, dirty, leaving, requestClose, stay, discard, newGroup, setNewGroup, manageable,
    saving, conflict, conflicted: conflicted.current, savePeek, toggle, join, revokeConsent, setSound, setSnooze, part, keepLatest, applyConflict, reedit,
    asking, setAsking, remove, confirmRemove, ringHere, loading, empty,
  };
}
