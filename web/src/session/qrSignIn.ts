import type { ApiClient, ApiResult, WebSession } from '../api';
import type { PairingStateName } from '../api/schemas';

/*
 * A browser's QR sign-in (web-qr, user decision 2026-12-09), the PC's way (desktop QrSignIn.kt): this page asks the server for a
 * pairing, shows its QR (`https://larmu.app/pair#<token>`) and its two-digit code, and waits (long-poll) while a signed-in phone
 * scans it, picks the code and approves; then it completes the pairing with the poll secret only this page holds, and the server
 * sets the session cookie (a web session like `POST /sessions/web`, FR-031 included).
 *
 * - The poll secret lives in this object only: never stored, never in the QR, gone with the page.
 * - Hidden (another tab, a minimized window), nothing is asked: a waiting poll is dropped, and resumed when shown — on the same
 *   QR while it has time left, otherwise a new one.
 * - A QR nobody scanned gives way to a new one [renewBeforeMs] before it expires, after one more look at its state (one the phone
 *   has is never cancelled under it: a scanned QR holds to its expiry). After [maxQrs] QRs in a row nobody scanned it rests
 *   (`paused`) until asked for a new one, or until the tab is shown again: a forgotten page does not make pairings forever.
 * - Answers that changed nothing are at least [retryAfterMs] apart; 429, 5xx and no answer back off (doubling to [maxBackoffMs],
 *   the server's Retry-After when longer). Switching tabs does not cut these waits short: only their time, the pairing's expiry
 *   or a stop does. A pairing whose time runs out while backing off is closed there (not asked about again), and the next one is
 *   made only after the rest of that wait. An approval is kept until its completion is answered or its time is up.
 * - Whatever the path, at most [REQUEST_BURST] requests go at once, then one a second: a backstop the rules above stay under.
 * - One sign-in at a time ([QrSignInOptions.claim]): the completion holds the page's sign-in from before it is asked until its
 *   session is taken; an approval that finds a Google press under way waits for it.
 * - Stopped (the page signs in another way, leaves, closes), an unused pairing is cancelled (keepalive: also as the tab closes).
 *
 * Times are this browser's: the pairing's two minutes are counted from the answer that made it (a PC's clock that is off does not
 * matter), as the server's TTL (PairingPolicy.TTL) — never from the server's `expiresAt`.
 */

/** The server's pairing lifetime (PairingPolicy.TTL). */
export const PAIRING_TTL_MS = 120_000;

export type QrView =
  /** The first pairing is being made. */
  | { kind: 'starting' }
  /** Scan [link], check [code]; [scanned]: a phone has it and the person is deciding. [expiresAt]: this browser's clock. */
  | { kind: 'showing'; link: string; code: string; expiresAt: number; scanned: boolean }
  /** No pairing could be made (offline, too many from this network, the server's trouble): tried again. */
  | { kind: 'waiting' }
  /** [maxQrs] QRs went unscanned: a new one when asked ([QrSignIn.renew]). */
  | { kind: 'paused' }
  /** Approved on the phone: the session is being made. */
  | { kind: 'signingIn' }
  | { kind: 'done' };

export type QrApi = Pick<ApiClient, 'createPairing' | 'pairingStatus' | 'completePairing' | 'cancelPairing'>;

export interface QrSignInOptions {
  api: QrApi;
  /** This browser's name for the phone to show (“Chrome (Windows)”), as at a Google sign-in. */
  deviceName: () => string | null;
  onView: (view: QrView) => void;
  /** The completion's answer (the cookie is set): the page takes the session. False: it did not (a new QR follows). */
  onSession: (session: WebSession) => Promise<boolean>;
  /**
   * Signed in meanwhile (another tab, Google) or at Google's sign-up step: an approved pairing is cancelled instead of completed.
   * Asked of the session as it is now (SessionProvider.qrSuperseded), not of the page's last render.
   */
  signedIn: () => boolean;
  /**
   * The page's one sign-in at a time: taken before the completion is asked and released once its session is taken (or not).
   * Null: another sign-in is under way (a Google press) — the approval waits for it, then is completed or, signed in by then,
   * cancelled. None given: nothing else to wait for.
   */
  claim?: () => (() => void) | null;
  now?: () => number;
  waitSeconds?: number;
  retryAfterMs?: number;
  renewBeforeMs?: number;
  maxBackoffMs?: number;
  maxQrs?: number;
}

/** The QR's text: the app link the phone (its scanner or the system camera) opens. */
export const pairingLink = (qrToken: string) => `https://larmu.app/pair#${qrToken}`;

