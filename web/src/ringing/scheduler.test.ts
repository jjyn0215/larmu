import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiClient } from '../api';
import { error, fakeFetch, USER, type Answer, type Seen } from '../api/testing';
import type { RingDecision } from './ledger';
import { EVENTS_DEBOUNCE_MS, EVENTS_RETRY_MS, FIRST_READ_DEADLINE_MS, REFRESH_EVERY_MS, RingScheduler, type EventsHandlers } from './scheduler';
import { memoryRoundStore, type RoundStore } from './roundStore';
import { createTimerCore, TICK_MS } from './timerCore';

const MIN = 60_000;
const LOCAL_START = Date.parse('2026-10-20T21:50:00Z');
const iso = (t: number) => new Date(t).toISOString();

/** A ring-plan item in the server's shape (fields only — the web plans nothing). */
function item(id: string, plannedAt: number, extra: Record<string, unknown> = {}) {
  return {
    occurrenceId: id, alarmId: `a-${id}`, scheduleVersion: '1', plannedAt: iso(plannedAt), expiresAt: iso(plannedAt + 60 * MIN),
    lateRingUntil: iso(plannedAt + 10 * MIN), title: 'Wake', scope: 'PERSONAL', localLabel: '07:00', ownState: 'NONE', snoozeCount: 0,
    remoteSnoozeCount: 0, memberRevision: '1', snoozeMinutes: 5, dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES', ...extra,
  };
}

function setup(o: { skewMs?: number; items?: () => unknown[]; answer?: (s: Seen) => Answer | undefined; userId?: string;
  store?: RoundStore; epoch?: number; onFenced?(): void; hang?: () => boolean; wakeFirst?: boolean;
  sessionGeneration?: () => number; onSessionRevoked?(opened: number): void } = {}) {
  const rings: RingDecision[][] = [];
  const opened: { cursor: string; handlers: EventsHandlers; closed: boolean }[] = [];
  let mismatch = 0;
  const off = new Set<string>();
  let cursor = 10;
  const { fetcher, seen } = fakeFetch((s) => {
    const custom = o.answer?.(s);
    if (custom) return custom;
    const serverNow = Date.now() + (o.skewMs ?? 0);
    return { body: { userId: o.userId ?? USER, serverNow: iso(serverNow), generatedAt: iso(serverNow), cursor: String(cursor++), from: iso(serverNow - 60 * MIN),
      to: iso(serverNow + 48 * 60 * MIN), truncated: false, items: o.items?.() ?? [] } };
  });
  const doc = new EventTarget() as EventTarget & { visibilityState: DocumentVisibilityState };
  doc.visibilityState = 'visible';
  const win = new EventTarget();
  let serverChanges = 0;
  const scheduler = new RingScheduler({
    // [hang]: the request gets no answer at all (a half-open connection).
    api: new ApiClient({ fetch: ((input: RequestInfo | URL, init?: RequestInit) => (o.hang?.() ? new Promise(() => {}) : fetcher(input, init))) as typeof fetch }), userId: USER,
    // The real Worker core, in process: the message contract is the same.
    startTimer: (onMessage) => {
      const core = createTimerCore({ now: () => Date.now(), setTimeout: (fn, ms) => setTimeout(fn, ms), clearTimeout: (h) => clearTimeout(h as ReturnType<typeof setTimeout>),
        setInterval: (fn, ms) => setInterval(fn, ms), post: onMessage });
      return { post: (m) => core.receive(m), terminate: () => {} };
    },
    openEvents: (c, handlers) => { const e = { cursor: c, handlers, closed: false }; opened.push(e); return { close: () => { e.closed = true; } }; },
    isOff: (alarmId) => off.has(alarmId),
    onRing: (d) => rings.push(d),
    onAccountMismatch: () => { mismatch++; },
    doc: doc as unknown as Document, win: win as unknown as Window,
    store: o.store, epoch: o.epoch, onFenced: o.onFenced, wakeFirst: o.wakeFirst,
    sessionGeneration: o.sessionGeneration, onSessionRevoked: o.onSessionRevoked,
    onServerChange: () => { serverChanges++; },
  });
  const plans = () => seen.filter((r) => r.path === '/ring-plan').length;
  return { scheduler, rings, opened, seen, plans, off, doc, win, mismatch: () => mismatch, serverChanges: () => serverChanges };
}
const flush = async () => { await vi.advanceTimersByTimeAsync(0); };

