import type { RingPlan } from '../api';
import type { Occ } from './ledger';

/*
 * W11 round store (web-ringing-plan 2.4): this browser's ledger of rounds in IndexedDB, one database per account, shared by
 * every tab of the browser. One row per occurrence holds its current round (`Occ`: cycle, status, startedAt, serverUntil …),
 * so “a (occurrence, cycle) rings once” is a check on that row. The leader epoch lives here too: every time a tab gets the
 * ringer lock it takes epoch + 1, and the writes that start or continue a ring are compare-and-set in one readwrite
 * transaction — the epoch must still be the writer's and the row must be in the expected state. A tab that lost the lock
 * (frozen, then woken; back from bfcache) therefore cannot ring again even before it notices.
 */
export interface Beat { epoch: number; at: number }
/**
 * The last `/ring-plan` answer, the clock offset measured with it and when it was saved (this PC's clock) — W8 cache: its range
 * is now−60 min … now+48 h. A live leader saves it at least every 15 minutes.
 */
export interface CachedPlan { plan: RingPlan; offset: number; savedAt: number }

export interface RoundStore {
  /** Every stored round of this account. */
  all(): Promise<Map<string, Occ>>;
  /**
   * Makes [occs] the stored rounds (rows of occurrences no longer there go) while [epoch] is still the leader's (fenced);
   * false when another tab took over.
   */
  replace(occs: Occ[], epoch: number): Promise<boolean>;
  /**
   * Starts ringing [occ] (status `ringing`, its startedAt/epoch) only if [epoch] is the leader's and that round has not rung:
   * no row, an earlier cycle, or the same cycle still waiting. False otherwise (another tab or an earlier page rang it).
   */
  startRing(occ: Occ, epoch: number): Promise<boolean>;
  /** Continues a ring another (now gone) leader started: same cycle, same startedAt, still `ringing`; takes it to [epoch]. */
  resumeRing(occurrenceId: string, cycle: number, startedAt: number, epoch: number): Promise<boolean>;
  /** Epoch + 1 for a tab that just got the ringer lock (first time, a released lock, or a steal). */
  acquireEpoch(): Promise<number>;
  epoch(): Promise<number>;
  beat(beat: Beat): Promise<void>;
  lastBeat(): Promise<Beat | null>;
  /** Keeps the last plan for a reload or a takeover without the network (fenced like [replace]). */
  savePlan(cached: CachedPlan, epoch: number): Promise<boolean>;
  cachedPlan(): Promise<CachedPlan | null>;
  /** Sign-out / account switch (W13). */
  clear(): Promise<void>;
  close(): void;
}

const OCC = 'occ';
const META = 'meta';
const EPOCH = 'leaderEpoch';
const BEAT = 'beat';
const PLAN = 'plan';

export const roundDbName = (userId: string) => `larmu-ring-${userId}`;

/**
 * A round may start ringing only if it has not: no row, an earlier cycle, or this cycle still waiting. Every snooze — here or
 * on the server — is the next cycle (review M2), so a cycle never starts twice.
 */
export function mayStart(stored: Occ | undefined, o: Occ): boolean {
  return !stored || stored.cycle < o.cycle || (stored.cycle === o.cycle && stored.status === 'waiting');
}

function req<T>(r: IDBRequest<T>): Promise<T> {
  return new Promise((resolve, reject) => { r.onsuccess = () => resolve(r.result); r.onerror = () => reject(r.error); });
}
function done(tx: IDBTransaction): Promise<void> {
  return new Promise((resolve, reject) => { tx.oncomplete = () => resolve(); tx.onabort = () => reject(tx.error); tx.onerror = () => reject(tx.error); });
}

