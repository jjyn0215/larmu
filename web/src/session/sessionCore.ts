import type { ApiErrorBody, ApiResult, Profile } from '../api';
import { learnSessionHint, sessionHintRecord, setSessionHint } from './sessionHint';

/**
 * `leaving`: the session is over and the page is on its way to the landing (web-simple) — after the browser's data for the
 * account is cleaned up and, when there is something to say, after one dialog. Neither the signed-in pages nor the sign-in
 * page show meanwhile (Gemini review: the sign-in page used to flash, title and focus included).
 */
export type SessionState =
  | { status: 'checking' }
  | { status: 'signedOut' }
  | { status: 'leaving' }
  | { status: 'signedIn'; profile: Profile };

/**
 * What the cookie said when asked: a session and whose it is; none — the API's own 401, with its body (why it ended); or nothing
 * that tells (no answer in time, offline, a proxy's page, Access's sign-in, 5xx).
 */
export type SessionAnswer =
  | { session: 'in'; profile: Profile }
  | { session: 'out'; error?: ApiErrorBody }
  | { session: 'unknown' };

/** The two reads a question is made of (ApiClient). */
export interface SessionReads {
  csrfAnswer(): Promise<{ session: 'in' } | { session: 'out'; error: ApiErrorBody } | { session: 'unknown' }>;
  profile(options: { relogin: false }): Promise<ApiResult<Profile>>;
}

/**
 * The one question to the server about the session: `GET /sessions/csrf` (is there one — and its CSRF token, kept by the client),
 * then `GET /account/profile` (whose). Its own 401s are the answer, never a reason to sign in again.
 */
export async function askCookie(api: SessionReads): Promise<SessionAnswer> {
  const csrf = await api.csrfAnswer();
  if (csrf.session !== 'in') return csrf;
  const profile = await api.profile({ relogin: false });
  if (profile.ok) return { session: 'in', profile: profile.value };
  return profile.status === 401 && profile.error ? { session: 'out', error: profile.error } : { session: 'unknown' };
}

/** [answer] null: the session ended here ([SessionCore.end]). */
export type SessionChange = { state: SessionState; before: SessionState; answer: SessionAnswer | null };

const sameProfile = (a: Profile, b: Profile) => JSON.stringify(a) === JSON.stringify(b);

/**
 * This browser's cookie session as one state machine (Codex H2, 4th round). The cookie is HttpOnly and shared by every tab, so
 * what a page knows is only what the server last answered — and the reads used to be made from many places (the first check,
 * the profile, the check before leaving for Google, another tab's message, the sign-in itself), each writing the state when its
 * answer came: a late answer overwrote a newer one. Here:
 *
 * - There is one question, [ask]: the cookie is asked ([askCookie]) under the next number of one order ([turn]); its answer is
 *   applied only while that number is still the newest — asked again since, or ended here since, and the answer is old news. So
 *   whatever order the answers come in, the state is what the newest question was told.
 * - Nothing else sets “signed in”, and no one else says whose session it is. Whatever hints that the cookie may have changed —
 *   another tab signed in or out (its message, or `larmu.session` turning `in`), this tab's own sign-in answer, a request's
 *   401, the event stream's “revoked” — only asks ([ask], [since]).
 * - [end] is the other way the state changes: this browser's session is over. The page makes it for what the person did here
 *   (signed out, “later”), or once the cookie said there is none (with the server's word for why, or that of the tab that ended
 *   it). It takes the next number too — and a question still unanswered then is asked again, for whatever asked it (a sign-in
 *   elsewhere) still wants its answer.
 * - “No session” never stands against a sign-in learned after its question went out (`larmu.session` `in`, written by the tab
 *   that signed in): then the cookie is asked once more. The hint is still never an answer here — only a reason to ask.
 */
export class SessionCore {
  private current: SessionState = { status: 'checking' };
  /** Every question and every end, in the order they were made. */
  private turns = 0;
  /** The newest of them that decided (a question's answer applied, or an end). */
  private decided = 0;
  private lastSaid: SessionAnswer | null = null;
  /** Who waits for the newest question's answer. */
  private waiting: ((state: SessionState) => void)[] = [];
  private listener: ((change: SessionChange) => void) | null = null;

  constructor(private readonly read: () => Promise<SessionAnswer>, private readonly now: () => number = () => Date.now()) {}

  get state(): SessionState { return this.current; }

  /** The order's newest number. A request notes it as it goes out, so that its 401 can be put in order ([since]). */
  get turn(): number { return this.turns; }