describe('W8 scheduler (fake timers and Worker core; real background timing is the manual 6.1 table)', () => {
  beforeEach(() => { vi.useFakeTimers(); vi.setSystemTime(LOCAL_START); });
  afterEach(() => { vi.clearAllTimers(); vi.useRealTimers(); });

  it('rings on the server clock: a PC 3 minutes slow still rings at the server’s 07:00', async () => {
    const T0 = Date.parse('2026-10-20T22:00:00Z');
    const t = setup({ skewMs: 3 * MIN, items: () => [item('o1', T0)] }); // server is 3 minutes ahead
    t.scheduler.start();
    await flush();
    expect(t.plans()).toBe(1);
    expect(t.opened.map((e) => e.cursor)).toEqual(['10']); // SSE from the plan's cursor
    await vi.advanceTimersByTimeAsync(T0 - 3 * MIN - LOCAL_START - 1_000);
    expect(t.rings).toEqual([]);
    await vi.advanceTimersByTimeAsync(2_000);
    expect(t.rings.flat().map((d) => [d.occurrenceId, d.cycle, d.lateMinutes])).toEqual([['o1', 0, 0]]);
    t.scheduler.stop();
  });

  it('an answer about another account stops everything (W13 takes over)', async () => {
    const t = setup({ userId: '22222222-2222-4222-8222-222222222222', items: () => [item('o1', LOCAL_START + MIN)] });
    t.scheduler.start();
    await flush();
    expect(t.mismatch()).toBe(1);
    await vi.advanceTimersByTimeAsync(5 * MIN);
    expect(t.rings).toEqual([]);
    expect(t.plans()).toBe(1);
  });

  it('reads the plan again on SSE events (debounced), visibility, online and every 15 minutes', async () => {
    const t = setup();
    t.scheduler.start();
    await flush();
    const ev = t.opened[0].handlers;
    ev.onEnvelope(); ev.onEnvelope(); ev.onEnvelope();
    await vi.advanceTimersByTimeAsync(EVENTS_DEBOUNCE_MS);
    expect(t.plans()).toBe(2);
    expect(t.serverChanges(), 'the pages are told once too (web-check bug 6: a change made on the phone)').toBe(1);
    t.doc.dispatchEvent(new Event('visibilitychange'));
    await flush();
    expect(t.plans()).toBe(3);
    t.win.dispatchEvent(new Event('online'));
    await flush();
    expect(t.plans()).toBe(4);
    await vi.advanceTimersByTimeAsync(REFRESH_EVERY_MS + TICK_MS);
    expect(t.plans()).toBe(5);
    t.scheduler.stop();
  });

  it('an SSE stream that closed (401/410/429) is opened again from a fresh plan after 30 seconds', async () => {
    const t = setup();
    t.scheduler.start();
    await flush();
    t.opened[0].handlers.onClosed();
    await vi.advanceTimersByTimeAsync(EVENTS_RETRY_MS);
    expect(t.plans()).toBe(2);
    expect(t.opened.map((e) => e.cursor)).toEqual(['10', '11']);
    t.scheduler.stop();
  });

  it('[5th round] the stream\'s “revoked” is told to the session with the generation noted as that stream opened — not the one the tab is in when it says so', async () => {
    let generation = 3;
    const told: number[] = [];
    const t = setup({ sessionGeneration: () => generation, onSessionRevoked: (opened) => { told.push(opened); } });
    t.scheduler.start();
    await flush();
    generation = 4; // the tab is in another session by the time the old stream speaks
    t.opened[0].handlers.onRevoked('REPLACED_BY_NEW_WEB_SESSION');
    expect(told).toEqual([3]);
    expect(t.plans(), 'the session decides: no read of its own').toBe(1);
    // The next read opens a stream again, in the generation of then.
    await vi.advanceTimersByTimeAsync(REFRESH_EVERY_MS + TICK_MS);
    expect(t.opened).toHaveLength(2);
    t.opened[1].handlers.onRevoked();
    expect(told).toEqual([3, 4]);
    t.scheduler.stop();
  });

  it('after a sleep past the time it asks the server first: a phone dismiss meanwhile means no ring; otherwise it rings late', async () => {
    const T0 = LOCAL_START + 5 * MIN;
    let phoneDismissed = false;
    const t = setup({ items: () => [item('o1', T0, phoneDismissed ? { ownState: 'DISMISSED' } : {}), item('o2', T0)] });
    t.off.add('a-o2');
    t.scheduler.start();
    await vi.advanceTimersByTimeAsync(TICK_MS); // running: the Worker has ticked
    // The PC sleeps: no timers run, the clock jumps 4 minutes past the time; the phone was answered meanwhile.
    phoneDismissed = true;
    vi.setSystemTime(T0 + 4 * MIN);
    await vi.advanceTimersByTimeAsync(TICK_MS);
    expect(t.plans()).toBe(2);
    expect(t.rings).toEqual([]);
  });

  it('woken late inside the late window (no phone answer): rings once with the delay', async () => {
    const T0 = LOCAL_START + 5 * MIN;
    const t = setup({ items: () => [item('o1', T0)] });
    t.scheduler.start();
    await vi.advanceTimersByTimeAsync(TICK_MS);
    vi.setSystemTime(T0 + 4 * MIN);
    await vi.advanceTimersByTimeAsync(TICK_MS);
    expect(t.rings.flat().map((d) => [d.occurrenceId, d.lateMinutes])).toEqual([['o1', 4]]);
    await vi.advanceTimersByTimeAsync(2 * TICK_MS);
    expect(t.rings).toHaveLength(1);
    t.scheduler.stop();
  });

  it('offline: the last plan keeps ringing; the failed read is retried in a minute, not every tick', async () => {
    const T0 = LOCAL_START + 3 * MIN;
    let down = false;
    const t = setup({ items: () => [item('o1', T0)], answer: () => (down ? 'offline' : undefined) });
    t.scheduler.start();
    await flush();
    down = true;
    t.win.dispatchEvent(new Event('online')); // a read that fails
    await flush();
    const after = t.plans();
    await vi.advanceTimersByTimeAsync(3 * MIN);
    expect(t.rings.flat().map((d) => d.occurrenceId)).toEqual(['o1']);
    expect(t.plans() - after).toBeLessThanOrEqual(4); // about once a minute, not every 15-second tick
    t.scheduler.stop();
  });

  it('an alarm turned off here before its time does not ring', async () => {
    const T0 = LOCAL_START + 2 * MIN;
    const t = setup({ items: () => [item('o1', T0)] });
    t.scheduler.start();
    await flush();
    t.off.add('a-o1');
    t.scheduler.reevaluate();
    await vi.advanceTimersByTimeAsync(3 * MIN);
    expect(t.rings).toEqual([]);
    t.scheduler.stop();
  });

  it('a read answered 401 keeps the old plan (the session asks to sign in again)', async () => {
    let expired = false;
    const t = setup({ items: () => [item('o1', LOCAL_START + MIN)], answer: () => (expired ? { status: 401, body: error('UNAUTHENTICATED') } : undefined) });
    t.scheduler.start();
    await flush();
    expired = true;
    t.doc.dispatchEvent(new Event('visibilitychange'));
    await vi.advanceTimersByTimeAsync(2 * MIN);
    expect(t.rings.flat().map((d) => d.occurrenceId)).toEqual(['o1']);
    t.scheduler.stop();
  });

  it('[M1] woken by a sleep and the read fails: waits (retries each tick) instead of ringing from the old plan; a phone dismiss then wins', async () => {
    const T0 = LOCAL_START + 5 * MIN;
    let down = false;
    let phoneDismissed = false;
    const t = setup({ items: () => [item('o1', T0, phoneDismissed ? { ownState: 'DISMISSED' } : {})], answer: () => (down ? 'offline' : undefined) });
    t.scheduler.start();
    await vi.advanceTimersByTimeAsync(TICK_MS);
    down = true; // the network is not back yet after the sleep
    vi.setSystemTime(T0 + 4 * MIN);
    await vi.advanceTimersByTimeAsync(TICK_MS);
    expect(t.rings).toEqual([]); // not from the old plan right away
    phoneDismissed = true;
    down = false;
    await vi.advanceTimersByTimeAsync(TICK_MS); // the next retry reads it
    await vi.advanceTimersByTimeAsync(5 * MIN);
    expect(t.rings).toEqual([]);
    t.scheduler.stop();
  });

  it('[M1] the read keeps failing: rings from the old plan before its late window closes (a minute before lateRingUntil)', async () => {
    const T0 = LOCAL_START + 5 * MIN;
    let down = false;
    const t = setup({ items: () => [item('o1', T0)], answer: () => (down ? 'offline' : undefined) });
    t.scheduler.start();
    await vi.advanceTimersByTimeAsync(TICK_MS);
    down = true;
    vi.setSystemTime(T0 + 4 * MIN);
    await vi.advanceTimersByTimeAsync(TICK_MS);
    expect(t.rings).toEqual([]);
    await vi.advanceTimersByTimeAsync(4 * MIN + 30_000); // T0 + 8.75 min: still waiting
    expect(t.rings).toEqual([]);
    await vi.advanceTimersByTimeAsync(30_000); // past T0 + 9 min
    expect(t.rings.flat().map((d) => [d.occurrenceId, d.lateMinutes])).toEqual([['o1', 9]]);
    t.scheduler.stop();
  });

  it('[M1] the network coming back (online) during the wait reads at once', async () => {
    const T0 = LOCAL_START + 5 * MIN;
    let down = false;
    const t = setup({ items: () => [item('o1', T0)], answer: () => (down ? 'offline' : undefined) });
    t.scheduler.start();
    await vi.advanceTimersByTimeAsync(TICK_MS);
    down = true;
    vi.setSystemTime(T0 + 4 * MIN);
    await vi.advanceTimersByTimeAsync(TICK_MS);
    down = false;
    t.win.dispatchEvent(new Event('online'));
    await flush();
    expect(t.rings.flat().map((d) => d.occurrenceId)).toEqual(['o1']);
    t.scheduler.stop();
  });

  it('[M2] /ring-plan 403 RINGER_NOT_ENABLED (turned off elsewhere): stops, says so once, and reads no more', async () => {
    let off = false;
    let disabled = 0;
    const t = setup({ items: () => [item('o1', LOCAL_START + 30 * MIN)], answer: () => (off ? { status: 403, body: error('RINGER_NOT_ENABLED') } : undefined) });
    (t.scheduler as unknown as { deps: { onRingerDisabled(): void } }).deps.onRingerDisabled = () => { disabled++; };
    t.scheduler.start();
    await flush();
    off = true;
    t.doc.dispatchEvent(new Event('visibilitychange'));
    await flush();
    expect(disabled).toBe(1);
    const reads = t.plans();
    await vi.advanceTimersByTimeAsync(40 * MIN);
    expect(t.plans()).toBe(reads);
    expect(t.rings).toEqual([]);
  });

  it('[W11] the leader tab closes while ringing: the next leader continues that ring for the time left, not a new one', async () => {
    const T0 = LOCAL_START + 2 * MIN;
    const store = memoryRoundStore();
    const a = setup({ items: () => [item('o1', T0)], store, epoch: await store.acquireEpoch() });
    a.scheduler.start();
    await vi.advanceTimersByTimeAsync(3 * MIN);
    expect(a.rings.flat().map((d) => [d.occurrenceId, d.resumedFrom])).toEqual([['o1', undefined]]);
    a.scheduler.stop(); // the tab closed 1 minute into the ring
    const b = setup({ items: () => [item('o1', T0)], store, epoch: await store.acquireEpoch() });
    b.scheduler.start();
    await flush();
    await vi.advanceTimersByTimeAsync(1_000);
    expect(b.rings.flat().map((d) => [d.occurrenceId, d.resumedFrom])).toEqual([['o1', T0]]);
    b.scheduler.stop();
  });

  it('[W11] a reload after the ring ended (missed) does not ring that round again; the stored server until is not a new round', async () => {
    const T0 = LOCAL_START + 2 * MIN;
    const until = T0 + 20 * MIN;
    const store = memoryRoundStore();
    const a = setup({ items: () => [item('o1', T0)], store, epoch: await store.acquireEpoch() });
    a.scheduler.start();
    await vi.advanceTimersByTimeAsync(13 * MIN); // rang at T0, ended unanswered at T0 + 10
    expect(a.rings.flat()).toHaveLength(1);
    a.scheduler.stop();
    const items = () => [item('o1', T0, { ownState: 'SNOOZED', snoozeUntil: iso(until) })];
    const b = setup({ items, store, epoch: await store.acquireEpoch() });
    b.scheduler.start();
    await vi.advanceTimersByTimeAsync(MIN);
    expect(b.rings).toEqual([]);
    b.scheduler.stop();
    // Another reload before the until: the snooze round is already in the store, so the reload changes nothing; at until it rings once.
    const c = setup({ items, store, epoch: await store.acquireEpoch() });
    c.scheduler.start();
    await vi.advanceTimersByTimeAsync(until - Date.now() + 1_000);
    expect(c.rings.flat().map((d) => d.cycle)).toEqual([1]);
    c.scheduler.stop();
  });

  it('[W11] a reload without the network uses the cached plan (same database): the server clock, and per-alarm off still works', async () => {
    const SKEW = 3 * MIN; // the PC is 3 minutes slow
    const T0 = LOCAL_START + SKEW + 10 * MIN; // server time
    const store = memoryRoundStore();
    const a = setup({ skewMs: SKEW, items: () => [item('o1', T0), item('o2', T0 + 20 * MIN)], store, epoch: await store.acquireEpoch() });
    a.scheduler.start();
    await vi.advanceTimersByTimeAsync(MIN);
    a.scheduler.stop();
    expect(a.rings).toEqual([]);
    // Reloaded offline: no answer from the server; the cached plan's offset rings at the server's T0, not 3 minutes late.
    const b = setup({ answer: () => 'offline', store, epoch: await store.acquireEpoch() });
    b.scheduler.start();
    await flush();
    b.off.add('a-o2');
    b.scheduler.reevaluate(); // turned off here while offline: decided again from the cached plan
    await vi.advanceTimersByTimeAsync(T0 - SKEW - Date.now() + 1_000);
    expect(b.rings.flat().map((d) => d.occurrenceId)).toEqual(['o1']);
    await vi.advanceTimersByTimeAsync(25 * MIN);
    expect(b.rings.flat().map((d) => d.occurrenceId)).toEqual(['o1']);
    b.scheduler.stop();
    // A cache whose range ended is not used.
    const old = memoryRoundStore();
    const e = await old.acquireEpoch();
    await old.savePlan({ plan: { userId: USER, serverNow: iso(T0 - 50 * 60 * MIN), generatedAt: iso(T0 - 50 * 60 * MIN), cursor: '1', from: iso(T0 - 51 * 60 * MIN),
      to: iso(Date.now() - MIN), truncated: false, items: [] }, offset: 0, savedAt: T0 - 50 * 60 * MIN }, e);
    const c = setup({ answer: () => 'offline', store: old, epoch: e });
    c.scheduler.start();
    await flush();
    expect(c.scheduler.snapshot().size).toBe(0);
    c.scheduler.stop();
  });

  it('[W11 review H3] at start the read decides, not the cache: cached as scheduled, dismissed on the server meanwhile → no ring', async () => {
    const T0 = LOCAL_START + MIN;
    const store = memoryRoundStore();
    const a = setup({ items: () => [item('o1', T0)], store, epoch: await store.acquireEpoch() });
    a.scheduler.start();
    await flush();
    a.scheduler.stop();
    await vi.advanceTimersByTimeAsync(2 * MIN); // the tab was closed; o1 is due now; the phone dismissed it meanwhile
    const b = setup({ items: () => [item('o1', T0, { ownState: 'DISMISSED' })], store, epoch: await store.acquireEpoch() });
    b.scheduler.start();
    await vi.advanceTimersByTimeAsync(MIN);
    expect(b.rings).toEqual([]);
    b.scheduler.stop();
  });

  it('[W11 review H3] without an answer: a fresh cache rings at once; one no live leader kept (older than 16 min) waits like after a sleep', async () => {
    const T0 = LOCAL_START + MIN;
    const fresh = memoryRoundStore();
    const a = setup({ items: () => [item('o1', T0)], store: fresh, epoch: await fresh.acquireEpoch() });
    a.scheduler.start();
    await flush();
    a.scheduler.stop();
    await vi.advanceTimersByTimeAsync(2 * MIN);
    const b = setup({ answer: () => 'offline', store: fresh, epoch: await fresh.acquireEpoch() });
    b.scheduler.start();
    await flush();
    expect(b.rings.flat().map((d) => d.occurrenceId)).toEqual(['o1']); // reloaded offline a minute after its time: rings
    b.scheduler.stop();
    // The same cache, saved 20 minutes ago: the due round waits for a read until a minute before its late window closes.
    const old = memoryRoundStore();
    const T1 = Date.now() + 20 * MIN;
    const c = setup({ items: () => [item('o2', T1)], store: old, epoch: await old.acquireEpoch() });
    c.scheduler.start();
    await flush();
    c.scheduler.stop();
    await vi.advanceTimersByTimeAsync(T1 - Date.now() + MIN); // 20 minutes later, o2 a minute late, nothing saved since
    const d = setup({ answer: () => 'offline', store: old, epoch: await old.acquireEpoch() });
    d.scheduler.start();
    await flush();
    expect(d.rings).toEqual([]);
    await vi.advanceTimersByTimeAsync(8 * MIN); // late window (10 min) minus the margin: rings from the old plan
    expect(d.rings.flat().map((x) => x.occurrenceId)).toEqual(['o2']);
    d.scheduler.stop();
  });

  it('[W11 review M-a] a first read with no answer at all: after 15 s it decides as after a failure (fresh cache: rings)', async () => {
    const T0 = LOCAL_START + MIN;
    const store = memoryRoundStore();
    const a = setup({ items: () => [item('o1', T0)], store, epoch: await store.acquireEpoch() });
    a.scheduler.start();
    await flush();
    a.scheduler.stop();
    await vi.advanceTimersByTimeAsync(2 * MIN);
    const b = setup({ hang: () => true, store, epoch: await store.acquireEpoch() });
    b.scheduler.start();
    await vi.advanceTimersByTimeAsync(FIRST_READ_DEADLINE_MS - 1_000);
    expect(b.rings).toEqual([]); // still waiting for the answer
    await vi.advanceTimersByTimeAsync(2_000);
    expect(b.rings.flat().map((d) => d.occurrenceId)).toEqual(['o1']);
    b.scheduler.stop();
  });

  it('[W11 review L-c] taken over from a silent leader (steal): starts as if woken — a failed first read holds instead of ringing the cache', async () => {
    const T0 = LOCAL_START + MIN;
    const store = memoryRoundStore();
    const a = setup({ items: () => [item('o1', T0)], store, epoch: await store.acquireEpoch() });
    a.scheduler.start();
    await flush();
    a.scheduler.stop();
    await vi.advanceTimersByTimeAsync(2 * MIN); // the cache is fresh (2 minutes old)
    const b = setup({ answer: () => 'offline', store, epoch: await store.acquireEpoch(), wakeFirst: true });
    b.scheduler.start();
    await flush();
    expect(b.rings).toEqual([]); // waits for a read
    await vi.advanceTimersByTimeAsync(8 * MIN); // a minute before its late window closes: rings from the old plan
    expect(b.rings.flat().map((d) => d.occurrenceId)).toEqual(['o1']);
    b.scheduler.stop();
  });

  it('[W13] signed out and in again (same account) inside the late window: a round dismissed here before does not ring again', async () => {
    const T0 = LOCAL_START + MIN;
    const store = memoryRoundStore();
    const a = setup({ items: () => [item('o1', T0)], store, epoch: await store.acquireEpoch() });
    a.scheduler.start();
    await vi.advanceTimersByTimeAsync(2 * MIN); // rang at T0
    expect(a.rings.flat()).toHaveLength(1);
    expect(await a.scheduler.act('dismissHere', 'o1', 0)).toBe(true);
    a.scheduler.stop();
    await store.forget(Date.now()); // signed out: titles and the plan go, the keys stay
    expect([...(await store.all()).values()][0].item).toBeUndefined();
    const b = setup({ items: () => [item('o1', T0)], store, epoch: await store.acquireEpoch() });
    b.scheduler.start();
    await vi.advanceTimersByTimeAsync(MIN);
    expect(b.rings).toEqual([]);
    b.scheduler.stop();
    // Without those keys (everything deleted, as a plain clear would), the same round rings again, late.
    const empty = memoryRoundStore();
    const c = setup({ items: () => [item('o1', T0)], store: empty, epoch: await empty.acquireEpoch() });
    c.scheduler.start();
    await vi.advanceTimersByTimeAsync(MIN);
    expect(c.rings.flat().map((d) => d.occurrenceId)).toEqual(['o1']);
    c.scheduler.stop();
  });

  it('[W11] fenced: another tab took the epoch; this scheduler rings nothing and stops', async () => {
    const T0 = LOCAL_START + 2 * MIN;
    const store = memoryRoundStore();
    let fenced = 0;
    const a = setup({ items: () => [item('o1', T0)], store, epoch: await store.acquireEpoch(), onFenced: () => { fenced++; } });
    a.scheduler.start();
    await flush();
    await store.acquireEpoch(); // stolen while this tab was frozen
    await vi.advanceTimersByTimeAsync(3 * MIN);
    expect(a.rings).toEqual([]);
    expect(fenced).toBe(1);
  });
});
