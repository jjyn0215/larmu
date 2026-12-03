import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { ApiClient, NO_ANSWER, newIdempotencyKey, type WebSession } from '../api';
import type { Profile } from '../api';
import { apiBaseUrl } from '../app/config';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { useI18n } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { useToast } from '../layout/Toaster';
import { browserDeviceName } from '../platform/browserName';
import type { ChannelLike } from '../ringing/leader';
import { ringOn } from '../ringing/settings';
import { forgetAccount, welcomeAccount, type SessionEnding } from './forgetAccount';
import { isOnline } from '../platform/online';
import { suggestedDisplayName, validDisplayName } from './displayName';
import { firebaseIdTokenSource, SignInError, type GoogleAccount, type IdTokenSource } from './googleSignIn';
import { PRIVACY_VERSION, TERMS_VERSION } from './policy';
import { navigate } from '../router/router';
import { forgetSignInReturn, rememberSignInReturn, takeSignInReturn } from './signInReturn';
import { parseSessionHint, SESSION_HINT_KEY, setSessionHint } from './sessionHint';
import { askCookie, SessionCore, type SessionChange, type SessionState } from './sessionCore';
import { regionTag, siteBase, type Lang } from '../i18n/languages';

export type { SessionState } from './sessionCore';

export interface SessionValue {
  state: SessionState;
  api: ApiClient;
  /** Changes when the signed-in account changes: pages keyed on it drop everything they loaded for the old account. */
  accountKey: string;
  /** Sign-in in progress (on the way to Google, the popup open, or the session request running). */
  busy: boolean;
  /** This page load is the way back from Google's sign-in: the session is being made (“signing in”, not “checking”). */
  arriving: boolean;
  /** Why the last sign-in did not finish (shown on the login page), or a note such as “signed out”. */
  notice: StringKey | null;
  prepareSignIn(): void;
  /**
   * Sign in with Google (user decision 2026-12-02): the page leaves for Google's sign-in and comes back (redirect), or —
   * where that cannot work (the auth domain is another host, no sessionStorage) — Firebase's popup. Nothing happens when
   * this browser is signed in already. False: not signed in (yet: the page is leaving), see [notice].
   */
  signIn(): Promise<boolean>;
  signOut(): Promise<void>;
  /** After a preferences change (zone, format) or to pick up a new display name. */
  reloadProfile(): Promise<void>;
  /**
   * Recent Google sign-in for the rights API (D8, W5): the same popup as signing in, then `POST /sessions/reauth` (the
   * session stays; `/sessions/web` would not count). Resolves with the end of the window, or the notice to show.
   */
  confirmIdentity(): Promise<{ validUntil: number } | { notice: StringKey | null }>;
  /**
   * Web sign-up (user decision 2026-10-23): the Google account had no Larmu account, so the sign-in page asks to make one.
   * `suggestedName` is the Google name fitted to the server rule ('' when none). The ID token waits in memory for this step only.
   */
  signup: { suggestedName: string } | null;
  /** Make the account with [displayName] (16+ was confirmed before Google), then the session. False: see [notice]. */
  completeSignup(displayName: string): Promise<boolean>;
  cancelSignup(): void;
  /**
   * The session ended as an event told (SSE `session-revoked`, S1-d): with the replaced reason the sign-in page says why and that
   * signing in here signs the other browser out; otherwise the next request's 401 asks to sign in again as usual.
   */
  sessionEnded(reason: string | undefined): void;
  /**
   * The account deletion was accepted (W5): its sessions are gone, so no re-login prompts from here on; the job (and its
   * one-time status token) stays in memory for the status view until [signOutAfterDeletion].
   */
  deletion: DeletionJob | null;
  accountDeletionAccepted(job: DeletionJob): void;
  /**
   * A deletion request got no answer (W5 review M1): it may have been accepted, which ends every session, so until it is
   * settled a 401 is not a reason to sign in again (it says the deletion was probably accepted). False when it is settled.
   */
  deletionUnanswered(open: boolean): void;
  /** Local sign-out after the deletion was accepted (or may have been): the server already ended the sessions. */
  signOutAfterDeletion(notice?: StringKey): void;
  /** The session ended while this browser was set to ring (W13): the dialog that ends it, or the deletion status, says so. */
  ringingStopped: boolean;
  /** The browsers this sign-in signed out (FR-031, revision 8), told once on the signed-in pages until dismissed. */
  replaced: ReplacedBrowsers | null;
  dismissReplaced(): void;
  /** A request met Cloudflare Access's login instead of the API (`ACCESS_LOGIN`, web v2 step 6): reloading the page cures it. */
  accessExpired: boolean;
}

/**
 * What `POST /sessions/web` signed out to stay within the plan's web sign-ins (`replaced[]`, s1-verification 14.8): the named
 * browsers, how many there were, and whether one of them was ringing (its ringing is off).
 */
export type ReplacedBrowsers = { names: string[]; count: number; ringing: boolean };

export function replacedOf(session: WebSession): ReplacedBrowsers | null {
  const list = session.replaced ?? [];
  if (!list.length) {
    // A server before `replaced[]` gives the number only: no names, nothing known about ringing.
    const n = session.replacedWebSessions ?? 0;
    return n > 0 ? { names: [], count: n, ringing: false } : null;
  }
  const names = list.map((r) => r.deviceName?.trim() ?? '').filter((n) => n !== '');
  return { names, count: list.length, ringing: list.some((r) => r.wasRinging) };
}

export type DeletionJob = { jobId: string; statusToken: string | null };

