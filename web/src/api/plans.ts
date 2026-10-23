import type { ApiClient, ApiResult } from './client';
import { PAGING_STALLED, USER_MISMATCH } from './client';
import type { RingPlan, SchedulePlan, ViewQuery } from './schemas';

/** Enough for any truncated window (the server always moves forward by at least one instant); only stops a stuck server. */
export const MAX_PAGES = 64;

type Window = { from?: string; to?: string } & ViewQuery;

/**
 * S1-c `/ring-plan` for the signed-in account [expectedUserId]. A truncated page is followed AT ONCE with `from = to` (and the
 * caller's original `to`) until it is complete — waiting until `to` would keep past occurrences in front of the next ones —
 * and the pages are merged. The merged plan keeps the FIRST page's `cursor` (SSE resumes after it), `serverNow` and
 * `generatedAt`. A page about another account drops everything (USER_MISMATCH: the session changed in another tab).
 */
export async function fetchRingPlan(api: ApiClient, expectedUserId: string, window: Window = {},
  timing: { now?: () => number; onFirstPage?(sentAtMs: number, receivedAtMs: number): void } = {}): Promise<ApiResult<RingPlan>> {
  let head: RingPlan | undefined;
  const items: RingPlan['items'] = [];
  let from = window.from;
  const now = timing.now ?? (() => Date.now());
  for (let page = 0; page < MAX_PAGES; page++) {
    const sent = page === 0 ? now() : 0;
    const result = await api.ringPlanPage({ ...window, from });
    // The merged plan keeps the first page's serverNow: the clock offset is measured around that page only (review L1).
    if (page === 0) timing.onFirstPage?.(sent, now());
    if (!result.ok) return result;
    const plan = result.value;
    if (plan.userId !== expectedUserId) return { ok: false, status: null, kind: 'REAUTH', code: USER_MISMATCH };
    head ??= plan;
    items.push(...plan.items);
    if (!plan.truncated) return { ok: true, status: result.status, replayed: false, value: { ...head, to: plan.to, truncated: false, items } };
    if (Date.parse(plan.to) <= Date.parse(plan.from)) break;
    from = plan.to;
  }
  return { ok: false, status: null, kind: 'BACKOFF', code: PAGING_STALLED };
}

/** G11 `/plan` (≤31 days), followed and merged the same way. */
export async function fetchPlan(api: ApiClient, window: Window = {}): Promise<ApiResult<SchedulePlan>> {
  let head: SchedulePlan | undefined;
  const items: SchedulePlan['items'] = [];
  let from = window.from;
  for (let page = 0; page < MAX_PAGES; page++) {
    const result = await api.planPage({ ...window, from });
    if (!result.ok) return result;
    const plan = result.value;
    head ??= plan;
    items.push(...plan.items);
    if (!plan.truncated) return { ok: true, status: result.status, replayed: false, value: { ...head, to: plan.to, truncated: false, items } };
    if (Date.parse(plan.to) <= Date.parse(plan.from)) break;
    from = plan.to;
  }
  return { ok: false, status: null, kind: 'BACKOFF', code: PAGING_STALLED };
}

/**
 * Offset to add to `Date.now()` for server time, from a plan's `serverNow` and when the request was sent/answered (half the
 * round trip assumed each way). The web rings and stamps `clientActionAt` with the corrected clock (S1-c).
 */
export function serverClockOffsetMs(serverNow: string, sentAtMs: number, receivedAtMs: number): number {
  return Date.parse(serverNow) - (sentAtMs + receivedAtMs) / 2;
}
