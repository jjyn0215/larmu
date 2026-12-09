import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { fetchPlan, type ApiClient, type ApiResult } from '../api';
import type { Alarm, Group, SchedulePlan, ViewQuery } from '../api';
import type { z } from 'zod';
import type { schemas } from '../api';

export type AlarmDeviceList = z.infer<typeof schemas.AlarmDeviceList>;
export type ApplyState = z.infer<typeof schemas.ApplyState>;
export type PlanItem = SchedulePlan['items'][number];

/** Server apply state (G1) → the design's status words (st.*). The web has no outbox, so no “queued”. */
export type ApplyKind = 'saved' | 'delivered' | 'applied' | 'failed' | 'off' | 'unknown';
export const APPLY_KIND: Record<ApplyState, ApplyKind> = { PENDING: 'saved', SENT: 'delivered', APPLIED: 'applied', FAILED: 'failed', OFF: 'off', UNKNOWN: 'unknown' };
/** Worst first; “not confirmed yet” ranks above applied so a row never claims more than the server knows. */
const RANK: Record<ApplyKind, number> = { failed: 6, saved: 5, delivered: 4, unknown: 3, applied: 2, off: 1 };

/** One status for a table row: the worst device, `off` only when every device is off, null without alarm devices. */
export function applySummary(list: AlarmDeviceList | undefined): ApplyKind | null {
  if (!list || list.devices.length === 0) return null;
  return list.devices.map((d) => APPLY_KIND[d.applyState]).reduce((a, b) => (RANK[b] > RANK[a] ? b : a));
}

export type Failure = Extract<ApiResult<unknown>, { ok: false }>;
export type Loadable<T> = { status: 'loading' } | { status: 'ok'; value: T } | { status: 'error'; failure: Failure };

const MAX_ALARM_PAGES = 40;

/** Every alarm the account can read (own personal + current groups), following the list cursor. */
export async function loadAlarms(api: ApiClient): Promise<ApiResult<Alarm[]>> {
  const all: Alarm[] = [];
  let cursor: string | undefined;
  for (let page = 0; page < MAX_ALARM_PAGES; page++) {
    const result = await api.alarms({ cursor, limit: 100 });
    if (!result.ok) return result;
    all.push(...result.value.alarms);
    if (!result.value.nextCursor) return { ok: true, status: result.status, replayed: false, value: all };
    cursor = result.value.nextCursor;
  }
  return { ok: false, status: null, kind: 'BACKOFF', code: 'PAGING_STALLED' };
}

/** First occurrence per alarm at or after [now] in a server plan (items come sorted by time). */
export function nextByAlarm(plan: SchedulePlan | undefined, now: number): Map<string, PlanItem> {
  const next = new Map<string, PlanItem>();
  for (const item of plan?.items ?? []) {
    if (Date.parse(item.plannedAt) < now || next.has(item.alarmId)) continue;
    next.set(item.alarmId, item);
  }
  return next;
}

/**
 * Load with stale-answer protection: a change of [deps] or unmount makes earlier answers drop. One read at a time (Codex M3): a
 * reload asked while one is in flight (the server's event and the tab coming back together) is not a second request beside it —
 * the read in flight is answered, then one more runs (it may have been asked before the change that called for the reload).
 */
export function useLoad<T>(load: () => Promise<ApiResult<T>>, deps: readonly unknown[]): Loadable<T> & { reload(): void } {
  const [state, setState] = useState<{ deps: readonly unknown[]; loaded: Loadable<T> }>({ deps, loaded: { status: 'loading' } });
  /** Bumped when the deps change and at unmount: answers asked before then drop. */
  const generation = useRef(0);
  /** The read in flight for the current deps, and whether a reload was asked meanwhile. */
  const flight = useRef<{ generation: number; again: boolean } | null>(null);
  const loadRef = useRef(load);
  loadRef.current = load;
  const depsNow = useRef(deps);
  depsNow.current = deps;
  const start = useRef(() => {
    const gen = generation.current;
    const asked = depsNow.current;
    const mine = { generation: gen, again: false };
    flight.current = mine;
    const settle = (loaded: Loadable<T> | null) => {
      if (gen !== generation.current) return;
      if (loaded) setState({ deps: asked, loaded });
      if (flight.current !== mine) return;
      flight.current = null;
      if (mine.again) start.current();
    };
    loadRef.current().then(
      (result) => settle(result.ok ? { status: 'ok', value: result.value } : { status: 'error', failure: result }),
      () => settle(null),
    );
  });
  const reload = useCallback(() => {
    const f = flight.current;
    if (f && f.generation === generation.current) { f.again = true; return; }
    start.current();
  }, []);
  useEffect(() => {
    flight.current = null;
    setState({ deps, loaded: { status: 'loading' } });
    start.current();
    return () => { generation.current++; flight.current = null; };
  }, deps);
  // A result belongs to what it was asked for: on the render where the deps change (another alarm in the peek) the last
  // one's answer is not shown as this one's — it is loading (step 3 review: a failed device must not open another alarm's fold).
  const current: Loadable<T> = sameDeps(state.deps, deps) ? state.loaded : { status: 'loading' };
  return { ...current, reload };
}

const sameDeps = (a: readonly unknown[], b: readonly unknown[]) => a.length === b.length && a.every((x, i) => Object.is(x, b[i]));

/**
 * Apply state per alarm (`GET /alarms/{id}/devices`), fetched a few at a time for the rows on screen and refreshed one by
 * one after a save. Missing entries mean “still loading”.
 */