const SessionContext = createContext<SessionValue | null>(null);

/**
 * This browser's name for its web device row (“Chrome · Windows”, orchestrator decision 2026-10-24; `WebSessionRequest`
 * `deviceName`, S1-d3), so that the other browser's notice and the ringer limit can say which browser. Made again from the
 * browser at every sign-in, never stored: it follows a browser or system update, and nothing about the browser is kept
 * here. The server keeps it only when it meets the G3 rule.
 */
const sentBrowserName = () => browserDeviceName();

/** Server answers to `POST /sessions/web` that the login page explains (others: generic failure). */
const SIGN_IN_CODES: Record<string, StringKey> = {
  ACCOUNT_DELETION_PENDING: 'web.deletionPending',
};

/**
 * 401s that end the session for a reason the person should read instead of a “sign in again” prompt (S1-d 14.2): a newer web
 * sign-in elsewhere replaced this browser (free plan: one web session).
 */
export const SESSION_REPLACED = { code: 'SESSION_REVOKED', reason: 'REPLACED_BY_NEW_WEB_SESSION' } as const;
export const isReplaced = (e: { code?: string; reason?: string | null } | undefined) => e?.code === SESSION_REPLACED.code && e.reason === SESSION_REPLACED.reason;

/**
 * 401 SESSION_REVOKED reasons (shared `SessionRevokeReason`) that end this browser's session for good, with what the dialog
 * says (web-check bug 9: removed from the phone, it used to ask to sign in again without a word on why, the page behind
 * waiting). An unknown reason, or a plain 401, keeps the “sign in again” dialog.
 */
const ENDED_BY: Record<string, StringKey> = {
  REPLACED_BY_NEW_WEB_SESSION: 'web.sessionReplaced',
  DEVICE_REMOVED: 'web.end.removed',
  REMOTE_SIGN_OUT: 'web.end.remoteSignOut',
  ACCOUNT_DELETED: 'web.end.deleted',
};
export const endedWhy = (e: { code?: string; reason?: string | null } | undefined): StringKey | null =>
  (e?.code === 'SESSION_REVOKED' && e.reason ? ENDED_BY[e.reason] ?? null : null);

/** A signed-in tab looks at its session when it comes back into view and while shown (an idle tab learns it ended elsewhere). */
const SESSION_CHECK_MS = 60_000;
const SESSION_CHECK_MIN_GAP_MS = 15_000;
/** How long the landing waits for the clean-up of what the browser keeps, and for the cookie when the end had it asked again. */
const LEAVE_WAIT_MS = 3000;
/** How long another tab's “signed out” waits for the cookie's word before it is followed anyway (the answer does not come). */
const FOLLOW_WAIT_MS = 3000;

/**
 * `adopted`: the session is not one this exchange made — this browser was signed in meanwhile (another tab), or by the time the
 * cookie was asked it was another account's: nothing of a session answer applies.
 */
type Exchanged = { profile: Profile; replaced?: ReplacedBrowsers | null; adopted?: boolean } | { notice: StringKey | null }
  | { signup: { idToken: string; suggestedName: string } };

/** A 401's body, as far as the session reads it. */
type Ended = { code?: string; reason?: string | null } | undefined;

