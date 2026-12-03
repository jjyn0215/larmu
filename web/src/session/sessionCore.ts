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
 * What the cookie said when asked: a session, whose it is and its CSRF token; none — the API's own 401, with its body (why it
 * ended); or nothing that tells (no answer in time, offline, a proxy's page, Access's sign-in, 5xx).
 */
export type SessionAnswer =
  | { session: 'in'; profile: Profile; csrf: string }
  | { session: 'out'; error?: ApiErrorBody }
  | { session: 'unknown' };

/** The two reads a question is made of (ApiClient). */
export interface SessionReads {
  csrfAnswer(): Promise<{ session: 'in'; csrf: string } | { session: 'out'; error: ApiErrorBody } | { session: 'unknown' }>;
  profile(options: { relogin: false }): Promise<ApiResult<Profile>>;
}

/**
 * The one question to the server about the session: `GET /sessions/csrf` (is there one — and its CSRF token), then
 * `GET /account/profile` (whose). Its own 401s are the answer, never a reason to sign in again. In that order, so the token is
 * never a session's that came after the one the profile is of: a token read under another session than the profile's is of a
 * session the cookie has left for good, and the server takes it from nobody.
 */
export async function askCookie(api: SessionReads): Promise<SessionAnswer> {
  const csrf = await api.csrfAnswer();
  if (csrf.session !== 'in') return csrf;
  const profile = await api.profile({ relogin: false });
  if (profile.ok) return { session: 'in', profile: profile.value, csrf: csrf.csrf };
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
 * - There is one question, [ask]: the cookie is asked ([askCookie]) under the next number of one order; its answer is
 *   applied only while that number is still the newest — asked again since, or ended here since, and the answer is old news. So
 *   whatever order the answers come in, the state is what the newest question was told.
 * - Nothing else sets “signed in”, and no one else says whose session it is. Whatever hints that the cookie may have changed —
 *   another tab signed in or out (its message, or `larmu.session` turning `in`), this tab's own sign-in answer, a request's
 *   401, the event stream's “revoked” — only asks ([ask], [fresh]).
 * - [end] is the other way the state changes: this browser's session is over. The page makes it for what the person did here
 *   (signed out, “later”), or once the cookie said there is none (with the server's word for why, or that of the tab that ended
 *   it). It takes the next number too — and a question still unanswered then is asked again, for whatever asked it (a sign-in
 *   elsewhere) still wants its answer.
 * - “No session” never stands against a sign-in learned after its question went out (`larmu.session` `in`, written by the tab
 *   that signed in): then the cookie is asked once more. The hint is still never an answer here — only a reason to ask.
 *
 * The session's generations (5th round). What a page works in is one session of the server's — and the cookie may hold another
 * by the time an answer comes back (signed out, signed in again, another account, in any tab). [generation] counts the sessions
 * this tab has known, one after the other: a new one when an answer shows a session where none was known, another account's, or
 * the same account's under another CSRF token (the token is the server's own mark of one session — the only handle a page has
 * on which session the HttpOnly cookie holds); and a new one when the session ends here ([end]). [csrf] is the generation's
 * token, set by the answer that began it and by nothing else. Every request goes out with the two ([ApiClient] `session`), so:
 *
 * - a write carries the token of the session it was made in, which the server takes only while the cookie is that session: a
 *   write made in one session is never done in another, and nothing is sent again in a later generation;
 * - an answer about the session — a request's 401, a refused token, the event stream's “revoked” — counts only while its
 *   generation is still the tab's, and then it only asks: a question sent after it arrived ([fresh]), whose answer is followed.
 */
export class SessionCore {
  private current: SessionState = { status: 'checking' };
  /** Every question and every end, in the order they were made. */
  private turns = 0;
  private lastSaid: SessionAnswer | null = null;
  /** Who waits for the newest question's answer. */
  private waiting: ((state: SessionState) => void)[] = [];
  private listener: ((change: SessionChange) => void) | null = null;
  /** The account of each generation so far (null: none signed in), the last one the tab's now. */
  private readonly sessions: (string | null)[] = [null];
  private token: string | null = null;
  /** The question [fresh] has promised and not yet sent. */
  private next: Promise<SessionState> | null = null;

  constructor(private readonly read: () => Promise<SessionAnswer>, private readonly now: () => number = () => Date.now()) {}

  get state(): SessionState { return this.current; }

  /** Which of the sessions this tab has known it is in now. A request notes it as it goes out. */
  get generation(): number { return this.sessions.length - 1; }

  /** The CSRF token of this generation's session (null: no session). */
  get csrf(): string | null { return this.token; }

  /** Whose session [generation] was (null: nobody's; undefined: no such generation). */
  accountOf(generation: number): string | null | undefined { return this.sessions[generation]; }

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
   * Asks the cookie anew, for a sign that just arrived (a 401, a refused token, “revoked”): the question goes out after this
   * call — never one already out or answered, which may be older than the sign (5th round: an answer from just before a session
   * ran out used to be taken for news of it). Signs that arrive before it goes out share it.
   */
  fresh(): Promise<SessionState> {
    this.next ??= Promise.resolve().then(() => {
      this.next = null;
      return this.ask();
    });
    return this.next;
  }

  /**
   * This browser's session is over: decided at once, as the newest. [told]: another tab ended it (it wrote the hint, this tab
   * does not). [askedAt]: when the request that showed it went out — a sign-in learned after that is asked about.
   */
  end(o: { told?: boolean; askedAt?: number } = {}): void {
    const unanswered = this.asking;
    const before = this.current;
    this.turns++;
    this.lastSaid = null;
    this.current = { status: 'leaving' };
    this.begin(null, null);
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
    this.decide(answer);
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

  /** A session this tab has not known: the next generation, with its token. */
  private begin(account: string | null, csrf: string | null): void {
    this.sessions.push(account);
    this.token = csrf;
  }

  private decide(answer: SessionAnswer): void {
    const before = this.current;
    this.lastSaid = answer;
    if (answer.session === 'in') {
      // Another session than the one known — none was, another account's, or another token: the next generation.
      if (before.status !== 'signedIn' || before.profile.userId !== answer.profile.userId || this.token !== answer.csrf) this.begin(answer.profile.userId, answer.csrf);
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
