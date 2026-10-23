import { describe, expect, it } from 'vitest';
import { ApiClient, PAGING_STALLED, USER_MISMATCH } from './client';
import { fetchPlan, fetchRingPlan, serverClockOffsetMs } from './plans';
import { USER, fakeFetch, ringItem, ringPage } from './testing';

const OTHER = '99999999-9999-4999-8999-999999999999';

describe('fetchRingPlan', () => {
  it('[L1] reports the first page’s round trip (the one whose serverNow is kept), not the whole paging', async () => {
    const { fetcher } = fakeFetch((r) => (r.query.from === undefined
      ? { body: ringPage(USER, '5', '2026-10-20T05:50:00Z', '2026-10-20T07:00:00Z', true, []) }
      : { body: ringPage(USER, '6', '2026-10-20T07:00:00Z', '2026-10-22T06:50:00Z', false, []) }));
    let clock = 1_000;
    const now = () => (clock += 100); // every reading is 100 ms later
    const timings: [number, number][] = [];
    await fetchRingPlan(new ApiClient({ fetch: fetcher }), USER, {}, { now, onFirstPage: (sent, received) => timings.push([sent, received]) });
    expect(timings).toEqual([[1_100, 1_200]]);
  });

  it('follows a truncated page at once with from = to and merges (s1-verification 12.6 M1)', async () => {
    // 06:50: 150 past 06:00 occurrences fill the cap; 07:00 must not wait until 07:00.
    const { fetcher, seen } = fakeFetch((r) => {
      if (r.query.from === undefined) return { body: ringPage(USER, '5', '2026-10-20T05:50:00Z', '2026-10-20T07:00:00Z', true, [ringItem('o1', '2026-10-20T06:00:00Z')]) };
      if (r.query.from === '2026-10-20T07:00:00Z') return { body: ringPage(USER, '6', '2026-10-20T07:00:00Z', '2026-10-20T08:00:00Z', true, [ringItem('o2', '2026-10-20T07:00:00Z')]) };
      return { body: ringPage(USER, '7', '2026-10-20T08:00:00Z', '2026-10-22T06:50:00Z', false, [ringItem('o3', '2026-10-21T07:00:00Z', { remoteStopped: { type: 'DISMISS' } })]) };
    });
    const result = await fetchRingPlan(new ApiClient({ fetch: fetcher }), USER, { displayZoneId: 'Asia/Seoul' });
    expect(result.ok).toBe(true);
    if (!result.ok) return;
    expect(result.value.items.map((i) => i.occurrenceId)).toEqual(['o1', 'o2', 'o3']);
    expect(result.value.cursor).toBe('5'); // SSE resumes after the FIRST page's cursor
    expect([result.value.from, result.value.to, result.value.truncated]).toEqual(['2026-10-20T05:50:00Z', '2026-10-22T06:50:00Z', false]);
    expect(result.value.items[2].remoteStopped).toEqual({ type: 'DISMISS' });
    expect(seen.map((r) => r.query)).toEqual([
      { displayZoneId: 'Asia/Seoul' },
      { displayZoneId: 'Asia/Seoul', from: '2026-10-20T07:00:00Z' },
      { displayZoneId: 'Asia/Seoul', from: '2026-10-20T08:00:00Z' },
    ]);
  });

  it('keeps the caller’s window end on every follow-up', async () => {
    const { fetcher, seen } = fakeFetch((r) => r.query.from === '2026-10-20T07:00:00Z'
      ? { body: ringPage(USER, '2', '2026-10-20T07:00:00Z', '2026-10-21T00:00:00Z', false, []) }
      : { body: ringPage(USER, '1', '2026-10-20T06:00:00Z', '2026-10-20T07:00:00Z', true, [ringItem('o1', '2026-10-20T06:00:00Z')]) });
    await fetchRingPlan(new ApiClient({ fetch: fetcher }), USER, { from: '2026-10-20T06:00:00Z', to: '2026-10-21T00:00:00Z' });
    expect(seen.map((r) => r.query.to)).toEqual(['2026-10-21T00:00:00Z', '2026-10-21T00:00:00Z']);
  });

  it('drops a plan for another account, on any page, and stops a page that does not move', async () => {
    const other = fakeFetch(() => ({ body: ringPage(OTHER, '1', '2026-10-20T06:00:00Z', '2026-10-20T08:00:00Z', false, [ringItem('o1', '2026-10-20T07:00:00Z')]) }));
    expect(await fetchRingPlan(new ApiClient({ fetch: other.fetcher }), USER)).toMatchObject({ ok: false, kind: 'REAUTH', code: USER_MISMATCH });
    let n = 0;
    const switched = fakeFetch(() => ({ body: ringPage(n++ === 0 ? USER : OTHER, '1', '2026-10-20T06:00:00Z', '2026-10-20T07:00:00Z', n === 1, []) }));
    expect(await fetchRingPlan(new ApiClient({ fetch: switched.fetcher }), USER)).toMatchObject({ ok: false, code: USER_MISMATCH });
    const stuck = fakeFetch(() => ({ body: ringPage(USER, '1', '2026-10-20T06:00:00Z', '2026-10-20T06:00:00Z', true, []) }));
    expect(await fetchRingPlan(new ApiClient({ fetch: stuck.fetcher }), USER)).toMatchObject({ ok: false, code: PAGING_STALLED });
    expect(stuck.seen).toHaveLength(1);
    const down = fakeFetch(() => ({ status: 503, body: { code: 'UNAVAILABLE', messageKey: 'x', requestId: 'r' } }));
    expect(await fetchRingPlan(new ApiClient({ fetch: down.fetcher }), USER)).toMatchObject({ ok: false, kind: 'BACKOFF', status: 503 });
  });
});

describe('fetchPlan and the server clock', () => {
  it('merges a truncated /plan the same way', async () => {
    const page = (from: string, to: string, truncated: boolean, id: string) => ({
      displayZoneId: 'Asia/Seoul', formatLocale: 'ko-KR', hourCycle: 'H23', from, to, generatedAt: '2026-10-20T00:00:00Z', truncated,
      items: [{ occurrenceId: id, alarmId: 'a', scheduleVersion: '1', plannedAt: from, alarmLocalDate: '2026-10-20', displayLocalDate: '2026-10-20', localLabel: '07:00' }],
    });
    const { fetcher } = fakeFetch((r) => ({ body: r.query.from === '2026-10-23T00:00:00Z'
      ? page('2026-10-23T00:00:00Z', '2026-11-19T00:00:00Z', false, 'b') : page('2026-10-20T00:00:00Z', '2026-10-23T00:00:00Z', true, 'a') }));
    const result = await fetchPlan(new ApiClient({ fetch: fetcher }), { from: '2026-10-20T00:00:00Z', to: '2026-11-19T00:00:00Z' });
    expect(result.ok && result.value.items.map((i) => i.occurrenceId)).toEqual(['a', 'b']);
    expect(result.ok && result.value.to).toBe('2026-11-19T00:00:00Z');
  });

  it('corrects the clock from serverNow by half the round trip', () => {
    const sent = Date.parse('2026-10-20T06:50:00.000Z');
    expect(serverClockOffsetMs('2026-10-20T06:50:03.100Z', sent, sent + 200)).toBe(3_000);
  });
});