/** What the browser says about the person's formats, for a new account (changed later in the app's settings). */
function browserPreferences(lang: Lang) {
  const zone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
  const tag = typeof navigator !== 'undefined' && /^[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*$/.test(navigator.language) ? navigator.language : regionTag(lang);
  const cycle = new Intl.DateTimeFormat(tag, { hour: 'numeric' }).resolvedOptions().hourCycle;
  return { uiLanguage: lang, formatLocale: tag, displayZoneId: zone, hourCycle: cycle === 'h11' || cycle === 'h12' ? 'H12' as const : 'H23' as const };
}

const FAILURE_NOTICE: Record<SignInError['reason'], StringKey | null> = {
  cancelled: null,
  popupBlocked: 'web.popupBlocked',
  network: 'offline.login',
  unavailable: 'web.signInUnavailable',
  failed: 'web.signInFailed',
};
/** Back from Google without an account (the person went back or said no): the page says so in one line. */
const RETURN_NOTICE: Record<SignInError['reason'], StringKey | null> = { ...FAILURE_NOTICE, cancelled: 'web.signInCancelled' };

export interface SessionProviderProps {
  children: ReactNode;
  /** Test/development doubles for the network and Google; production uses `fetch` and Firebase Google sign-in. */
  fetch?: typeof fetch;
  tokenSource?: IdTokenSource;
  /** The other tabs of this browser (W13); default `BroadcastChannel('larmu:session')`, null: none (tests). */
  sessionChannel?: (() => ChannelLike | null) | null;
  /**
   * Where the browser goes once the session is over (web-simple): the public landing, a page of its own (`location.assign`).
   * The sign-in page is only for someone who asked to sign in. Tests pass a double.
   */
  leave?: (url: string) => void;
}

/** A session that ended elsewhere, in one line for its dialog (the reasons the server or another tab gives). */
const ENDED_TITLE: Partial<Record<StringKey, StringKey>> = {
  'web.sessionReplaced': 'web.end.replaced',
  'web.delDone': 'web.end.deleted',
  'web.end.removed': 'web.end.removed',
  'web.end.remoteSignOut': 'web.end.remoteSignOut',
  'web.end.deleted': 'web.end.deleted',
};

/** What one tab tells the others about the browser's (shared, cookie) session (W13). */
export type SessionMessage =
  | { type: 'signedIn'; userId: string }
  | { type: 'signedOut'; userId: string; notice: StringKey | null };

const browserSessionChannel = (): ChannelLike | null =>
  (typeof BroadcastChannel === 'undefined' ? null : (new BroadcastChannel('larmu:session') as unknown as ChannelLike));

/**
 * W1 web session: Google (Firebase JS) → fresh ID token → `POST /sessions/web` → HttpOnly cookie set by the server, CSRF
 * token kept in the client's memory. The web stores no token. Whether this browser is signed in, and as whom, is what the cookie
 * says when asked (`GET /sessions/csrf` + `GET /account/profile`) — one question, whose newest answer is the state
 * (sessionCore.ts, Codex H2): at start, before leaving for Google and before making a session, after a session answer, when
 * another tab signed in, when a request got 401, and while a signed-in tab is shown.
 * Signing in leaves the page for Google's own sign-in and comes back (user decision 2026-12-02; the popup where it cannot,
 * googleSignIn.ts). The checks made in the middle of a signed-in page keep the popup, so that the page keeps what it holds: a
 * 401 later asks the user to sign in again in a dialog (a popup needs their click) and repeats the waiting requests once with
 * the same Idempotency-Key only if the same account comes back; the recent sign-in before export or deletion keeps its step.
 */
export function SessionProvider({ children, fetch: givenFetch, tokenSource: givenSource, sessionChannel, leave }: SessionProviderProps) {
  const { t, lang } = useI18n();
  const langRef = useRef(lang);
  langRef.current = lang;
  const leaveRef = useRef(leave ?? ((url: string) => window.location.assign(url)));
  /** To the landing in the language shown (`/`, `/en/`…). */
  const toLanding = useRef(() => leaveRef.current(`${siteBase(langRef.current)}/`));
  /**
   * Said once before the landing: why the session ended when someone or something else ended it, and that this browser no
   * longer rings when it was set to (W13) — that one also after signing out here.
   */
  const [ended, setEnded] = useState<{ why: StringKey | null; ringing: boolean } | null>(null);
  /** What this browser keeps of the account being cleaned up (the landing waits for it, at most 3 s). */
  const cleaned = useRef<Promise<unknown>>(Promise.resolve());
  const toast = useToast();
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<StringKey | null>(null);
  const [accountKey, setAccountKey] = useState('none');
  const [reauth, setReauth] = useState<{ resolve(ok: boolean): void } | null>(null);
  const [reauthBusy, setReauthBusy] = useState(false);
  const [reauthNotice, setReauthNotice] = useState<StringKey | null>(null);
  const [deletion, setDeletion] = useState<DeletionJob | null>(null);
  const [replaced, setReplaced] = useState<ReplacedBrowsers | null>(null);
  const [ringingStopped, setRingingStopped] = useState(false);
  /**
   * This tab's end of `larmu:session` (W13), opened by an effect: StrictMode's trial unmount in development closes it, and the
   * effect opens a new one (one made once, as before, stayed closed — no message went out or came in). The callbacks made once
   * post through the ref.
   */
  const [channel, setChannel] = useState<ChannelLike | null>(null);
  const channelRef = useRef<ChannelLike | null>(null);
  const openChannel = useRef(() => (sessionChannel === undefined ? browserSessionChannel() : sessionChannel?.() ?? null));
  useEffect(() => {
    const opened = openChannel.current();
    channelRef.current = opened;
    setChannel(opened);
    return () => {
      opened?.close();
      if (channelRef.current === opened) channelRef.current = null;
    };
  }, []);
  /** A 401 while a deletion request is unanswered: the account is probably being deleted (shown on any page, review R1). */
  const [maybeDeleted, setMaybeDeleted] = useState(false);
  /**
   * Set when the session ends here (with the `leaving` state, but at once — the clean-up may finish before React renders);
   * cleared when another tab signs this one in again meanwhile (its `signedIn` message, W13): then there is no landing.
   */
  const leaving = useRef(false);
  const leaveNow = useRef(() => { if (leaving.current) toLanding.current(); });
  const pendingReauth = useRef<Promise<boolean> | null>(null);
  /** The open “sign in again” dialog's answer (another tab's sign-in can settle it, W13). */
  const reauthRef = useRef<{ resolve(ok: boolean): void } | null>(null);
  /** The account is (or may be) being deleted: its sessions are revoked, so a 401 is expected and never asks to sign in again. */
  const deleted = useRef(false);
  const deletionOpen = useRef(false);

  const source = useMemo(() => givenSource ?? firebaseIdTokenSource(), [givenSource]);
  /** This page load comes back from Google's sign-in (signInReturn.ts; taken before any page renders: the invite token). */
  const [returned] = useState(() => { const r = takeSignInReturn(); return r && source.redirectResult ? r : null; });
  const [arriving, setArriving] = useState(returned !== null);
  const [accessExpired, setAccessExpired] = useState(false);
  /** What a request's 401 does ([relogin] below: it needs the session, which needs the client). */
  const reloginRef = useRef<(error: Ended, sent: number) => Promise<boolean>>(() => Promise.resolve(false));
  /**
   * The client, and the session: the cookie asked through this client, one question at a time in one order (sessionCore.ts).
   * Every request notes that order as it goes out, so that its 401 can be told from news.
   */
  const [{ api, core }] = useState(() => {
    const made: { core: SessionCore | null } = { core: null };
    const client = new ApiClient({ baseUrl: apiBaseUrl, fetch: givenFetch, reauthenticate: (error, sent) => reloginRef.current(error, sent),
      sessionClock: () => made.core?.turn ?? 0, onAccessLogin: () => setAccessExpired(true) });
    made.core = new SessionCore(() => askCookie(client));
    return { api: client, core: made.core };
  });
  /** The session as rendered; what decides reads `core.state` (this one is a render behind). */
  const [state, setSessionState] = useState<SessionState>(() => core.state);
  /**
   * To the landing, once what this browser keeps of the account is cleaned up — and, when the end had the cookie asked again (a
   * sign-in crossed it), once that is answered: signed in after all, there is no landing ([leaving] is cleared).
   */
  const leaveWhenDone = useRef(() => {
    void cleaned.current
      .then(() => Promise.race([core.settled(), new Promise((r) => setTimeout(r, LEAVE_WAIT_MS))]))
      .then(() => leaveNow.current());
  }).current;
  /** To the other tabs (W13). A channel closed meanwhile says nothing, and does not stop what was being done. */
  const tell = useRef((message: SessionMessage) => {
    try {
      channelRef.current?.postMessage(message);
    } catch {
      // closed: the other tabs ask the cookie when they next need it
    }
  }).current;
  /**
   * This tab's session ended (W13): signed out here, the other tabs told (unless they told us: `followed`), and what this browser
   * keeps of the account cleaned up as [ending] says (forgetAccount.ts). Then the landing (web-simple: never the sign-in page):
   * at once when the person ended it here, after one dialog saying [why] when it ended elsewhere.
   */
  const endHere = useRef((why: StringKey | null, ending: SessionEnding, askedAt?: number) => {
    const current = core.state;
    const userId = current.status === 'signedIn' ? current.profile.userId : null;
    api.clearSession();
    setReplaced(null);
    setAccountKey('none');
    setNotice(null);
    leaving.current = true;
    // The newest thing known about the session; `out` as the hint, which the tab that ended it wrote already when this one only
    // follows. A sign-in learned since [askedAt], or a question still out, has the cookie asked again (sessionCore.ts).
    core.end({ told: ending === 'followed', askedAt });
    // Read before forgetAccount clears the intent.
    const ringing = userId !== null && ringOn(userId);
    if (userId) {
      setRingingStopped(ringing);
      if (ending !== 'followed') tell({ type: 'signedOut', userId, notice: why });
      cleaned.current = Promise.race([forgetAccount(userId, ending).catch(() => undefined), new Promise((r) => setTimeout(r, LEAVE_WAIT_MS))]);
    }
    // Another tab's plain sign-out (an older tab still says “signed out”) needs no words either — unless this browser rang.
    const reason = why && why !== 'web.signedOut' ? why : null;
    if (reason || ringing) setEnded({ why: reason, ringing });
    else leaveWhenDone();
  });
  /** Signed out here with a reason on the sign-in page (no server call: the session already ended). */
  const endSession = useRef((why: StringKey) => endHere.current(why, 'signedOut'));
  /**
   * The cookie has no session while this page is signed in. Ended on purpose elsewhere (another browser's sign-in, removed or
   * signed out from the phone, the account deleted): say why and go to the landing — signing in here again after a replacement
   * would sign that browser out (S1-d 14.7). Otherwise one “sign in again” dialog for every request waiting on it: true once the
   * same account is back.
   */
  const over = useRef((error: Ended): Promise<boolean> => {
    const why = endedWhy(error);
    if (why && !deleted.current) {
      reauthRef.current?.resolve(false);
      endSession.current(why);
      return Promise.resolve(false);
    }
    if (deletionOpen.current && !deleted.current) setMaybeDeleted(true);
    if (deleted.current || deletionOpen.current) return Promise.resolve(false);
    pendingReauth.current ??= new Promise<boolean>((resolve) => {
      setReauthNotice(null);
      const answer = { resolve: (ok: boolean) => { pendingReauth.current = null; reauthRef.current = null; setReauth(null); resolve(ok); } };
      reauthRef.current = answer;
      setReauth(answer);
    });
    return pendingReauth.current;
  }).current;
  /**
   * A request's 401 while signed in. It is about the session that request carried, and the browser's may be another by the time
   * it arrives (another tab signed in again): the cookie decides — asked after the request went out, one question for every 401
   * waiting (Codex H2: a late 401 used to end a session newer than its request). A session, the same account's: old news, the
   * request repeats there. None: [over]. While checking or signed out a 401 is just the answer; an account being deleted expects
   * it. Requests made by the question itself pass `relogin: false` (R1).
   */
  reloginRef.current = async (error, sent) => {
    const before = core.state;
    if (before.status !== 'signedIn' || deleted.current) return false;
    const account = before.profile.userId;
    const now = await core.since(sent);
    if (now.status !== 'signedIn' || now.profile.userId !== account || deleted.current) return false;
    const said = core.said;
    if (said?.session === 'in') return true;
    // No session — or the cookie could not be asked, and the 401 stands as it came.
    return over(said?.session === 'out' ? said.error ?? error : error);
  };
  const [signup, setSignup] = useState<{ suggestedName: string } | null>(null);
  /** The Google ID token waiting for the sign-up step (memory only, dropped when it is used or cancelled). */
  const pendingSignup = useRef<string | null>(null);
  /**
   * Another tab said it ended this account's session (W13), and the cookie is being asked about it ([fromOtherTab]): followed
   * with what that tab said once the cookie agrees. Null again as soon as a question asked after it is answered.
   */
  const told = useRef<{ userId: string; notice: StringKey | null } | null>(null);
  const toldTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  useEffect(() => () => {
    if (toldTimer.current) clearTimeout(toldTimer.current);
    told.current = null;
  }, []);

  // What the page does about each change of the session: the one place its state is set (sessionCore.ts).
  useEffect(() => core.listen(({ state: next, before, answer }: SessionChange) => {
    setSessionState(next);
    if (!answer) return; // ended here: [endHere] does the rest
    const followed = told.current;
    told.current = null;
    if (answer.session === 'in') {
      const was = before.status === 'signedIn' ? before.profile.userId : null;
      const userId = answer.profile.userId;
      if (was === userId) {
        reauthRef.current?.resolve(true); // a “sign in again” dialog here closes; its requests repeat in the session the cookie has now
        return;
      }
      // Signed in here now, or as another account (another tab's sign-in, W13): nothing loaded for the account before may be
      // shown or written again (pages are keyed on the account), and a sign-in half made here is over.
      reauthRef.current?.resolve(false);
      pendingSignup.current = null;
      setSignup(null);
      setNotice(null);
      setReplaced(null);
      setRingingStopped(false);
      leaving.current = false;
      setEnded(null); // a tab on its way out (leaving) is back: its “session ended” dialog goes, and so does the landing
      if (was) void forgetAccount(was, 'followed'); // the tab that signed in drops other accounts' data; here only this page's memory
      setAccountKey(userId);
      return;
    }
    if (before.status !== 'signedIn') return;
    if (followed && followed.userId === before.profile.userId) {
      // No session (or the cookie cannot be asked), as another tab said: this one follows, with that tab's word for why. The
      // tab that ended it cleaned up what the browser keeps.
      reauthRef.current?.resolve(false);
      endHere.current(followed.notice, 'followed');
    } else if (answer.session === 'out') {
      void over(answer.error);
    }
  }), [core, over]);

  // Start: is there a cookie session? Always asked on the app's pages — the hint (sessionHint.ts) only spares the public
  // landing a known 401, never decides here that this browser is signed out (Codex H2).
  useEffect(() => { void core.ask(); }, [core]);

  // Another tab signed in — it writes `in` as soon as its session answer sets the cookie, also when nothing else of its sign-in
  // gets through (its profile read failed: no message, Codex H2). Never an answer here, only a reason to ask the cookie: also
  // after this tab was told there is no session, and while its first question is still out (that answer is then dropped).
  useEffect(() => {
    const heard = (event: StorageEvent) => {
      if (event.key === SESSION_HINT_KEY && parseSessionHint(event.newValue)?.hint === 'in' && !deleted.current) void core.ask();
    };
    window.addEventListener('storage', heard);
    return () => window.removeEventListener('storage', heard);
  }, [core]);

  /**
   * A session answer set the cookie: this browser is signed in, whatever comes after (Codex H2: a profile read that timed out
   * left `out` behind). Every tab is told — `in` as the hint, the message — and so is this one: who is signed in is what the
   * cookie says when asked, not what this answer said (another tab's sign-in may have come after it).
   */
  const madeSession = useCallback(async (session: WebSession): Promise<Exchanged> => {
    setSessionHint('in');
    tell({ type: 'signedIn', userId: session.userId });
    const now = await core.ask();
    if (now.status !== 'signedIn' || core.said?.session !== 'in') return { notice: 'web.signInFailed' };
    if (now.profile.userId !== session.userId) return { profile: now.profile, adopted: true };
    void welcomeAccount(session.userId); // other accounts' settings and ledgers in this browser go (W13)
    return { profile: now.profile, replaced: replacedOf(session) };
  }, [core, tell]);

  /**
   * Google → session → the cookie asked, once. Returns the profile, the sign-up step (no Larmu account yet), or the notice to
   * show. [account]: the popup by default, or the account back from Google's page; [notices]: what a failure shows.
   */
  const exchangeOnce = useCallback(async (account: () => Promise<GoogleAccount> = () => source.googleAccount(),
    notices = FAILURE_NOTICE, recheck = false): Promise<Exchanged> => {
    let idToken: string;
    let googleName: string | null;
    try {
      ({ idToken, displayName: googleName } = await account());
    } catch (error) {
      return { notice: error instanceof SignInError ? notices[error.reason] : 'web.signInFailed' };
    }
    if (recheck) {
      // Signed in meanwhile (another tab, while Google was asked or the page came back): that session, not a new one — a new
      // one would sign the other out (free plan: one web sign-in). Not for “sign in again”, which means to make one.
      const now = core.state.status === 'signedIn' ? core.state : await core.ask();
      if (now.status === 'signedIn') return { profile: now.profile, adopted: true };
    }
    const session = await api.signIn(idToken, sentBrowserName());
    if (!session.ok) {
      const code = session.code;
      if (code === 'ENROLLMENT_REQUIRED') return { signup: { idToken, suggestedName: suggestedDisplayName(googleName) } };
      return { notice: SIGN_IN_CODES[code] ?? (code === NO_ANSWER && !isOnline() ? 'offline.login' : 'web.signInFailed') };
    }
    return madeSession(session.value);
  }, [api, core, madeSession, source]);

  /** The exchange: its own requests do not ask to sign in again (`/sessions/web`, the question's `relogin: false`). */
  const exchange = useCallback(async (account?: () => Promise<GoogleAccount>, notices?: typeof FAILURE_NOTICE, recheck?: boolean): Promise<Exchanged> => {
    if (!isOnline()) return { notice: 'offline.login' };
    return exchangeOnce(account, notices, recheck);
  }, [exchangeOnce]);

  /** One sign-in at a time: a key press while busy, the way back while a press is answered (Gemini review). */
  const signingIn = useRef(false);
  const signInWith = useCallback(async (account?: () => Promise<GoogleAccount>, notices?: typeof FAILURE_NOTICE) => {
    if (signingIn.current) return false;
    signingIn.current = true;
    setBusy(true);
    setNotice(null);
    try {
      const result = await exchange(account, notices, true);
      if ('profile' in result) {
        // Signed in: the cookie said so (the listener above). What is left is what only this sign-in's answer knows.
        if (!result.adopted) setReplaced(result.replaced ?? null);
        return true;
      }
      if ('signup' in result) {
        pendingSignup.current = result.signup.idToken;
        setSignup({ suggestedName: result.signup.suggestedName });
        return false;
      }
      setNotice(result.notice);
      return false;
    } finally {
      signingIn.current = false;
      setBusy(false);
    }
  }, [exchange]);
  /** On the way to Google (whole page): the browser's back button may bring this very page back from its cache. */
  const leavingForGoogle = useRef(false);
  const signIn = useCallback(async () => {
    if (core.state.status === 'signedIn') return true;
    // The popup where the page cannot leave and come back (it opens inside this click: nothing is awaited before it).
    if (!source.redirect || !source.canRedirect?.()) return signInWith();
    if (signingIn.current) return false;
    if (!isOnline()) { setNotice('offline.login'); return false; }
    signingIn.current = true;
    setBusy(true);
    setNotice(null);
    const stay = (why: StringKey | null) => {
      leavingForGoogle.current = false;
      forgetSignInReturn();
      signingIn.current = false;
      setBusy(false);
      setNotice(why);
    };
    // Signed in meanwhile (another tab or window of this browser): nowhere to go. The cookie is asked, never the hint (Codex H2)
    // — and what comes back is the newest question's answer, whichever asked it: another tab's sign-in heard while this one was
    // out is not put back by this one's late answer.
    if ((await core.ask()).status === 'signedIn') { stay(null); return true; }
    if (!rememberSignInReturn()) { stay('web.signInFailed'); return false; }
    leavingForGoogle.current = true;
    try {
      await source.redirect(); // the page is leaving; this returns only when it could not
      return false;
    } catch (error) {
      stay(error instanceof SignInError ? FAILURE_NOTICE[error.reason] : 'web.signInFailed');
      return false;
    }
  }, [core, signInWith, source]);
  useEffect(() => {
    const shown = (event: PageTransitionEvent) => {
      if (!event.persisted || !leavingForGoogle.current) return;
      // Back from Google's page by the back button, this page restored as it was: not on the way any more.
      leavingForGoogle.current = false;
      forgetSignInReturn();
      signingIn.current = false;
      setBusy(false);
      setNotice('web.signInCancelled');
    };
    window.addEventListener('pageshow', shown);
    return () => window.removeEventListener('pageshow', shown);
  }, []);
  /**
   * The way back from Google (once per page load, StrictMode's second effect run included): the page's address, then
   * Firebase's result → `POST /sessions/web` once, as a press would. Nothing back: the sign-in page again, with one line.
   */
  const handledReturn = useRef(false);
  useEffect(() => {
    const back = source.redirectResult;
    if (!returned || !back || handledReturn.current) return;
    if (state.status === 'signedIn') {
      // Back from Google, but this browser is signed in already (another tab meanwhile): nothing is sent; Firebase's result is
      // read only to be dropped.
      handledReturn.current = true;
      void back().catch(() => null);
      setArriving(false);
      return;
    }
    if (state.status !== 'signedOut') return;
    handledReturn.current = true;
    if (window.location.pathname + window.location.search !== returned.path) navigate(returned.path, { replace: true });
    void signInWith(async () => {
      const account = await back();
      if (!account) throw new SignInError('cancelled');
      return account;
    }, RETURN_NOTICE).finally(() => setArriving(false));
  }, [returned, signInWith, source, state.status]);

  const sessionEnded = useCallback((reason: string | undefined) => {
    const before = core.state;
    if (before.status !== 'signedIn' || deleted.current) return;
    const account = before.profile.userId;
    // The stream was opened with the session of then, and the browser's may be a newer one (another tab signed in again): the
    // cookie is asked, and its own 401 says why ([over]). Only when it cannot be asked does what the stream said stand.
    void core.ask().then((now) => {
      if (core.said?.session !== 'unknown' || now.status !== 'signedIn' || now.profile.userId !== account || deleted.current) return;
      const why = endedWhy({ code: 'SESSION_REVOKED', reason });
      if (!why) return;
      reauthRef.current?.resolve(false);
      endSession.current(why);
    });
  }, [core]);

  const signedIn = state.status === 'signedIn';
  // A toast's action that belongs to another account (실행 취소 of a delete) goes with it: signed out, or another account (Codex H1).
  const owner = state.status === 'signedIn' ? state.profile.userId : null;
  useEffect(() => { toast.keepOwner(owner); }, [owner, toast]);
  // An idle tab learns that its session ended elsewhere — or is another account's now — when it is looked at again, and within
  // a minute while shown (web-check bug 9): the cookie is asked, and its own 401 says why ([over]).
  useEffect(() => {
    if (!signedIn) return;
    let last = Date.now();
    const check = () => {
      if (document.visibilityState === 'hidden' || Date.now() - last < SESSION_CHECK_MIN_GAP_MS || !isOnline()) return;
      if (deleted.current || deletionOpen.current || pendingReauth.current) return;
      last = Date.now();
      void core.ask();
    };
    const timer = setInterval(check, SESSION_CHECK_MS);
    document.addEventListener('visibilitychange', check);
    window.addEventListener('focus', check);
    return () => { clearInterval(timer); document.removeEventListener('visibilitychange', check); window.removeEventListener('focus', check); };
  }, [signedIn, core]);

  const cancelSignup = useCallback(() => {
    pendingSignup.current = null;
    setSignup(null);
  }, []);

  /** Enroll (no age check, PRD rev 9), then the session with the same token. */
  const completeSignup = useCallback(async (displayName: string): Promise<boolean> => {
    const idToken = pendingSignup.current;
    const name = validDisplayName(displayName);
    if (!idToken || !name) return false;
    if (!isOnline()) { setNotice('offline.login'); return false; }
    setBusy(true);
    setNotice(null);
    try {
      const enrolled = await api.enroll({ idToken, termsVersion: TERMS_VERSION, privacyVersion: PRIVACY_VERSION, displayName: name,
        ...browserPreferences(lang) });
      if (!enrolled.ok) {
        if (enrolled.code === 'INVALID_DISPLAY_NAME') { setNotice('web.signup.nameRule'); return false; }
        cancelSignup();
        setNotice(enrolled.status === 401 ? 'web.signup.expired' : enrolled.code === 'ACCOUNT_DELETION_PENDING' ? 'web.deletionPending'
          : enrolled.code === NO_ANSWER && !isOnline() ? 'offline.login' : 'web.signInFailed');
        return false;
      }
      const session = await api.signIn(idToken, sentBrowserName());
      const result: Exchanged = session.ok ? await madeSession(session.value) : { notice: SIGN_IN_CODES[session.code] ?? 'web.signInFailed' };
      cancelSignup();
      if (!('profile' in result)) { setNotice('notice' in result ? result.notice : 'web.signInFailed'); return false; }
      if (!result.adopted) setReplaced(result.replaced ?? null);
      toast.show(t('web.signup.done'));
      return true;
    } finally {
      setBusy(false);
    }
  }, [api, cancelSignup, lang, madeSession, t, toast]);

  const reauthenticate = useCallback(async () => {
    const current = core.state;
    if (!reauth || current.status !== 'signedIn') return;
    setReauthBusy(true);
    setReauthNotice(null);
    try {
      const result = await exchange();
      if ('signup' in result) { setReauthNotice('web.reauthOtherAccount'); return; } // a Google account without Larmu: not this one
      if (!('profile' in result)) { setReauthNotice(result.notice); return; }
      // Signing in again is a web sign-in too: it may have signed another browser out.
      if (!result.adopted) setReplaced(result.replaced ?? null);
      // The cookie said who (the listener above). The same account: this dialog closed and its requests repeat. Another: nothing
      // loaded for the old one is shown or written again — here (keyed pages) and in every tab — and the page says so.
      if (result.profile.userId !== current.profile.userId) toast.show(t('web.otherAccount'));
    } finally {
      setReauthBusy(false);
    }
  }, [core, exchange, reauth, t, toast]);

  const giveUpReauth = useCallback(() => {
    if (!reauth) return;
    reauth.resolve(false);
    // The session ran out and the person chose “later”: signed out, the ringing settings kept for the next sign-in.
    endHere.current(null, 'expired');
  }, [reauth]);

  const signOut = useCallback(async () => {
    // The server forgets the session and clears the cookie. Only an answer that it is gone (or was already: 401) ends it here:
    // with the cookie still there the landing would send the person straight back to their schedules (Gemini review).
    const askedAt = Date.now();
    const answer = await api.signOut(newIdempotencyKey());
    if (!answer.ok && answer.status !== 401) { toast.show(t('web.signOutFailed')); return; }
    endHere.current(null, 'signedOut', askedAt);
  }, [api, t, toast]);

  /**
   * Read the profile again (a preferences change, a new display name) — and the account: a `/ring-plan` about another account
   * (another tab signed in as someone else, W13) switches this tab to it. The cookie is asked, as everywhere.
   */
  const reloadProfile = useCallback(async () => { await core.ask(); }, [core]);

  /**
   * Another tab of this browser signed in or out (W13): this one follows — what the cookie says, as with every other sign
   * that it changed. Signed in there: whose session it is now, the cookie says (and the CSRF token is the new session's).
   * Signed out there: the cookie is asked whether there is still none (a newer sign-in may have crossed the message — then this
   * page stays); none, or it cannot be asked: followed, with that tab's word for why — after [FOLLOW_WAIT_MS] at the latest,
   * so that a sign-out is never kept from the other tabs by an answer that does not come.
   */
  const fromOtherTab = useCallback((message: SessionMessage) => {
    if (!message || deleted.current) return;
    if (message.type === 'signedIn') { void core.ask(); return; }
    if (message.type !== 'signedOut') return;
    const current = core.state;
    if (current.status !== 'signedIn' || current.profile.userId !== message.userId) return;
    const heard = { userId: message.userId, notice: message.notice };
    told.current = heard;
    void core.ask();
    if (toldTimer.current) clearTimeout(toldTimer.current);
    toldTimer.current = setTimeout(() => {
      toldTimer.current = null;
      if (told.current !== heard) return; // answered meanwhile
      told.current = null;
      const now = core.state;
      if (now.status !== 'signedIn' || now.profile.userId !== heard.userId || deleted.current) return;
      reauthRef.current?.resolve(false);
      endHere.current(heard.notice, 'followed');
    }, FOLLOW_WAIT_MS);
  }, [core]);
  useEffect(() => {
    if (!channel) return;
    channel.onmessage = (event) => { fromOtherTab(event.data as SessionMessage); };
    return () => { channel.onmessage = null; };
  }, [channel, fromOtherTab]);

  const prepareSignIn = useCallback(() => source.prepare(), [source]);

  const confirmIdentity = useCallback(async (): Promise<{ validUntil: number } | { notice: StringKey | null }> => {
    if (!isOnline()) return { notice: 'web.offlineWrite' };
    let idToken: string;
    try {
      ({ idToken } = await source.googleAccount());
    } catch (error) {
      return { notice: error instanceof SignInError ? FAILURE_NOTICE[error.reason] : 'web.signInFailed' };
    }
    const result = await api.reauth(idToken);
    if (result.ok) return { validUntil: Date.parse(result.value.validUntil) };
    if (result.kind === 'REAUTH' && result.code !== 'REAUTH_STALE') return { notice: 'web.reauthFailed' };
    return { notice: result.code === 'REAUTH_SUBJECT_MISMATCH' ? 'web.reauthOtherAccount' : result.code === NO_ANSWER ? 'web.offlineWrite' : 'web.reauthFailed' };
  }, [api, source]);

  const accountDeletionAccepted = useCallback((job: DeletionJob) => {
    deleted.current = true;
    api.clearSession();
    setDeletion(job);
    // Every session of the account ended: the other tabs sign out, and this browser forgets the account (ringing stops here too).
    const current = core.state;
    if (current.status === 'signedIn') {
      setRingingStopped(ringOn(current.profile.userId));
      tell({ type: 'signedOut', userId: current.profile.userId, notice: 'web.delDone' });
      const userId = current.profile.userId;
      cleaned.current = Promise.race([forgetAccount(userId, 'deleted').catch(() => undefined), new Promise((r) => setTimeout(r, LEAVE_WAIT_MS))]);
    }
  }, [api, core, tell]);
  const deletionUnanswered = useCallback((open: boolean) => { deletionOpen.current = open; }, []);
  const signOutAfterDeletion = useCallback((after: StringKey = 'web.delDone') => {
    // The server already ended every session of the account (and cleared nothing in this browser it needs): sign out here,
    // then the landing (web-simple). [after] was the sign-in page's note; the person has just read the status or the dialog.
    void after;
    api.clearSession();
    setReplaced(null);
    setAccountKey('none');
    setNotice(null);
    leaving.current = true;
    core.end();
    setDeletion(null);
    setMaybeDeleted(false);
    deleted.current = false;
    deletionOpen.current = false;
    leaveWhenDone();
  }, [api, core, leaveWhenDone]);

  const dismissReplaced = useCallback(() => setReplaced(null), []);

  const value = useMemo<SessionValue>(() => ({ state, api, accountKey, busy, arriving, notice, prepareSignIn, signIn, signOut, reloadProfile, confirmIdentity,
    signup, completeSignup, cancelSignup, sessionEnded, deletion, accountDeletionAccepted, deletionUnanswered, signOutAfterDeletion, ringingStopped, replaced,
    dismissReplaced, accessExpired }),
  [state, api, accountKey, busy, arriving, notice, prepareSignIn, signIn, signOut, reloadProfile, confirmIdentity, signup, completeSignup, cancelSignup, sessionEnded,
    deletion, accountDeletionAccepted, deletionUnanswered, signOutAfterDeletion, ringingStopped, replaced, dismissReplaced, accessExpired]);

  return (
    <SessionContext.Provider value={value}>
      {children}
      <Dialog open={reauth !== null} onClose={giveUpReauth} title={t('web.sessionEndedTitle')} description={t('web.sessionEndedBody')}
        actions={<>
          <Button onClick={giveUpReauth} disabled={reauthBusy}>{t('common.later')}</Button>
          <Button variant="primary" onClick={() => { void reauthenticate(); }} onFocus={prepareSignIn} disabled={reauthBusy} aria-busy={reauthBusy}>
            {t(reauthBusy ? 'web.signingIn' : 'web.signInAgain')}
          </Button>
        </>}>
        {reauthNotice ? <p className="notice-line" role="alert">{t(reauthNotice)}</p> : null}
      </Dialog>
      {/* The session ended: why, in one line, and whether this browser stopped ringing; then the landing. */}
      <Dialog open={ended !== null} role="alertdialog" dismissible={false}
        title={ended ? t((ended.why && ENDED_TITLE[ended.why]) || 'web.end.generic') : ''}
        description={ended?.ringing ? t('web.ring.signedOutNoRing') : undefined}
        actions={<Button variant="primary" onClick={leaveWhenDone}>{t('common.ok')}</Button>} />
      <Dialog open={maybeDeleted} role="alertdialog" onClose={() => setMaybeDeleted(false)} title={t('web.delMaybeTitle')} description={t('web.delMaybe')}
        actions={<Button variant="primary" onClick={() => signOutAfterDeletion('web.delMaybeCheck')}>{t('set.logout')}</Button>} />
    </SessionContext.Provider>
  );
}

export function useSession(): SessionValue {
  const value = useContext(SessionContext);
  if (!value) throw new Error('useSession outside <SessionProvider>');
  return value;
}

/** The signed-in profile; only for components rendered inside the signed-in shell. */
export function useProfile(): Profile {
  const { state } = useSession();
  if (state.status !== 'signedIn') throw new Error('useProfile while signed out');
  return state.profile;
}