export function useAlarmDevices(api: ApiClient, alarmIds: readonly string[]): { devices: ReadonlyMap<string, AlarmDeviceList>; refresh(alarmId: string): void } {
  const [devices, setDevices] = useState<ReadonlyMap<string, AlarmDeviceList>>(new Map());
  const live = useRef(true);
  useEffect(() => { live.current = true; return () => { live.current = false; }; }, []);
  const fetchOne = useCallback(async (alarmId: string) => {
    const result = await api.alarmDevices(alarmId);
    if (!live.current || !result.ok) return;
    setDevices((m) => new Map(m).set(alarmId, result.value));
  }, [api]);
  const key = alarmIds.join(',');
  useEffect(() => {
    let cancelled = false;
    const queue = [...alarmIds];
    const worker = async () => {
      for (let id = queue.shift(); id !== undefined && !cancelled; id = queue.shift()) await fetchOne(id);
    };
    void Promise.all([worker(), worker(), worker(), worker()]);
    return () => { cancelled = true; };
  }, [key, fetchOne]);
  return { devices, refresh: (alarmId) => { void fetchOne(alarmId); } };
}

/** A write of this page, answered by the server at [at] (`clock`): the alarm as saved, or null for one deleted here. */
export interface LocalWrite { alarm: Alarm | null; at: number }

/** Orders reads asked and writes answered in this page (one counter for both). */
let ticks = 0;
const clock = () => ++ticks;

/**
 * The loaded list with this page's writes on top: each write answered after the read was ASKED stays over it (that read may
 * have been made before the write — Codex M3: a reload's list must not bring back what a save or a delete just changed);
 * writes the read was asked after are in it already.
 */
export function withWrites(loaded: { alarms: Alarm[]; asked: number }, writes: ReadonlyMap<string, LocalWrite>): Alarm[] {
  const over = [...writes].filter(([, w]) => w.at > loaded.asked);
  if (!over.length) return loaded.alarms;
  const ids = new Set(over.map(([id]) => id));
  const list = loaded.alarms.filter((a) => !ids.has(a.definition.alarmId));
  for (const [, w] of over) if (w.alarm) list.push(w.alarm);
  return list;
}

export type AlarmList = Loadable<Alarm[]> & {
  reload(): void;
  /** The server's answer to a write here: shown at once and kept over reads asked before it. */
  upsert(alarm: Alarm): void;
  /** Deleted here: gone at once, and from reads asked before it. */
  drop(alarmId: string): void;
};

/**
 * Every alarm the account can read, with this page's own writes kept over older reads. Updates are functional (Codex M3): a
 * save answered after a reload still shows, whatever list the save started from.
 */
export function useAlarmList(api: ApiClient): AlarmList {
  const loaded = useLoad(async () => {
    const asked = clock();
    const result = await loadAlarms(api);
    return result.ok ? { ...result, value: { alarms: result.value, asked } } : result;
  }, [api]);
  const [writes, setWrites] = useState<ReadonlyMap<string, LocalWrite>>(new Map());
  const upsert = useCallback((alarm: Alarm) => {
    const at = clock();
    setWrites((m) => new Map(m).set(alarm.definition.alarmId, { alarm, at }));
  }, []);
  const drop = useCallback((alarmId: string) => {
    const at = clock();
    setWrites((m) => new Map(m).set(alarmId, { alarm: null, at }));
  }, []);
  const value = loaded.status === 'ok' ? loaded.value : null;
  // Writes a newer read already has are forgotten.
  useEffect(() => {
    if (!value) return;
    setWrites((m) => ([...m.values()].some((w) => w.at <= value.asked) ? new Map([...m].filter(([, w]) => w.at > value.asked)) : m));
  }, [value]);
  const list = useMemo(() => (value ? withWrites(value, writes) : null), [value, writes]);
  const { reload } = loaded;
  const failure = loaded.status === 'error' ? loaded.failure : null;
  return useMemo<AlarmList>(() => {
    if (list) return { status: 'ok', value: list, reload, upsert, drop };
    if (failure) return { status: 'error', failure, reload, upsert, drop };
    return { status: 'loading', reload, upsert, drop };
  }, [list, failure, reload, upsert, drop]);
}

export interface ScheduleData {
  alarms: AlarmList;
  groups: Loadable<Group[]> & { reload(): void };
  /** The next seven days from now (server default window), for “next ring”. */
  plan: Loadable<SchedulePlan> & { reload(): void };
}

/**
 * [window]: the `/plan` window, asked at each read (none: the server's own, now to 7 days on); [windowKey] changes when it
 * moves (the v4 screen's from today's 00:00: a new day reads it again).
 */
export function useScheduleData(api: ApiClient, view: ViewQuery, window?: () => { from: string; to: string }, windowKey = ''): ScheduleData {
  // The language too: the server writes the labels in it (i18n S2), so a language change reads the plan again.
  const viewKey = `${view.displayZoneId}|${view.formatLocale}|${view.hourCycle}|${view.uiLanguage}|${windowKey}`;
  const alarms = useAlarmList(api);
  const groups = useLoad(async () => {
    const result = await api.groups();
    return result.ok ? { ...result, value: result.value.groups } : result;
  }, [api]);
  const plan = useLoad(() => fetchPlan(api, { ...view, ...window?.() }), [api, viewKey]);
  return { alarms, groups, plan };
}
