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
  /**
   * Signing out (W13): keep only what stops this account's rounds from ringing again if it signs in here again before they
   * expire — per occurrence its id, cycle, times and how it ended (a ring in progress counts as ended), without its title or
   * any other detail — and drop the cached plan and the beat. The epoch stays: a tab of the old session is still fenced out.
   */
  forget(now: number): Promise<void>;
  close(): void;
}

const OCC = 'occ';
const META = 'meta';
const EPOCH = 'leaderEpoch';
const BEAT = 'beat';
const PLAN = 'plan';

export const roundDbName = (userId: string) => `larmu-ring-${userId}`;
const DB_PREFIX = 'larmu-ring-';
/** The names this browser opened, for browsers without `indexedDB.databases()` (W13 deletes another account's). */
const KNOWN = 'larmu.ring.dbs';

/**
 * What a signed-out account keeps (W13): rounds not expired that rang or ended here, stripped to their keys and times — a
 * ring in progress becomes ended (signing out stops it), and so does a round snoozed here (review L1: only this browser knew of
 * its next cycle); a round still waiting otherwise is dropped (it may ring after signing in).
 */
export function forgotten(rows: Occ[], now: number): Occ[] {
  const stops = (o: Occ) => o.status === 'ringing' || (o.status === 'waiting' && o.why === 'localSnooze');
  return rows.filter((o) => now < o.expiresAt && (o.status !== 'waiting' || stops(o))).map((o) => ({
    occurrenceId: o.occurrenceId, alarmId: o.alarmId, cycle: o.cycle, dueAt: o.dueAt, lateUntil: o.lateUntil, expiresAt: o.expiresAt,
    status: stops(o) ? 'ended' : o.status, ...(stops(o) || o.end ? { end: o.end ?? 'stopped' } : {}),
    why: o.why, localSnoozes: o.localSnoozes, serverUntil: o.serverUntil, missedSeen: true,
    // No title, label or other detail of the alarm: the next plan read fills it in again.
    item: undefined as unknown as Occ['item'],
  }));
}

function remember(name: string): void {
  try {
    const known = new Set<string>(JSON.parse(localStorage.getItem(KNOWN) ?? '[]'));
    if (known.has(name)) return;
    known.add(name);
    localStorage.setItem(KNOWN, JSON.stringify([...known]));
  } catch { /* best effort */ }
}

/** Deletes one account's round database (W13: another account signed in here, or the account is being deleted). */
export function deleteRoundStore(userId: string, factory: IDBFactory = indexedDB): Promise<void> {
  return new Promise((resolve) => {
    const r = factory.deleteDatabase(roundDbName(userId));
    r.onsuccess = r.onerror = r.onblocked = () => resolve();
  });
}

/** Deletes the round databases of every account but [keep] (W13: signing in as another account). */
export async function deleteRoundStores(keep: string | null, factory: IDBFactory = indexedDB): Promise<void> {
  let names: string[] = [];
  try { names = JSON.parse(localStorage.getItem(KNOWN) ?? '[]'); } catch { names = []; }
  try {
    const listed = await factory.databases?.();
    if (listed) names = [...new Set([...names, ...listed.map((d) => d.name ?? '')])];
  } catch { /* not supported: the remembered names */ }
  const doomed = names.filter((n) => n.startsWith(DB_PREFIX) && n !== (keep === null ? null : roundDbName(keep)));
  await Promise.all(doomed.map((name) => new Promise<void>((resolve) => {
    const r = factory.deleteDatabase(name);
    // Other tabs close their connections when they hear the session change (onversionchange); either way it ends.
    r.onsuccess = r.onerror = r.onblocked = () => resolve();
  })));
  try { localStorage.setItem(KNOWN, JSON.stringify(names.filter((n) => !doomed.includes(n) && n.startsWith(DB_PREFIX)))); } catch { /* best effort */ }
}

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
  remember(roundDbName(userId));
  // Another tab deletes this database (account switched or deleted) or a newer version opens it: let go at once.
  db.onversionchange = () => db.close();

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
    async forget(now) {
      await write(async (occ, meta) => {
        const rows = (await req(occ.getAll())) as Occ[];
        occ.clear();
        for (const o of forgotten(rows, now)) occ.put(o);
        meta.delete(BEAT);
        meta.delete(PLAN);
      });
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
    async forget(now) { rows = new Map(forgotten([...rows.values()], now).map((o) => [o.occurrenceId, o])); beat = null; plan = null; },
    close() {},
  };
}