type Current = { id: string; secret: string; code: string; link: string; expiresAt: number; scanned: boolean };
type Step =
  | { kind: 'signed' }
  /** The same pairing again; [changed]: its state moved (scanned), ask again at once. */
  | { kind: 'again'; changed: boolean }
  /** Not scanned and about to expire: cancel it, a new QR. */
  | { kind: 'renew' }
  /** Refused, mismatched, expired, used — or the session not taken: a new QR. */
  | { kind: 'closed' }
  /** No answer, 429 or 5xx: the same pairing after a backoff. */
  | { kind: 'busy'; serverWaitMs?: number }
  /** The poll was dropped (hidden or stopped). */
  | { kind: 'dropped' }
  /** Signed in another way meanwhile: nothing more to do. */
  | { kind: 'over' };

const MAX_SERVER_WAIT_MS = 5 * 60_000;
/** The backstop over every path (none of the waits above comes near it): this many requests at once, then one each second. */
const REQUEST_BURST = 4;
const REQUEST_REFILL_MS = 1000;

export class QrSignIn {
  private readonly api: QrApi;
  private readonly options: QrSignInOptions;
  private readonly now: () => number;
  private readonly waitSeconds: number;
  private readonly retryAfterMs: number;
  private readonly renewBeforeMs: number;
  private readonly maxBackoffMs: number;
  private readonly maxQrs: number;
  private running = false;
  private stopped = false;
  private visible = true;
  private current: Current | null = null;
  /** QRs made in a row that nobody scanned (reset by a scan, [renew] and the tab shown again). */
  private unscanned = 0;
  /** What waits for the tab or the pause (shown, hidden, renewed, stopped) is woken by these. */
  private wakers = new Set<() => void>();
  /** A spacing or backoff sleep: woken by [stop] only — never by the tab shown or hidden (its wait still stands). */
  private sleepers = new Set<() => void>();
  private poll: AbortController | null = null;
  /**
   * No request before this (this browser's clock): the last busy answer's backoff or Retry-After. It outlives the pairing it was
   * about — one whose time ran out meanwhile is closed, and the next is made only after it (review H: never at once).
   */
  private quietUntil = 0;
  /** Requests that may go now ([REQUEST_BURST] at most, one more each [REQUEST_REFILL_MS]), as of [budgetAt]. */
  private budget = REQUEST_BURST;
  private budgetAt: number;

  constructor(options: QrSignInOptions) {
    this.options = options;
    this.api = options.api;
    this.now = options.now ?? (() => Date.now());
    this.waitSeconds = options.waitSeconds ?? 20;
    this.retryAfterMs = options.retryAfterMs ?? 2000;
    this.renewBeforeMs = options.renewBeforeMs ?? 10_000;
    this.maxBackoffMs = options.maxBackoffMs ?? 60_000;
    this.maxQrs = options.maxQrs ?? 3;
    this.budgetAt = this.now();
  }

  /** Runs until signed in or [stop]ped. */
  start(): void {
    if (this.running || this.stopped) return;
    this.running = true;
    void this.run().finally(() => { this.running = false; });
  }

  /** The tab is shown or hidden: hidden, a waiting poll is dropped and nothing more is asked until it is shown. */
  setVisible(visible: boolean): void {
    if (this.visible === visible) return;
    this.visible = visible;
    if (visible) this.unscanned = 0;
    else this.poll?.abort();
    this.wake();
  }

  /** After `paused`: a new QR. */
  renew(): void {
    this.unscanned = 0;
    this.wake();
  }

  /** Ends it: an unused pairing is cancelled (also as the page goes away). Nothing is shown or asked afterwards. */
  stop(): void {
    if (this.stopped) return;
    this.stopped = true;
    this.poll?.abort();
    this.leave();
    this.wake();
    const sleepers = [...this.sleepers];
    this.sleepers.clear();
    sleepers.forEach((w) => w());
  }

  private view(view: QrView) {
    if (!this.stopped) this.options.onView(view);
  }

  private wake() {
    const wakers = [...this.wakers];
    this.wakers.clear();
    wakers.forEach((w) => w());
  }

  /**
   * Until [ms] pass, [until] (this browser's clock: the pairing's expiry) comes first, or it is [stop]ped. The tab shown or
   * hidden does not end it: a backoff (the server's Retry-After included) or the spacing between answers is not skipped by
   * switching tabs (hidden, the loop then waits for the tab after it).
   */
  private sleep(ms: number, until?: number): Promise<void> {
    const wait = until === undefined ? ms : Math.min(ms, until - this.now());
    if (wait <= 0 || this.stopped) return Promise.resolve();
    return new Promise((resolve) => {
      const done = () => { clearTimeout(timer); this.sleepers.delete(done); resolve(); };
      const timer = setTimeout(done, wait);
      this.sleepers.add(done);
    });
  }