  /** What the cookie said last, while that is the newest thing known (null: never answered, or the session ended here since). */
  get said(): SessionAnswer | null { return this.lastSaid; }

  /** A question is out. */
  get asking(): boolean { return this.waiting.length > 0; }

  /** The one who is told each change, as it is made (the provider: what the page does about it). Returns what stops it. */
  listen(listener: (change: SessionChange) => void): () => void {
    this.listener = listener;
    return () => {
      if (this.listener !== listener) return;
      this.listener = null;
      this.turns++; // the page is gone: an answer still on its way is not applied (nor written to the hint)
    };
  }

  /**
   * Asks the cookie. Resolves with the state once the newest question has been answered — this one, or one asked after it (then
   * this one's answer is dropped).
   */
  ask(): Promise<SessionState> {
    const settled = new Promise<SessionState>((resolve) => { this.waiting.push(resolve); });
    void this.question();
    return settled;
  }

  /** The state once no question is out. */
  settled(): Promise<SessionState> {
    return this.asking ? new Promise((resolve) => { this.waiting.push(resolve); }) : Promise.resolve(this.current);
  }

  /**
   * The state once something made after [sent] has decided — for an answer whose request went out at [sent] (a 401): the cookie
   * is asked now, unless a question made after [sent] is already out or answered. One question serves every such answer.
   */
  since(sent: number): Promise<SessionState> {
    if (this.decided > sent) return Promise.resolve(this.current);
    return this.turns > sent && this.asking ? this.settled() : this.ask();
  }

  /**
   * This browser's session is over: decided at once, as the newest. [told]: another tab ended it (it wrote the hint, this tab
   * does not). [askedAt]: when the request that showed it went out — a sign-in learned after that is asked about.
   */
  end(o: { told?: boolean; askedAt?: number } = {}): void {
    const unanswered = this.asking;
    const before = this.current;
    this.decided = ++this.turns;
    this.lastSaid = null;
    this.current = { status: 'leaving' };
    this.listener?.({ state: this.current, before, answer: null });
    // `out` as the hint — but not over a sign-in learned after [askedAt] (sessionHint.ts): that one is asked about.
    const signedInSince = !o.told && learnSessionHint('out', o.askedAt ?? this.now(), this.now()) === 'in';
    if (unanswered || signedInSince) void this.ask();
  }

  private async question(): Promise<void> {
    const mine = ++this.turns;
    const known = sessionHintRecord(); // the sign-in this question knows of as it goes out
    let answer: SessionAnswer;
    try {
      answer = await this.read();
    } catch {
      answer = { session: 'unknown' };
    }
    if (mine !== this.turns) return; // asked again since, or ended here: that decides
    if (answer.session === 'out' && this.signedInSince(known)) { void this.question(); return; }
    this.decide(mine, answer);
  }

  /**
   * “No session”, told to a question that knew of [known] as it went out. An `in` it did not know of was written since — by
   * the tab that signed in — and the answer is older than that sign-in: `in` stays, and true: the cookie is asked again. (Which
   * `in` it is, not the clocks, tells: one whose time is ahead of this clock is still asked about once, not for ever.)
   * Otherwise the hint is `out` now.
   */
  private signedInSince(known: ReturnType<typeof sessionHintRecord>): boolean {
    const now = sessionHintRecord();
    if (now?.hint === 'in' && !(known?.hint === 'in' && known.at === now.at)) return true;
    setSessionHint('out', this.now());
    return false;
  }

  private decide(mine: number, answer: SessionAnswer): void {
    const before = this.current;
    this.decided = mine;
    this.lastSaid = answer;
    if (answer.session === 'in') {
      // The same account as it was: the same state (pages keep what they made of it).
      if (!(before.status === 'signedIn' && sameProfile(before.profile, answer.profile))) this.current = { status: 'signedIn', profile: answer.profile };
      // Written only when it is news: every tab hears a new `in` and asks.
      if (sessionHintRecord()?.hint !== 'in') setSessionHint('in', this.now());
    } else if (before.status === 'checking') {
      // No session, or nothing that tells: the sign-in page (signing in asks the cookie again first).
      this.current = { status: 'signedOut' };
    }
    // Signed in and told “no session”: the page decides (why, in a dialog, or “sign in again”) and ends it with [end].
    const waiting = this.waiting;
    this.waiting = [];
    this.listener?.({ state: this.current, before, answer });
    for (const resolve of waiting) resolve(this.current);
  }
}
