/** Test double for `fetch`: records each request and answers from [answer]. Used by the `*.test.ts` files only. */
export type Seen = { method: string; path: string; query: Record<string, string>; headers: Record<string, string>; body: unknown; credentials?: RequestCredentials };

export type Answer = { status?: number; body?: unknown; headers?: Record<string, string> } | 'offline';

export function fakeFetch(answer: (seen: Seen) => Answer) {
  const seen: Seen[] = [];
  const fetcher = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(String(input), 'https://larmu.test');
    const request: Seen = {
      method: init?.method ?? 'GET', path: url.pathname.replace(/^\/api\/v1/, ''), query: Object.fromEntries(url.searchParams),
      headers: { ...(init?.headers as Record<string, string>) }, body: init?.body === undefined ? undefined : JSON.parse(String(init.body)),
      credentials: init?.credentials,
    };
    seen.push(request);
    const a = answer(request);
    if (a === 'offline') throw new TypeError('Failed to fetch');
    const status = a.status ?? 200;
    const text = a.body === undefined ? '' : typeof a.body === 'string' ? a.body : JSON.stringify(a.body);
    return new Response(status === 204 ? null : text, { status, headers: { 'Content-Type': 'application/json', ...a.headers } });
  }) as typeof fetch;
  return { fetcher, seen };
}

export const USER = '11111111-1111-4111-8111-111111111111';
export const ALARM = '7c9e6679-7425-40de-944b-e07fc1f90ae7';
export const OCCURRENCE = '44444444-4444-4444-8444-444444444444';

export const error = (code: string) => ({ code, messageKey: `error.${code}`, requestId: 'r-1' });

export function ringItem(id: string, plannedAt: string, extra: Record<string, unknown> = {}) {
  return {
    occurrenceId: id, alarmId: ALARM, scheduleVersion: '1', plannedAt, expiresAt: plannedAt, lateRingUntil: plannedAt, title: 'Wake', scope: 'PERSONAL',
    localLabel: '07:00', ownState: 'NONE', snoozeCount: 0, remoteSnoozeCount: 0, memberRevision: '4', snoozeMinutes: 9, dismissScope: 'SELF_DEVICES',
    snoozeScope: 'SELF_DEVICES', ...extra,
  };
}

export function ringPage(userId: string, cursor: string, from: string, to: string, truncated: boolean, items: unknown[]) {
  return { userId, serverNow: '2026-10-20T06:50:00Z', generatedAt: '2026-10-20T06:50:00Z', cursor, from, to, truncated, items };
}