  /**
   * Before each request (status, create, completion; not a cancel): waits for the request budget, then takes one of it. A
   * backstop only — a path that would ask again at once, again and again, asks once a second at most. False: stopped meanwhile.
   */
  private async paced(): Promise<boolean> {
    for (;;) {
      if (this.stopped) return false;
      const now = this.now();
      this.budget = Math.min(REQUEST_BURST, this.budget + Math.max(now - this.budgetAt, 0) / REQUEST_REFILL_MS);
      this.budgetAt = now;
      if (this.budget >= 1) {
        this.budget -= 1;
        return true;
      }
      await this.sleep(Math.ceil((1 - this.budget) * REQUEST_REFILL_MS));
    }
  }

  /** A busy answer (no answer, 429, 5xx): the next wait, also kept by whatever is asked next. */
  private backOff(previous: number, serverWaitMs?: number): number {
    const backoff = this.next(previous, serverWaitMs);
    this.quietUntil = Math.max(this.quietUntil, this.now() + backoff);
    return backoff;
  }

  private async until(ready: () => boolean): Promise<void> {
    while (!this.stopped && !ready()) await new Promise<void>((resolve) => this.wakers.add(resolve));
  }

  /** The pairing goes (briefly tried, not waited for): stopped before it was used, or replaced. */
  private leave(p: Current | null = this.current) {
    if (!p) return;
    if (p === this.current) this.current = null;
    void this.api.cancelPairing(p.id, p.secret, { keepalive: true }).catch(() => undefined);
  }

  private next(previous: number, serverWaitMs?: number) {
    return Math.max(Math.min(Math.max(previous * 2, this.retryAfterMs), this.maxBackoffMs), Math.min(serverWaitMs ?? 0, MAX_SERVER_WAIT_MS));
  }

  private async run(): Promise<void> {
    this.view({ kind: 'starting' });
    let backoff = 0;
    while (!this.stopped) {
      await this.until(() => this.visible);
      if (this.stopped) return;
      if (!this.current) {
        if (this.unscanned >= this.maxQrs) {
          this.view({ kind: 'paused' });
          await this.until(() => this.unscanned < this.maxQrs && this.visible);
          continue;
        }
        // What the last busy answer asked for still stands (the pairing it was about may have run out first): not before it.
        if (this.quietUntil > this.now()) {
          this.view({ kind: 'waiting' });
          await this.sleep(this.quietUntil - this.now());
          continue;
        }
        if (!(await this.paced())) return;
        if (!this.visible) continue;
        const made = await this.api.createPairing(this.options.deviceName());
        if (this.stopped) {
          if (made.ok) void this.api.cancelPairing(made.value.pairingId, made.value.pollSecret, { keepalive: true }).catch(() => undefined);
          return;
        }
        if (!made.ok) {
          this.view({ kind: 'waiting' });
          backoff = this.backOff(backoff, made.retryAfterMs);
          continue; // the wait above
        }
        backoff = 0;
        this.unscanned++;
        const c = made.value;
        this.current = { id: c.pairingId, secret: c.pollSecret, code: c.code, link: pairingLink(c.qrToken), expiresAt: this.now() + PAIRING_TTL_MS, scanned: false };
        this.show(this.current);
      }
      const asked = this.now();
      const step = await this.step(this.current);
      if (this.stopped) return;
      switch (step.kind) {
        case 'signed':
        case 'over':
          this.current = null;
          this.view({ kind: 'done' });
          return;
        case 'again':
          backoff = 0;
          if (!step.changed) await this.sleep(this.retryAfterMs - (this.now() - asked));
          break;
        case 'renew':
          this.leave();
          break;
        case 'closed':
          this.current = null;
          break;
        case 'busy': {
          backoff = this.backOff(backoff, step.serverWaitMs);
          const p = this.current;
          await this.sleep(backoff, p?.expiresAt);
          // Its time is up (while backing off, or already as the tab came back): closed here, not asked about again — and the
          // next one waits for the rest of this backoff (above), whatever cut this sleep short (review H).
          if (!this.stopped && p && this.current === p && this.now() >= p.expiresAt) {
            this.current = null;
            this.view({ kind: 'waiting' });
          }
          break;
        }
        case 'dropped':
          break;
      }
    }
  }

