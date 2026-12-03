import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { ApiClient, NO_ANSWER, newIdempotencyKey, type ApiResult, type WebSession } from '../api';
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
import { learnSessionHint, setSessionHint } from './sessionHint';
import { regionTag, siteBase, type Lang } from '../i18n/languages';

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

/** `adopted`: this browser was signed in meanwhile (another tab): its session, no new one made here. */
type Exchanged = { profile: Profile; replaced?: ReplacedBrowsers | null; adopted?: boolean } | { notice: StringKey | null }
  | { signup: { idToken: string; suggestedName: string } };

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
 * token kept in the client's memory. The web stores no token. On start the cookie session is probed with
 * `GET /sessions/csrf` + `GET /account/profile`.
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
  const [state, setSessionState] = useState<SessionState>({ status: 'checking' });
  /**
   * The session's changes in the order they were asked for (Codex H2): a read's answer is applied only when nothing asked after
   * it has decided first — the first check's late “no session” after another tab's sign-in was followed here, a profile read for
   * the account before a switch. What this tab does itself (a sign-in, a sign-out, an ending) decides at once, as the newest.
   */
  const asked = useRef(0);
  const decided = useRef(0);
  const setState = useRef((next: SessionState, at = ++asked.current) => {
    decided.current = Math.max(decided.current, at);
    setSessionState(next);
  }).current;
  /** A read of the session starts: its place in that order. */
  const ask = useRef(() => ++asked.current).current;
  /** Whether something asked after [at] has decided meanwhile (that read's answer is old news). */
  const stale = useRef((at: number) => at < decided.current).current;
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
  const stateRef = useRef(state);
  stateRef.current = state;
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
  // 401 while signed in: one dialog for every request waiting on it; while checking or signed out a 401 is just the answer.
  const relogin = useCallback((error: { code?: string; reason?: string | null } | undefined): Promise<boolean> => {
    const why = endedWhy(error);
    if (stateRef.current.status === 'signedIn' && why && !deleted.current) {
      // Ended on purpose elsewhere (another browser's sign-in, removed or signed out from the phone, the account deleted): say
      // why and go to the landing — signing in here again after a replacement would sign that browser out (S1-d 14.7).
      reauthRef.current?.resolve(false);
      endSession.current(why);
      return Promise.resolve(false);
    }
    if (stateRef.current.status === 'signedIn' && deletionOpen.current && !deleted.current) setMaybeDeleted(true);
    // Requests made while signing in pass `relogin: false` (R1): every other 401 meanwhile joins the dialog already open.
    if (stateRef.current.status !== 'signedIn' || deleted.current || deletionOpen.current) return Promise.resolve(false);
    pendingReauth.current ??= new Promise<boolean>((resolve) => {
      setReauthNotice(null);
      const answer = { resolve: (ok: boolean) => { pendingReauth.current = null; reauthRef.current = null; setReauth(null); resolve(ok); } };
      reauthRef.current = answer;
      setReauth(answer);
    });
    return pendingReauth.current;
  }, []);
  const [accessExpired, setAccessExpired] = useState(false);
  const [api] = useState(() => new ApiClient({ baseUrl: apiBaseUrl, fetch: givenFetch, reauthenticate: (error) => relogin(error),
    onAccessLogin: () => setAccessExpired(true) }));
  /**
   * This tab's session ended (W13): signed out here, the other tabs told (unless they told us: `followed`), and what this browser
   * keeps of the account cleaned up as [ending] says (forgetAccount.ts). Then the landing (web-simple: never the sign-in page):
   * at once when the person ended it here, after one dialog saying [why] when it ended elsewhere.
   */
  const endHere = useRef((why: StringKey | null, ending: SessionEnding) => {
    const current = stateRef.current;
    const userId = current.status === 'signedIn' ? current.profile.userId : null;
    api.clearSession();
    setSessionHint('out');
    setReplaced(null);
    setAccountKey('none');
    setNotice(null);
    leaving.current = true;
    setState({ status: 'leaving' });
    // Read before forgetAccount clears the intent.
    const ringing = userId !== null && ringOn(userId);
    if (userId) {
      setRingingStopped(ringing);
      if (ending !== 'followed') channelRef.current?.postMessage({ type: 'signedOut', userId, notice: why } satisfies SessionMessage);
      cleaned.current = Promise.race([forgetAccount(userId, ending).catch(() => undefined), new Promise((r) => setTimeout(r, 3000))]);
    }
    // Another tab's plain sign-out (an older tab still says “signed out”) needs no words either — unless this browser rang.
    const reason = why && why !== 'web.signedOut' ? why : null;
    if (reason || ringing) setEnded({ why: reason, ringing });
    else void cleaned.current.then(() => leaveNow.current());
  });
  /** Signed out here with a reason on the sign-in page (no server call: the session already ended). */
  const endSession = useRef((why: StringKey) => endHere.current(why, 'signedOut'));
  /**
   * Signed in as [userId] in this tab (W13): the other tabs follow, other accounts' local data goes, and this page forgets what
   * it held for the account before ([previous]).
   */
  const welcome = useRef((userId: string, previous: string | null, tellOthers = true) => {
    setRingingStopped(false);
    if (tellOthers) channelRef.current?.postMessage({ type: 'signedIn', userId } satisfies SessionMessage);
    if (previous && previous !== userId) void forgetAccount(previous, 'followed');
    if (tellOthers) void welcomeAccount(userId);
  });
  const [signup, setSignup] = useState<{ suggestedName: string } | null>(null);
  /** The Google ID token waiting for the sign-up step (memory only, dropped when it is used or cancelled). */
  const pendingSignup = useRef<string | null>(null);

  const loadProfile = useCallback(async (): Promise<ApiResult<Profile>> => api.profile(), [api]);
  /** The profile right after a session answer: a 401 there is the answer (R1), not a reason to sign in again. */
  const loadOwnProfile = useCallback(async (): Promise<ApiResult<Profile>> => api.profile({ relogin: false }), [api]);

  // Start: is there a cookie session? Always asked on the app's pages — the hint (sessionHint.ts) only spares the public
  // landing a known 401, never decides here that this browser is signed out (Codex H2).
  useEffect(() => {
    let live = true;
    const at = ask();
    // Back from Google, but this browser is signed in already (another tab meanwhile): nothing is sent; Firebase's result is
    // read only to be dropped.
    const signedInAlready = () => {
      if (!returned) return;
      void source.redirectResult?.().catch(() => null);
      setArriving(false);
    };
    (async () => {
      const askedAt = Date.now();
      const session = await api.csrfSession();
      if (!live) return;
      // Another tab's sign-in was followed here meanwhile (W13, the only change while checking): this older answer is not put
      // over it.
      if (stale(at)) { signedInAlready(); return; }
      if (session !== 'in') {
        // Only the API's own 401 says “no session” (Codex H2): no answer, a proxy or Access leaves the hint as it was, and a
        // sign-in in another tab after this probe went out is not undone by its late answer.
        if (session === 'out') learnSessionHint('out', askedAt);
        setState({ status: 'signedOut' }, at);
        return;
      }
      const profile = await loadProfile();
      if (!live) return;
      if (stale(at)) { signedInAlready(); return; }
      if (profile.ok) {
        setAccountKey(profile.value.userId);
        setState({ status: 'signedIn', profile: profile.value }, at);
        signedInAlready();
      } else {
        setState({ status: 'signedOut' }, at);
      }
    })();
    return () => { live = false; };
  }, [api, ask, loadProfile, returned, setState, source, stale]);

  /** After the session answer: the profile must be the same account. */
  const finishSignIn = useCallback(async (session: WebSession): Promise<Exchanged> => {
    const profile = await loadOwnProfile();
    if (!profile.ok || profile.value.userId !== session.userId) return { notice: 'web.signInFailed' };
    return { profile: profile.value, replaced: replacedOf(session) };
  }, [loadOwnProfile]);

  /**
   * Google → session → profile once. Returns the profile, the sign-up step (no Larmu account yet), or the notice to show.
   * [account]: the popup by default, or the account back from Google's page; [notices]: what a failure shows.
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
      const current = stateRef.current;
      if (current.status === 'signedIn') return { profile: current.profile, adopted: true };
      if (await api.refreshCsrf()) {
        const profile = await loadOwnProfile();
        if (profile.ok) return { profile: profile.value, adopted: true };
      }
    }
    const session = await api.signIn(idToken, sentBrowserName());
    if (!session.ok) {
      const code = session.code;
      if (code === 'ENROLLMENT_REQUIRED') return { signup: { idToken, suggestedName: suggestedDisplayName(googleName) } };
      return { notice: SIGN_IN_CODES[code] ?? (code === NO_ANSWER && !isOnline() ? 'offline.login' : 'web.signInFailed') };
    }
    // The cookie is set: this browser is signed in, whatever the profile read after it brings (Codex H2: one that timed out left
    // `out` behind, and the landing went on skipping its check).
    setSessionHint('in');
    return finishSignIn(session.value);
  }, [api, finishSignIn, loadOwnProfile, source]);

  /** The exchange: its own requests do not ask to sign in again (`/sessions/web`, the profile with `relogin: false`). */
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
        setAccountKey(result.profile.userId);
        setReplaced(result.replaced ?? null);
        setState({ status: 'signedIn', profile: result.profile });
        if (!result.adopted) welcome.current(result.profile.userId, null); // an adopted session was told by its own tab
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
    if (stateRef.current.status === 'signedIn') return true;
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
    // Signed in meanwhile (another tab or window of this browser): nowhere to go. The cookie is asked, never the hint (Codex H2).
    if (await api.refreshCsrf()) {
      const profile = await loadOwnProfile();
      if (profile.ok) {
        stay(null);
        setAccountKey(profile.value.userId);
        setState({ status: 'signedIn', profile: profile.value });
        return true;
      }
    }
    if (!rememberSignInReturn()) { stay('web.signInFailed'); return false; }
    leavingForGoogle.current = true;
    try {
      await source.redirect(); // the page is leaving; this returns only when it could not
      return false;
    } catch (error) {
      stay(error instanceof SignInError ? FAILURE_NOTICE[error.reason] : 'web.signInFailed');
      return false;
    }
  }, [api, loadOwnProfile, signInWith, source]);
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
    if (!returned || !back || handledReturn.current || state.status !== 'signedOut') return;
    handledReturn.current = true;
    if (window.location.pathname + window.location.search !== returned.path) navigate(returned.path, { replace: true });
    void signInWith(async () => {
      const account = await back();
      if (!account) throw new SignInError('cancelled');
      return account;
    }, RETURN_NOTICE).finally(() => setArriving(false));
  }, [returned, signInWith, source, state.status]);

  const sessionEnded = useCallback((reason: string | undefined) => {
    if (stateRef.current.status !== 'signedIn' || deleted.current) return;
    const why = endedWhy({ code: 'SESSION_REVOKED', reason });
    if (why) endSession.current(why);
    else void loadProfile(); // its 401 opens the usual “sign in again”
  }, [loadProfile]);

  // An idle tab learns that its session ended elsewhere when it is looked at again, and within a minute while shown (web-check
  // bug 9): the profile's 401 says why (above). A success changes nothing here.
  const signedIn = state.status === 'signedIn';
  useEffect(() => { if (signedIn) setSessionHint('in'); }, [signedIn, accountKey]);
  // A toast's action that belongs to another account (실행 취소 of a delete) goes with it: signed out, or another account (Codex H1).
  const owner = state.status === 'signedIn' ? state.profile.userId : null;
  useEffect(() => { toast.keepOwner(owner); }, [owner, toast]);
  useEffect(() => {
    if (!signedIn) return;
    let last = Date.now();
    const check = () => {
      if (document.visibilityState === 'hidden' || Date.now() - last < SESSION_CHECK_MIN_GAP_MS || !isOnline()) return;
      if (deleted.current || deletionOpen.current || pendingReauth.current) return;
      last = Date.now();
      void api.profile();
    };
    const timer = setInterval(check, SESSION_CHECK_MS);
    document.addEventListener('visibilitychange', check);
    window.addEventListener('focus', check);
    return () => { clearInterval(timer); document.removeEventListener('visibilitychange', check); window.removeEventListener('focus', check); };
  }, [signedIn, api]);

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
      if (session.ok) setSessionHint('in'); // the cookie is set (Codex H2), as in exchangeOnce
      const result: Exchanged = session.ok ? await finishSignIn(session.value) : { notice: SIGN_IN_CODES[session.code] ?? 'web.signInFailed' };
      cancelSignup();
      if (!('profile' in result)) { setNotice('notice' in result ? result.notice : 'web.signInFailed'); return false; }
      setAccountKey(result.profile.userId);
      setReplaced(result.replaced ?? null);
      setState({ status: 'signedIn', profile: result.profile });
      welcome.current(result.profile.userId, null);
      toast.show(t('web.signup.done'));
      return true;
    } finally {
      setBusy(false);
    }
  }, [api, cancelSignup, finishSignIn, lang, t, toast]);

  const reauthenticate = useCallback(async () => {
    const current = stateRef.current;
    if (!reauth || current.status !== 'signedIn') return;
    setReauthBusy(true);
    setReauthNotice(null);
    try {
      const result = await exchange();
      if ('signup' in result) { setReauthNotice('web.reauthOtherAccount'); return; } // a Google account without Larmu: not this one
      if (!('profile' in result)) { setReauthNotice(result.notice); return; }
      // Signing in again is a web sign-in too: it may have signed another browser out.
      setReplaced(result.replaced ?? null);
      welcome.current(result.profile.userId, current.profile.userId);
      if (result.profile.userId === current.profile.userId) {
        setState({ status: 'signedIn', profile: result.profile });
        reauth.resolve(true);
        return;
      }
      // Another account: nothing loaded for the old one may be shown or written again — here (keyed pages) and in every tab.
      reauth.resolve(false);
      setAccountKey(result.profile.userId);
      setState({ status: 'signedIn', profile: result.profile });
      toast.show(t('web.otherAccount'));
    } finally {
      setReauthBusy(false);
    }
  }, [exchange, reauth, t, toast]);

  const giveUpReauth = useCallback(() => {
    if (!reauth) return;
    reauth.resolve(false);
    // The session ran out and the person chose “later”: signed out, the ringing settings kept for the next sign-in.
    endHere.current(null, 'expired');
  }, [reauth]);

  const signOut = useCallback(async () => {
    // The server forgets the session and clears the cookie. Only an answer that it is gone (or was already: 401) ends it here:
    // with the cookie still there the landing would send the person straight back to their schedules (Gemini review).
    const answer = await api.signOut(newIdempotencyKey());
    if (!answer.ok && answer.status !== 401) { toast.show(t('web.signOutFailed')); return; }
    endHere.current(null, 'signedOut');
  }, [api, t, toast]);

  /**
   * Read the profile again (a preferences change, a new display name) — and the account: a `/ring-plan` about another account
   * (another tab signed in as someone else, W13) switches this tab to it.
   */
  const reloadProfile = useCallback(async () => {
    const at = ask();
    const profile = await loadProfile();
    const current = stateRef.current;
    if (!profile.ok || current.status !== 'signedIn' || stale(at)) return;
    if (profile.value.userId !== current.profile.userId) {
      welcome.current(profile.value.userId, current.profile.userId, false);
      setAccountKey(profile.value.userId);
    }
    setState({ status: 'signedIn', profile: profile.value }, at);
  }, [ask, loadProfile, setState, stale]);

  /** Another tab of this browser signed in or out (W13): this one follows. */
  const fromOtherTab = useCallback(async (message: SessionMessage) => {
    const current = stateRef.current;
    if (!message || deleted.current) return;
    if (message.type === 'signedOut') {
      if (current.status !== 'signedIn' || current.profile.userId !== message.userId) return;
      reauthRef.current?.resolve(false);
      endHere.current(message.notice, 'followed'); // the tab that ended it cleaned up what the browser keeps
      return;
    }
    const at = ask();
    if (!(await api.refreshCsrf())) return; // the cookie is the new session's: so is the CSRF token now
    const now = stateRef.current;
    if (now.status === 'signedIn' && now.profile.userId === message.userId) {
      reauthRef.current?.resolve(true); // a “sign in again” dialog here closes; its requests repeat in the new session
      return;
    }
    const profile = await loadOwnProfile();
    // Signed out or in here meanwhile (asked after this message): that stands.
    if (!profile.ok || profile.value.userId !== message.userId || stale(at)) return;
    reauthRef.current?.resolve(false);
    pendingSignup.current = null;
    setSignup(null);
    setNotice(null);
    setReplaced(null);
    leaving.current = false;
    setEnded(null); // a tab on its way out (leaving) is back: its “session ended” dialog goes, and so does the landing
    welcome.current(message.userId, now.status === 'signedIn' ? now.profile.userId : null, false);
    setAccountKey(message.userId);
    setState({ status: 'signedIn', profile: profile.value }, at);
  }, [api, ask, loadOwnProfile, setState, stale]);
  useEffect(() => {
    if (!channel) return;
    channel.onmessage = (event) => { void fromOtherTab(event.data as SessionMessage); };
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
    const current = stateRef.current;
    if (current.status === 'signedIn') {
      setRingingStopped(ringOn(current.profile.userId));
      channelRef.current?.postMessage({ type: 'signedOut', userId: current.profile.userId, notice: 'web.delDone' } satisfies SessionMessage);
      const userId = current.profile.userId;
      cleaned.current = Promise.race([forgetAccount(userId, 'deleted').catch(() => undefined), new Promise((r) => setTimeout(r, 3000))]);
    }
  }, [api]);
  const deletionUnanswered = useCallback((open: boolean) => { deletionOpen.current = open; }, []);
  const signOutAfterDeletion = useCallback((after: StringKey = 'web.delDone') => {
    // The server already ended every session of the account (and cleared nothing in this browser it needs): sign out here,
    // then the landing (web-simple). [after] was the sign-in page's note; the person has just read the status or the dialog.
    void after;
    api.clearSession();
    setSessionHint('out');
    setReplaced(null);
    setAccountKey('none');
    setNotice(null);
    leaving.current = true;
    setState({ status: 'leaving' });
    setDeletion(null);
    setMaybeDeleted(false);
    deleted.current = false;
    deletionOpen.current = false;
    void cleaned.current.then(() => leaveNow.current());
  }, [api]);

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
        actions={<Button variant="primary" onClick={() => { void cleaned.current.then(() => leaveNow.current()); }}>{t('common.ok')}</Button>} />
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
