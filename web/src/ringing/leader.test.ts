import { IDBFactory } from 'fake-indexeddb';
import { describe, expect, it } from 'vitest';
import { BEAT_MS, Leadership, STALE_MS, type ChannelLike, type LockManagerLike } from './leader';
import { openRoundStore } from './roundStore';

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
    t.advance(STALE_MS); // a froze: no beats
    await b.tab.tick();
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
