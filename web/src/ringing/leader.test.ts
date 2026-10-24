import { IDBFactory } from 'fake-indexeddb';
import { describe, expect, it } from 'vitest';
import { BEAT_MS, Leadership, STALE_MS, type ChannelLike, type LockManagerLike } from './leader';
import { memoryRoundStore, openRoundStore } from './roundStore';

/** Web Locks double (exclusive, queued, `steal`, abort by signal) — the parts the ringer lock uses. */
class FakeLocks implements LockManagerLike {
  private holder: { reject(e: unknown): void } | null = null;
  private queue: (() => void)[] = [];
  request(_name: string, options: { steal?: boolean; signal?: AbortSignal }, callback: (lock: unknown) => Promise<void>): Promise<void> {
    return new Promise<void>((resolve, reject) => {
      const entry = { reject };
      const grant = () => {
        this.holder = entry;
        Promise.resolve(callback({})).then(() => {
          if (this.holder === entry) { this.holder = null; this.queue.shift()?.(); }
          resolve();
        }, reject);
      };
      if (options.steal) {
        const old = this.holder;
        this.holder = null;
        old?.reject(new DOMException('stolen', 'AbortError'));
        grant();
        return;
      }
      if (!this.holder) { grant(); return; }
      const waiting = () => grant();
      this.queue.push(waiting);
      options.signal?.addEventListener('abort', () => {
        this.queue = this.queue.filter((w) => w !== waiting);
        reject(new DOMException('aborted', 'AbortError'));
      });
    });
  }
}

/** One BroadcastChannel name shared by the tabs of a test. */
function bus() {
  const members = new Set<ChannelLike>();
  return () => {
    const ch: ChannelLike = {
      onmessage: null,
      postMessage: (m) => { for (const other of members) if (other !== ch) queueMicrotask(() => other.onmessage?.({ data: m } as MessageEvent)); },
      close: () => { members.delete(ch); },
    };
    members.add(ch);
    return ch;
  };
}

async function tabs(n: number) {
  const locks = new FakeLocks();
  const channel = bus();
  const factory = new IDBFactory();
  let clock = 1_000_000;
  const events: string[] = [];
  const list = await Promise.all(Array.from({ length: n }, async (_, i) => {
    const store = await openRoundStore('u1', factory);
    const tab = new Leadership({ locks, name: 'larmu:ringer:u1', store, channel: channel(), now: () => clock,
      onLead: (e) => events.push(`${i}:lead:${e}`), onFollow: () => events.push(`${i}:follow`),
      onShare: (m) => events.push(`${i}:${m.type}:${m.epoch}`) });
    return { tab, store };
  }));
  const settle = async () => { for (let k = 0; k < 20; k++) await new Promise((r) => setTimeout(r, 0)); };
  return { list, events, settle, advance: (ms: number) => { clock += ms; } };
}