  private show(p: Current) {
    this.view({ kind: 'showing', link: p.link, code: p.code, expiresAt: p.expiresAt, scanned: p.scanned });
  }

  private async step(p: Current): Promise<Step> {
    // Not scanned, a QR is replaced shortly before it expires; scanned, it holds to its expiry (the server then says so).
    const left = (p.scanned ? p.expiresAt : p.expiresAt - this.renewBeforeMs) - this.now();
    if (!p.scanned && left < 1000) {
      // One more look first: a QR the phone has by now is kept, never cancelled under it.
      const s = await this.status(p, 0);
      return s.kind === 'again' && !p.scanned ? { kind: 'renew' } : s;
    }
    if (p.scanned && left <= 0) {
      // Its two minutes are over here; the server says the same (410) or answers its last state.
      return this.status(p, 0);
    }
    return this.status(p, Math.min(Math.max(Math.floor(left / 1000), 0), this.waitSeconds));
  }

  private async status(p: Current, wait: number): Promise<Step> {
    if (!(await this.paced()) || !this.visible) return { kind: 'dropped' };
    const seen: PairingStateName = p.scanned ? 'SCANNED' : 'PENDING';
    const poll = new AbortController();
    this.poll = poll;
    const r = await this.api.pairingStatus(p.id, p.secret, seen, wait, poll.signal);
    if (this.poll === poll) this.poll = null;
    if (poll.signal.aborted || this.stopped) return { kind: 'dropped' };
    if (!r.ok) return this.failed(r);
    switch (r.value.status) {
      case 'APPROVED':
        return this.complete(p);
      case 'REJECTED':
      case 'CONSUMED':
      case 'EXPIRED':
        return { kind: 'closed' };
      default: {
        const scanned = r.value.status === 'SCANNED';
        const changed = scanned !== p.scanned;
        if (changed) {
          p.scanned = scanned;
          if (scanned) this.unscanned = 0;
          this.show(p);
        }
        return { kind: 'again', changed };
      }
    }
  }

  private failed(r: Extract<ApiResult<unknown>, { ok: false }>): Step {
    if (r.status === null || r.status === 429 || r.status >= 500) return { kind: 'busy', serverWaitMs: r.retryAfterMs };
    return { kind: 'closed' }; // 410 (expired, used), 404, 401: this pairing is over
  }

  /** The approval is kept until the server answers its completion (or its time is up): no answer and busy ask again. */
  private async complete(p: Current): Promise<Step> {
    let release: (() => void) | null = null;
    while (!this.stopped) {
      if (this.options.signedIn()) {
        // Signed in another way meanwhile: this approval is not used (a second session would sign the first one out).
        this.leave(p);
        return { kind: 'over' };
      }
      release = this.options.claim ? this.options.claim() : () => undefined;
      if (release) break;
      // Another sign-in is under way: its end decides (signed in, or this approval is completed after it).
      if (this.now() >= p.expiresAt) return { kind: 'closed' };
      await this.sleep(this.retryAfterMs, p.expiresAt);
    }
    if (!release) return { kind: 'dropped' };
    try {
      return await this.completeHeld(p);
    } finally {
      release();
    }
  }

  private async completeHeld(p: Current): Promise<Step> {
    this.view({ kind: 'signingIn' });
    let backoff = 0;
    while (!this.stopped) {
      if (!(await this.paced())) break;
      const r = await this.api.completePairing(p.id, p.secret);
      if (r.ok) {
        // Used: nothing to cancel any more. The cookie is set — the page takes the session even if this QR was stopped meanwhile.
        if (this.current === p) this.current = null;
        return (await this.options.onSession(r.value)) ? { kind: 'signed' } : { kind: 'closed' };
      }
      if (this.stopped) return { kind: 'dropped' };
      if (r.status === 409) { this.show(p); return { kind: 'again', changed: false }; } // not approved after all: keep waiting on it
      const busy = r.status === null || r.status === 429 || r.status >= 500;
      // Busy, its wait stands for the next pairing too when this one closes first (its Retry-After is not cut by the expiry).
      if (busy) backoff = this.backOff(backoff, r.retryAfterMs);
      if (!busy || this.now() >= p.expiresAt) return { kind: 'closed' }; // 410: the approval ended (expired, the phone signed out)
      await this.sleep(backoff, p.expiresAt);
      if (!this.stopped && this.now() >= p.expiresAt) return { kind: 'closed' }; // its time is up while backing off
    }
    return { kind: 'dropped' };
  }
}