export async function openRoundStore(userId: string, factory: IDBFactory = indexedDB): Promise<RoundStore> {
  const open = factory.open(roundDbName(userId), 1);
  open.onupgradeneeded = () => {
    const db = open.result;
    if (!db.objectStoreNames.contains(OCC)) db.createObjectStore(OCC, { keyPath: 'occurrenceId' });
    if (!db.objectStoreNames.contains(META)) db.createObjectStore(META);
  };
  const db = await req(open);

  /** Runs [body] in one readwrite transaction over both stores; resolves with its value once the transaction committed. */
  const write = async <T,>(body: (occ: IDBObjectStore, meta: IDBObjectStore) => Promise<T>): Promise<T> => {
    const tx = db.transaction([OCC, META], 'readwrite');
    const finished = done(tx);
    let value: T;
    try {
      value = await body(tx.objectStore(OCC), tx.objectStore(META));
    } catch (error) {
      try { tx.abort(); } catch { /* already finished */ }
      await finished.catch(() => {});
      throw error;
    }
    await finished;
    return value;
  };
  const currentEpoch = async (meta: IDBObjectStore) => ((await req(meta.get(EPOCH))) as number | undefined) ?? 0;

  return {
    async all() {
      const tx = db.transaction(OCC, 'readonly');
      const rows = (await req(tx.objectStore(OCC).getAll())) as Occ[];
      return new Map(rows.map((o) => [o.occurrenceId, o]));
    },
    replace(occs, epoch) {
      return write(async (occ, meta) => {
        if ((await currentEpoch(meta)) !== epoch) return false;
        occ.clear();
        for (const o of occs) occ.put(o);
        return true;
      });
    },
    startRing(o, epoch) {
      return write(async (occ, meta) => {
        if ((await currentEpoch(meta)) !== epoch) return false;
        const stored = (await req(occ.get(o.occurrenceId))) as Occ | undefined;
        if (!mayStart(stored, o)) return false;
        occ.put({ ...o, status: 'ringing', epoch });
        return true;
      });
    },
    resumeRing(occurrenceId, cycle, startedAt, epoch) {
      return write(async (occ, meta) => {
        if ((await currentEpoch(meta)) !== epoch) return false;
        const stored = (await req(occ.get(occurrenceId))) as Occ | undefined;
        if (!stored || stored.cycle !== cycle || stored.status !== 'ringing' || stored.startedAt !== startedAt) return false;
        occ.put({ ...stored, epoch });
        return true;
      });
    },
    acquireEpoch() {
      return write(async (_occ, meta) => {
        const next = (await currentEpoch(meta)) + 1;
        meta.put(next, EPOCH);
        return next;
      });
    },
    async epoch() {
      const tx = db.transaction(META, 'readonly');
      return ((await req(tx.objectStore(META).get(EPOCH))) as number | undefined) ?? 0;
    },
    async beat(b) {
      await write(async (_occ, meta) => { meta.put(b, BEAT); });
    },
    async lastBeat() {
      const tx = db.transaction(META, 'readonly');
      return ((await req(tx.objectStore(META).get(BEAT))) as Beat | undefined) ?? null;
    },
    savePlan(cached, epoch) {
      return write(async (_occ, meta) => {
        if ((await currentEpoch(meta)) !== epoch) return false;
        meta.put(cached, PLAN);
        return true;
      });
    },
    async cachedPlan() {
      const tx = db.transaction(META, 'readonly');
      return ((await req(tx.objectStore(META).get(PLAN))) as CachedPlan | undefined) ?? null;
    },
    async clear() {
      // Keep the epoch: a tab of the old session must still be fenced out after the rows are gone.
      await write(async (occ, meta) => { occ.clear(); meta.delete(BEAT); meta.delete(PLAN); });
    },
    close: () => db.close(),
  };
}

/** The same rules in memory (tests under fake timers; a browser without IndexedDB rings this page only). */
export function memoryRoundStore(): RoundStore {
  let epoch = 0;
  let beat: Beat | null = null;
  let plan: CachedPlan | null = null;
  let rows = new Map<string, Occ>();
  return {
    all: async () => new Map(rows),
    async replace(occs, e) { if (e !== epoch) return false; rows = new Map(occs.map((o) => [o.occurrenceId, o])); return true; },
    async startRing(o, e) {
      if (e !== epoch || !mayStart(rows.get(o.occurrenceId), o)) return false;
      rows.set(o.occurrenceId, { ...o, status: 'ringing', epoch: e });
      return true;
    },
    async resumeRing(id, cycle, startedAt, e) {
      const stored = rows.get(id);
      if (e !== epoch || !stored || stored.cycle !== cycle || stored.status !== 'ringing' || stored.startedAt !== startedAt) return false;
      rows.set(id, { ...stored, epoch: e });
      return true;
    },
    acquireEpoch: async () => ++epoch,
    epoch: async () => epoch,
    async beat(b) { beat = b; },
    lastBeat: async () => beat,
    async savePlan(cached, e) { if (e !== epoch) return false; plan = cached; return true; },
    cachedPlan: async () => plan,
    async clear() { rows = new Map(); beat = null; plan = null; },
    close() {},
  };
}