describe('W11 leadership (Web Locks double, fake-indexeddb)', () => {
  it('one leader per browser; when it goes, the next tab leads with a larger epoch', async () => {
    const t = await tabs(3);
    t.list.forEach(({ tab }) => tab.start());
    await t.settle();
    expect(t.list.filter(({ tab }) => tab.isLeader).length).toBe(1);
    expect(t.events).toEqual(['0:lead:1']);
    t.list[0].tab.stop(); // the leader tab closed
    await t.settle();
    expect(t.events).toEqual(['0:lead:1', '1:lead:2']);
    expect(t.list[1].tab.isLeader).toBe(true);
  });

  it('a silent leader (frozen tab: no beat for 90 s) is stolen from; it stops when it wakes and cannot write any more', async () => {
    const t = await tabs(2);
    t.list.forEach(({ tab }) => tab.start());
    await t.settle();
    const [a, b] = t.list;
    await a.tab.tick(); // beats while alive
    await t.settle();
    t.advance(BEAT_MS);
    await b.tab.tick(); // a beat 15 s ago: nothing
    expect(b.tab.isLeader).toBe(false);
    for (let k = 0; k < STALE_MS / BEAT_MS; k++) { t.advance(BEAT_MS); await b.tab.tick(); } // a froze: b ticks on, hears no beats
    await t.settle();
    expect(b.tab.isLeader).toBe(true);
    expect(b.tab.epoch).toBe(2);
    expect(a.tab.isLeader).toBe(false); // AbortError on its request, or the larger epoch on the channel
    expect(t.events).toEqual(['0:lead:1', '0:follow', '1:lead:2']); // the stolen tab stops before the thief rings
    expect(await a.store.replace([], 1)).toBe(false); // fenced
  });

  it('a leader that wakes and reads a larger epoch in the store stops (no channel message needed)', async () => {
    const t = await tabs(1);
    const [a] = t.list;
    a.tab.start();
    await t.settle();
    await a.store.acquireEpoch(); // another tab took over while this one was frozen (its messages lost)
    await a.tab.verify();
    expect(a.tab.isLeader).toBe(false);
    expect(t.events).toEqual(['0:lead:1', '0:follow']);
  });

  it('the leader’s decided rounds reach the tabs that follow; an older leader’s are ignored, and only a leader shares', async () => {
    const t = await tabs(3);
    t.list.forEach(({ tab }) => tab.start());
    await t.settle();
    const [a, b, c] = t.list;
    a.tab.share({ type: 'ring', epoch: 1, decisions: [] });
    b.tab.share({ type: 'ring', epoch: 1, decisions: [] }); // not the leader: nothing sent
    await t.settle();
    expect(t.events.filter((e) => e.includes(':ring:'))).toEqual(['1:ring:1', '2:ring:1']);
    a.tab.stop();
    await t.settle(); // b leads with epoch 2 (its epoch message reaches c)
    t.events.length = 0;
    // A woken old leader's last message (epoch 1) is ignored by the tabs that follow.
    c.tab['deps'].channel.onmessage?.({ data: { type: 'missed', epoch: 1, missed: [] } } as MessageEvent);
    b.tab.share({ type: 'missed', epoch: 2, missed: [] });
    await t.settle();
    expect(t.events).toEqual(['2:missed:2']);
  });

  it('[review H4] the whole PC slept: the tab that wakes first gives the leader a grace period instead of taking over at once', async () => {
    const t = await tabs(2);
    t.list.forEach(({ tab }) => tab.start());
    await t.settle();
    const [a, b] = t.list;
    await a.tab.tick();
    await b.tab.tick();
    t.advance(10 * 60_000); // asleep: no ticks anywhere
    await b.tab.tick(); // b wakes first; the stored beat is 10 minutes old
    await t.settle();
    expect(b.tab.isLeader).toBe(false);
    await a.tab.tick(); // the leader wakes and beats
    for (let k = 0; k < 8; k++) { t.advance(BEAT_MS); await a.tab.tick(); await b.tab.tick(); }
    await t.settle();
    expect(a.tab.isLeader).toBe(true);
    expect(t.events.filter((e) => e.includes(':lead:'))).toEqual(['0:lead:1']);
    // A leader that does not come back (closed during the sleep — its lock would be free; frozen — kept): taken after 90 s.
    for (let k = 0; k <= STALE_MS / BEAT_MS; k++) { t.advance(BEAT_MS); await b.tab.tick(); }
    await t.settle();
    expect(b.tab.isLeader).toBe(true);
  });

  it('[review L2] a queued request dropped by a steal rejects late: the new leadership stays', async () => {
    const pending: { reject(e: unknown): void }[] = [];
    let requests = 0;
    const locks: LockManagerLike = {
      request: (_name, options, callback) => {
        requests++;
        if (options.steal) return Promise.resolve().then(() => callback({}));
        return new Promise<void>((_resolve, reject) => {
          const entry = { reject };
          pending.push(entry);
          // The browser rejects the dropped request a moment later (after the steal was granted).
          options.signal?.addEventListener('abort', () => setTimeout(() => reject(new DOMException('aborted', 'AbortError')), 5));
        });
      },
    };
    const store = memoryRoundStore();
    let clock = 0;
    const events: string[] = [];
    const channel: ChannelLike = { onmessage: null, postMessage() {}, close() {} };
    const tab = new Leadership({ locks, name: 'larmu:ringer:u1', store, channel, now: () => clock,
      onLead: (e) => events.push(`lead:${e}`), onFollow: () => events.push('follow') });
    tab.start(); // queued behind a frozen leader that never beats
    for (let k = 0; k <= STALE_MS / BEAT_MS; k++) { clock += BEAT_MS; await tab.tick(); }
    for (let k = 0; k < 10; k++) await new Promise((r) => setTimeout(r, 3));
    expect(events).toEqual(['lead:1']);
    expect(tab.isLeader).toBe(true);
    expect(requests).toBe(2);
    tab.stop();
  });

  it('[review L-a] a tab whose ticks are always far apart (Worker timers batched) gives one grace per silence, then takes over', async () => {
    const t = await tabs(2);
    t.list.forEach(({ tab }) => tab.start());
    await t.settle();
    const [a, b] = t.list;
    await a.tab.tick(); // a beats once, then froze: it keeps the lock and never beats again
    await b.tab.tick();
    for (let k = 0; k < 4; k++) { t.advance(60_000); await b.tab.tick(); } // every b tick is 60 s after the last
    await t.settle();
    expect(b.tab.isLeader).toBe(true);
  });

  it('[review L-c] a leadership taken from a silent leader says so; one got by release does not', async () => {
    const t = await tabs(2);
    const leads: [number, boolean][] = [];
    const [a, b] = t.list;
    b.tab['deps'].onLead = (e: number, stolen: boolean) => { leads.push([e, stolen]); };
    a.tab.start();
    b.tab.start();
    await t.settle();
    for (let k = 0; k <= STALE_MS / BEAT_MS; k++) { t.advance(BEAT_MS); await b.tab.tick(); } // a never beats
    await t.settle();
    expect(leads).toEqual([[2, true]]);
    const c = await tabs(2);
    const got: boolean[] = [];
    c.list[1].tab['deps'].onLead = (_e: number, stolen: boolean) => { got.push(stolen); };
    c.list.forEach(({ tab }) => tab.start());
    await c.settle();
    c.list[0].tab.stop(); // released
    await c.settle();
    expect(got).toEqual([false]);
  });

  it('[review L-d] the lock taken while the epoch was being written: a larger epoch was already heard — not a leader, queued again', async () => {
    let requests = 0;
    const locks: LockManagerLike = { request: (_name, _options, callback) => { requests++; return requests === 1 ? callback({}) : new Promise<void>(() => {}); } };
    const store = memoryRoundStore();
    let finish: (e: number) => void = () => {};
    const slow = { ...store, acquireEpoch: () => new Promise<number>((r) => { finish = r; }) };
    const channel: ChannelLike = { onmessage: null, postMessage() {}, close() {} };
    const leads: number[] = [];
    const tab = new Leadership({ locks, name: 'larmu:ringer:u1', store: slow, channel, now: () => 0, onLead: (e) => leads.push(e), onFollow: () => {} });
    tab.start();
    channel.onmessage?.({ data: { type: 'epoch', epoch: 5 } } as MessageEvent); // another tab took it meanwhile
    finish(1);
    for (let k = 0; k < 10; k++) await new Promise((r) => setTimeout(r, 0));
    expect(leads).toEqual([]);
    expect(tab.isLeader).toBe(false);
    expect(requests).toBe(2);
    tab.stop();
  });

  it('[review L3] back from the back/forward cache while following: asks for the lock again', async () => {
    let requests = 0;
    const locks: LockManagerLike = { request: () => { requests++; return new Promise<void>(() => {}); } }; // another tab leads
    const channel: ChannelLike = { onmessage: null, postMessage() {}, close() {} };
    const tab = new Leadership({ locks, name: 'larmu:ringer:u1', store: memoryRoundStore(), channel, now: () => 0, onLead: () => {}, onFollow: () => {} });
    tab.start();
    expect(requests).toBe(1);
    tab.restored();
    expect(requests).toBe(2);
    tab.stop();
  });

  it('[review L2] an old grant settling after the next one was granted does not end the new leadership (no flip-flop)', async () => {
    // A lock that grants a new request at once and a store that answers at once: the new grant lands before the released
    // one's promise settles.
    const locks: LockManagerLike = { request: (_name, _options, callback) => callback({}) };
    const store = memoryRoundStore();
    let leads = 0;
    const channel: ChannelLike = { onmessage: null, postMessage() {}, close() {} };
    const tab = new Leadership({ locks, name: 'larmu:ringer:u1', store, channel, now: () => 0,
      onLead: () => { leads++; if (leads > 5) tab.stop(); }, onFollow: () => {} }); // bounded: without the fix this loops
    tab.start();
    for (let k = 0; k < 20; k++) await new Promise((r) => setTimeout(r, 0));
    tab.restored();
    for (let k = 0; k < 40; k++) await new Promise((r) => setTimeout(r, 0));
    expect(leads).toBe(2);
    expect(tab.isLeader).toBe(true);
    expect(tab.epoch).toBe(2);
    tab.stop();
  });

  it('back from the back/forward cache: follows first, then takes the lock again with a new epoch', async () => {
    const t = await tabs(1);
    const [a] = t.list;
    a.tab.start();
    await t.settle();
    a.tab.restored();
    await t.settle();
    expect(t.events).toEqual(['0:lead:1', '0:follow', '0:lead:2']);
  });
});
