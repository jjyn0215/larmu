import { useCallback, useEffect, useRef, useState } from 'react';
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

/** Load with stale-answer protection: a reload or unmount makes earlier answers drop. */
export function useLoad<T>(load: () => Promise<ApiResult<T>>, deps: readonly unknown[]): Loadable<T> & { reload(): void } {
  const [state, setState] = useState<{ deps: readonly unknown[]; loaded: Loadable<T> }>({ deps, loaded: { status: 'loading' } });
  const run = useRef(0);
  const loadRef = useRef(load);
  loadRef.current = load;
  const depsNow = useRef(deps);
  depsNow.current = deps;
  const reload = useCallback(() => {
    const id = ++run.current;
    const asked = depsNow.current;
    loadRef.current().then((result) => {
      if (id !== run.current) return;
      setState({ deps: asked, loaded: result.ok ? { status: 'ok', value: result.value } : { status: 'error', failure: result } });
    });
  }, []);
  useEffect(() => {
    setState({ deps, loaded: { status: 'loading' } });
    reload();
    return () => { run.current++; };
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

export interface ScheduleData {
  alarms: Loadable<Alarm[]> & { reload(): void };
  groups: Loadable<Group[]> & { reload(): void };
  /** The next seven days from now (server default window), for “next ring”. */
  plan: Loadable<SchedulePlan> & { reload(): void };
}

export function useScheduleData(api: ApiClient, view: ViewQuery): ScheduleData {
  // The language too: the server writes the labels in it (i18n S2), so a language change reads the plan again.
  const viewKey = `${view.displayZoneId}|${view.formatLocale}|${view.hourCycle}|${view.uiLanguage}`;
  const alarms = useLoad(() => loadAlarms(api), [api]);
  const groups = useLoad(async () => {
    const result = await api.groups();
    return result.ok ? { ...result, value: result.value.groups } : result;
  }, [api]);
  const plan = useLoad(() => fetchPlan(api, view), [api, viewKey]);
  return { alarms, groups, plan };
}
