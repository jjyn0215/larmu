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
import { chooserSkippedHere, forgetChooserSkip, skipChooserHere } from './fedcm';
import { firebaseIdTokenSource, SignInError, type GoogleAccount, type IdTokenSource } from './googleSignIn';
import { PRIVACY_VERSION, TERMS_VERSION } from './policy';
import { FREE_PLAN } from './plan';
import { navigate } from '../router/router';
import { forgetSignInReturn, rememberSignInReturn, takeSignInReturn } from './signInReturn';
import { parseSessionHint, SESSION_HINT_KEY, setSessionHint } from './sessionHint';
import { askCookie, SessionCore, type SessionChange, type SessionState } from './sessionCore';
import { siteBase } from '../i18n/languages';
import { browserPreferences, enrollNotice, replacedOf, signInNotice, takeLandingSignIn, type ReplacedBrowsers } from './webSignIn';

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
  /**
   * A browser's QR sign-in finished (web-qr): the server answered the completion with the session cookie set — taken like a
   * Google sign-in's session answer (the other tabs told, the cookie asked, other accounts' data dropped, the browsers it signed
   * out shown). False: see [notice].
   */
  qrSignedIn(session: WebSession): Promise<boolean>;
  /**
   * The QR's completion is about to be asked (web-qr review L3): from then this is the page's one sign-in under way ([busy], no
   * Google press) until the returned release. Null: another sign-in is under way (the approval waits for it), or there is nothing
   * to sign in for ([qrSuperseded]).
   */
  qrClaim(): (() => void) | null;
  /**
   * A QR approval is not to be used (web-qr review M): this page is signed in or at Google's sign-up step, as the session is now —
   * not as the page last rendered it (a Google sign-in that just ended is not on screen yet). The approval is then cancelled.
   */
  qrSuperseded(): boolean;
  /** Make the account with [displayName] (16+ was confirmed before Google), then the session. False: see [notice]. */
  completeSignup(displayName: string): Promise<boolean>;
  cancelSignup(): void;
  /** The session's generation now (sessionCore.ts): what the event stream notes as it opens, for [sessionEnded]. */
  sessionGeneration(): number;
  /**
   * The event stream said its session ended (SSE `session-revoked`, S1-d). [opened]: the session's generation as that stream was
   * opened — said of an older one, it is not about the session this tab is in. Otherwise the cookie is asked anew, and its own
   * answer is followed: no session — why, in the cookie's own word; a session, or no answer — nothing ends.
   */
  sessionEnded(opened: number): void;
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
  /**
   * The last question about the session got nothing that tells (no answer in time, a network error, 5xx) while the browser says
   * it is online: the server is out of reach (the connection band says so). Until the next question is answered either way.
   */
  unreachable: boolean;
}

export { replacedOf, type ReplacedBrowsers } from './webSignIn';

export type DeletionJob = { jobId: string; statusToken: string | null };

const SessionContext = createContext<SessionValue | null>(null);

/**
 * This browser's name for its web device row (“Chrome · Windows”, orchestrator decision 2026-10-24; `WebSessionRequest`
 * `deviceName`, S1-d3), so that the other browser's notice and the ringer limit can say which browser. Made again from the
 * browser at every sign-in, never stored: it follows a browser or system update, and nothing about the browser is kept
 * here. The server keeps it only when it meets the G3 rule.
 */
const sentBrowserName = () => browserDeviceName();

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
/** While the server is out of reach, a shown tab (signed in or not) asks again this often. */
const UNREACHABLE_RETRY_MS = 30_000;
/** How long the landing waits for the clean-up of what the browser keeps, and for the cookie when the end had it asked again. */
const LEAVE_WAIT_MS = 3000;

/**
 * `adopted`: the session is not one this exchange made — this browser was signed in meanwhile (another tab), or by the time the
 * cookie was asked it was another account's: nothing of a session answer applies.
 */
type Exchanged = { profile: Profile; replaced?: ReplacedBrowsers | null; adopted?: boolean } | { notice: StringKey | null }
  | { signup: { idToken: string; suggestedName: string } };

/** A 401's body, as far as the session reads it. */
type Ended = { code?: string; reason?: string | null } | undefined;

const FAILURE_NOTICE: Record<SignInError['reason'], StringKey | null> = {
  cancelled: null,
  popupBlocked: 'web.popupBlocked',
  network: 'offline.login',
  unavailable: 'web.signInUnavailable',
  failed: 'web.signInFailed',
  noChooser: null,
};
/** Back from Google without an account (the person went back or said no): the page says so in one line. */
const RETURN_NOTICE: Record<SignInError['reason'], StringKey | null> = { ...FAILURE_NOTICE, cancelled: 'web.signInCancelled' };
/** The browser's account chooser closed or not shown: a sign-in not finished (certainly broken has no line: Google's page follows at once). */
const CHOOSER_NOTICE: Record<SignInError['reason'], StringKey | null> = { ...FAILURE_NOTICE, cancelled: 'web.signInCancelled' };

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

/**
 * Under the ended dialog's title: for a browser replaced by a sign-in elsewhere, that signing in here again signs that browser
 * out (FR-031, the revoked side); and whether this browser stopped ringing.
 */
function endedDescription(ended: { why: StringKey | null; ringing: boolean } | null, t: (key: StringKey) => string): string | undefined {
  if (!ended) return undefined;
  const lines = [ended.why === 'web.sessionReplaced' ? t('web.end.replacedAgain') : null, ended.ringing ? t('web.ring.signedOutNoRing') : null];
  return lines.filter(Boolean).join(' ') || undefined;
}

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
 * another tab signed in or out, when a request got 401 or the event stream said “revoked”, and while a signed-in tab is shown.
 * Only the cookie's own “no session” ends a signed-in page; a question that gets no answer changes nothing.
 * Signing in leaves the page for Google's own sign-in and comes back (user decision 2026-12-02; the popup where it cannot,
 * googleSignIn.ts). The checks made in the middle of a signed-in page keep the popup, so that the page keeps what it holds: a
 * session that ran out asks the user to sign in again in a dialog (a popup needs their click). No request is sent again after a
 * 401 (5th round: what was asked of one session is not done in another) — the person makes it again; the recent sign-in before
 * export or deletion keeps its step.
 */
export function SessionProvider({ children, fetch: givenFetch, tokenSource: givenSource, sessionChannel, leave }: SessionProviderProps) {
  const { t, lang, browserLang } = useI18n();
  const langRef = useRef(browserLang);
  langRef.current = browserLang;
  const leaveRef = useRef(leave ?? ((url: string) => window.location.assign(url)));
  /** To the landing in this browser's language (`/`, `/en/`…): the account's was for the session only (I18nProvider.follow). */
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
  /** Whose [busy] it is: a sign-in that ends clears it only while it is still its own (web-qr review L3). */
  const busyOwner = useRef<object | null>(null);
  const holdBusy = useCallback(() => {
    const owner = {};
    busyOwner.current = owner;
    setBusy(true);
    return owner;
  }, []);
  const dropBusy = useCallback((owner: object | null) => {
    if (owner === null || busyOwner.current !== owner) return;
    busyOwner.current = null;
    setBusy(false);
  }, []);
  const [notice, setNotice] = useState<StringKey | null>(null);
  const [accountKey, setAccountKey] = useState('none');
  /** The open “sign in again” dialog (null: none). */
  const [reauth, setReauth] = useState<{ close(): void } | null>(null);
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
  /** The open “sign in again” dialog, as the callbacks made once see it (another tab's sign-in closes it, W13). */
  const reauthRef = useRef<{ close(): void } | null>(null);
  /** The account is (or may be) being deleted: its sessions are revoked, so a 401 is expected and never asks to sign in again. */
  const deleted = useRef(false);
  const deletionOpen = useRef(false);

  const source = useMemo(() => givenSource ?? firebaseIdTokenSource(), [givenSource]);
  /** This page load comes back from Google's sign-in (signInReturn.ts; taken before any page renders: the invite token). */
  const [returned] = useState(() => { const r = takeSignInReturn(); return r && source.redirectResult ? r : null; });
  const [arriving, setArriving] = useState(returned !== null);
  /** A sign-in just made on the landing's Google button (webSignIn.ts): what only its answer knew, for this account. */
  const landed = useRef(takeLandingSignIn());
  /** For the session listener (made once per client): the words and toasts of now. */
  const sayRef = useRef({ t, toast });
  sayRef.current = { t, toast };
  const [accessExpired, setAccessExpired] = useState(false);
  const [unreachable, setUnreachableState] = useState(false);
  /** [unreachable] as last set, for listeners that outlive a render (the `online` one). */
  const outOfReach = useRef(false);
  const setUnreachable = useCallback((value: boolean) => { outOfReach.current = value; setUnreachableState(value); }, []);
  /** What a request's 401 does ([unauthorized] below: it needs the session, which needs the client). */
  const unauthorizedRef = useRef<(error: Ended, sent: number) => Promise<boolean>>(() => Promise.resolve(true));
  /**
   * The client, and the session: the cookie asked through this client, one question at a time in one order (sessionCore.ts).
   * Every request goes out in the session's generation of then, with that generation's CSRF token — so what its answer says
   * about the session (401, a refused token) can be told from news about the one this tab is in now.
   */
  const [{ api, core }] = useState(() => {
    const made: { core: SessionCore | null } = { core: null };
    const client = new ApiClient({ baseUrl: apiBaseUrl, fetch: givenFetch, onAccessLogin: () => setAccessExpired(true), session: {
      now: () => ({ generation: made.core?.generation ?? 0, csrf: made.core?.csrf ?? null }),
      unauthorized: (error, sent) => unauthorizedRef.current(error, sent),
      // A refused token: the cookie is asked anew — and the write goes once more only if this is still the session it went out
      // in (the same account under the same token). Another session's token is never fetched for it.
      refused: async (sent) => {
        const session = made.core;
        if (!session || sent !== session.generation) return false;
        await session.fresh();
        return sent === session.generation && session.state.status === 'signedIn' && session.said?.session === 'in';
      },
    } });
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
    setReplaced(null);
    setAccountKey('none');
    setNotice(null);
    leaving.current = true;
    // The newest thing known about the session — its generation is over, and its CSRF token goes with it; `out` as the hint,
    // which the tab that ended it wrote already when this one only follows. A sign-in learned since [askedAt], or a question
    // still out, has the cookie asked again (sessionCore.ts).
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
   * The cookie has no session while this page is signed in — its own answer, [error] its word for why. Ended on purpose
   * elsewhere (another browser's sign-in, removed or signed out from the phone, the account deleted): say why and go to the
   * landing — signing in here again after a replacement would sign that browser out (S1-d 14.7). Otherwise one “sign in again”
   * dialog, which stays until the person signs in or says “later” (or another tab signs in). Nothing waits on it: no request is
   * sent again afterwards.
   */
  const over = useRef((error: Ended): void => {
    const why = endedWhy(error);
    if (why && !deleted.current) {
      reauthRef.current?.close();
      endSession.current(why);
      return;
    }
    if (deletionOpen.current && !deleted.current) setMaybeDeleted(true);
    if (deleted.current || deletionOpen.current || reauthRef.current) return;
    setReauthNotice(null);
    const dialog = { close: () => { reauthRef.current = null; setReauth(null); } };
    reauthRef.current = dialog;
    setReauth(dialog);
  }).current;
  /**
   * A request's 401 (5th round). It is about the session the request went out in ([sent]: that generation):
   * - an older generation's — this tab has signed out, in again or as someone else since: old news. Nothing about the session
   *   this tab is in now (Codex H: such a 401 used to be taken for the new session's, and its write sent again there);
   * - this generation's: the cookie is asked anew — a question sent after the 401 arrived, never an answer from before it — and
   *   that answer is followed (the listener below): no session — [over], with the cookie's word for why; a session (the 401 was
   *   older than a sign-in elsewhere), or no answer — nothing ends.
   * The request itself is never sent again. True: the page says what became of the session (over, or no longer the account's
   * that asked) — false: nothing was said, the failure is the caller's to show. While checking or signed out a 401 is just the
   * answer; an account being deleted expects it. Requests made by the question itself pass `relogin: false` (R1).
   */
  unauthorizedRef.current = async (_error, sent) => {
    const before = core.state;
    if (before.status !== 'signedIn' || deleted.current) return true;
    const account = before.profile.userId;
    // Old news: the page that asked is still here only when the account is the same (its pages are keyed on it).
    if (sent !== core.generation) return core.accountOf(sent) !== account;
    const now = await core.fresh();
    if (now.status !== 'signedIn' || now.profile.userId !== account || deleted.current) return true;
    return core.said?.session === 'out'; // [over] has said so
  };
  const [signup, setSignup] = useState<{ suggestedName: string } | null>(null);
  /** The Google ID token waiting for the sign-up step (memory only, dropped when it is used or cancelled). */
  const pendingSignup = useRef<string | null>(null);
  /**
   * Another tab said it ended this account's session (W13), and the cookie is being asked about it ([fromOtherTab]): followed
   * with what that tab said once the cookie agrees. It is about one session — the one this tab was in as it heard
   * ([generation]) — and kept only while that may still be the cookie's: until the cookie tells (no session, or a session:
   * dropped either way), another tab signs in (its `signedIn` message, sent by every sign-in as it sets the cookie: whatever the
   * cookie holds now is newer than the message), or this tab's generation changes. An answer that does not come leaves it for
   * the next question. Even when it applies, the cookie's own word for why comes first (the listener).
   */
  const told = useRef<{ userId: string; notice: StringKey | null; generation: number } | null>(null);
  useEffect(() => () => { told.current = null; }, []);

  // What the page does about each change of the session: the one place its state is set (sessionCore.ts).
  useEffect(() => core.listen(({ state: next, before, answer }: SessionChange) => {
    setSessionState(next);
    if (!answer) { setUnreachable(false); return; } // ended here: [endHere] does the rest
    // Nothing that tells (no answer in time, a network error, offline, a proxy's page): nothing changes — the page and what the
    // tab holds stay, and the connection band says what it can (5th round: a question without an answer used to end the
    // session after 3 s) — offline, Access's sign-in, or else that the server is out of reach, until the next answer.
    if (answer.session === 'unknown') { setUnreachable(true); return; }
    setUnreachable(false);
    const followed = told.current;
    told.current = null;
    if (answer.session === 'in') {
      const was = before.status === 'signedIn' ? before.profile.userId : null;
      const userId = answer.profile.userId;
      if (was === userId) {
        reauthRef.current?.close(); // the cookie has a session of this account again: a “sign in again” dialog here closes
        return;
      }
      // Signed in here now, or as another account (another tab's sign-in, W13): nothing loaded for the account before may be
      // shown or written again (pages are keyed on the account), and a sign-in half made here is over.
      reauthRef.current?.close();
      pendingSignup.current = null;
      setSignup(null);
      setNotice(null);
      setReplaced(null);
      setRingingStopped(false);
      leaving.current = false;
      setEnded(null); // a tab on its way out (leaving) is back: its “session ended” dialog goes, and so does the landing
      if (was) void forgetAccount(was, 'followed'); // the tab that signed in drops other accounts' data; here only this page's memory
      setAccountKey(userId);
      // Signed in on the landing a moment ago (this tab): the browsers that sign-in signed out (FR-031), and the new account.
      const fromLanding = landed.current;
      landed.current = null;
      if (fromLanding?.userId === userId) {
        // The landing dropped other accounts' data before it opened the app (with or without this record); again here, in case
        // the page change cut its database part short (idempotent).
        void welcomeAccount(userId);
        setReplaced(fromLanding.replaced);
        if (fromLanding.signedUp) sayRef.current.toast.show(sayRef.current.t('web.signup.done'));
      }
      return;
    }
    if (before.status !== 'signedIn') return;
    // No session, as another tab said of the session this tab is in: this one follows, with that tab's word for why (the tab
    // that ended it cleaned up what the browser keeps) — unless the cookie gives its own (removed from the phone, replaced…):
    // that is about the session the cookie holds now, whatever the message was about.
    if (followed && followed.userId === before.profile.userId && followed.generation === core.generation && !endedWhy(answer.error)) {
      reauthRef.current?.close();
      endHere.current(followed.notice, 'followed');
    } else {
      over(answer.error);
    }
  }), [core, over, setUnreachable]);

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
      return { notice: signInNotice(code) };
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
    const owner = holdBusy();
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
      dropBusy(owner);
    }
  }, [dropBusy, exchange, holdBusy]);
  /** The session core's state, not the last render's, and the sign-up step's token (set before its step is shown): review M. */
  const qrSuperseded = useCallback(() => core.state.status === 'signedIn' || pendingSignup.current !== null, [core]);
  /**
   * The QR's completion (web-qr): held as the one sign-in under way from before it is asked until its session is taken (or not),
   * as a Google press is — Google's button waits meanwhile, and an approval waits for a press already under way.
   */
  const qrClaim = useCallback((): (() => void) | null => {
    if (signingIn.current || qrSuperseded()) return null;
    signingIn.current = true;
    const owner = holdBusy();
    setNotice(null);
    let held = true;
    return () => {
      if (!held) return;
      held = false;
      signingIn.current = false;
      dropBusy(owner);
    };
  }, [dropBusy, holdBusy, qrSuperseded]);
  /** The QR's completion set the cookie (web-qr): the same handling as a Google sign-in's session answer (inside [qrClaim]). */
  const qrSignedIn = useCallback(async (session: WebSession): Promise<boolean> => {
    const result = await madeSession(session);
    if (!('profile' in result)) { setNotice('notice' in result ? result.notice : 'web.signInFailed'); return false; }
    if (!result.adopted) setReplaced(result.replaced ?? null);
    return true;
  }, [madeSession]);
  /** On the way to Google (whole page): the browser's back button may bring this very page back from its cache. */
  const leavingForGoogle = useRef(false);
  /** That press's [busy]. */
  const leavingBusy = useRef<object | null>(null);
  /** The browser's account chooser was tried in this tab and did not sign in: Google's page from then on (fedcm.ts, sessionStorage). */
  const chooserDone = useRef(false);
  useEffect(() => {
    // A session made in this tab (the chooser, Google's page, the popup, the QR, or one found): the skip was for the next press only.
    if (state.status !== 'signedIn') return;
    chooserDone.current = false;
    forgetChooserSkip();
  }, [state.status]);
  const signIn = useCallback(async () => {
    if (core.state.status === 'signedIn') return true;
    // The browser's own Google account chooser first (FedCM, user decision 2026-12-09), opened in this very press — nothing is
    // awaited before it. The account picked makes the session as the popup's does (signed in meanwhile elsewhere: that session).
    // Certainly broken (fedcm.ts: an answer that does not work, Firebase refusing its token, not shown twice in a row): Google's
    // page in this same press. Closed (or not shown: the browser does not tell them apart), or another failure: one line, and the
    // next press in this tab goes to Google's page — another tab asks the chooser again. Offline: said, and the chooser stays.
    const fedCm = source.fedCm;
    const skipChooser = () => { chooserDone.current = true; skipChooserHere(); };
    if (fedCm && !chooserDone.current && !chooserSkippedHere() && source.canFedCm?.()) {
      if (signingIn.current) return false;
      if (!isOnline()) { setNotice('offline.login'); return false; }
      let toGoogle = false;
      const done = await signInWith(async () => {
        try {
          return await fedCm();
        } catch (error) {
          const reason = error instanceof SignInError ? error.reason : 'failed';
          if (reason === 'noChooser') toGoogle = true;
          else if (reason !== 'network') skipChooser();
          throw error;
        }
      }, CHOOSER_NOTICE);
      if (!toGoogle) return done;
      skipChooser();
    }
    // The popup where the page cannot leave and come back (it opens inside this click: nothing is awaited before it).
    if (!source.redirect || !source.canRedirect?.()) return signInWith();
    if (signingIn.current) return false;
    if (!isOnline()) { setNotice('offline.login'); return false; }
    signingIn.current = true;
    const owner = holdBusy();
    leavingBusy.current = owner;
    setNotice(null);
    const stay = (why: StringKey | null) => {
      leavingForGoogle.current = false;
      forgetSignInReturn();
      signingIn.current = false;
      if (leavingBusy.current === owner) leavingBusy.current = null;
      dropBusy(owner);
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
  }, [core, dropBusy, holdBusy, signInWith, source]);
  useEffect(() => {
    const shown = (event: PageTransitionEvent) => {
      if (!event.persisted || !leavingForGoogle.current) return;
      // Back from Google's page by the back button, this page restored as it was: not on the way any more.
      leavingForGoogle.current = false;
      forgetSignInReturn();
      signingIn.current = false;
      dropBusy(leavingBusy.current);
      leavingBusy.current = null;
      setNotice('web.signInCancelled');
    };
    window.addEventListener('pageshow', shown);
    return () => window.removeEventListener('pageshow', shown);
  }, [dropBusy]);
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

  const sessionGeneration = useCallback(() => core.generation, [core]);
  // The stream's “revoked” is about the session it was opened in — as a request's 401 is about the one it went out in
  // ([unauthorized]): an older generation's is old news; this one's has the cookie asked anew, and the cookie's own 401 says why
  // ([over], the listener above). What the stream said is never taken for the answer.
  const sessionEnded = useCallback((opened: number) => {
    if (core.state.status !== 'signedIn' || deleted.current || opened !== core.generation) return;
    void core.fresh();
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
      if (document.visibilityState === 'hidden' || Date.now() - last < SESSION_CHECK_MIN_GAP_MS || !isOnline() || core.asking) return;
      if (deleted.current || deletionOpen.current || reauthRef.current) return;
      last = Date.now();
      void core.ask();
    };
    const timer = setInterval(check, SESSION_CHECK_MS);
    document.addEventListener('visibilitychange', check);
    window.addEventListener('focus', check);
    return () => { clearInterval(timer); document.removeEventListener('visibilitychange', check); window.removeEventListener('focus', check); };
  }, [signedIn, core]);

  // The server out of reach, or a question still out, as the connection comes back: asked again at once, so the band says what is
  // so now and not what the last question was told. Listened to from the start (6th review): a question that went out offline
  // and is still waiting for its time-out as the browser comes back online is out of reach only after the event has passed.
  useEffect(() => {
    const back = () => { if (outOfReach.current || core.asking) void core.ask(); };
    window.addEventListener('online', back);
    return () => window.removeEventListener('online', back);
  }, [core]);
  // While out of reach the band is never left for good: a shown tab asks again every half minute — before signing in too
  // (the sign-in page, public pages), where there is no minute's check.
  useEffect(() => {
    if (!unreachable) return;
    const retry = () => {
      if (document.visibilityState === 'hidden' || !isOnline() || core.asking) return;
      if (deleted.current || deletionOpen.current || reauthRef.current) return;
      void core.ask();
    };
    const timer = setInterval(retry, UNREACHABLE_RETRY_MS);
    return () => clearInterval(timer);
  }, [unreachable, core]);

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
    const owner = holdBusy();
    setNotice(null);
    try {
      const enrolled = await api.enroll({ idToken, termsVersion: TERMS_VERSION, privacyVersion: PRIVACY_VERSION, displayName: name,
        ...browserPreferences(lang) });
      if (!enrolled.ok) {
        const why = enrollNotice(enrolled);
        if (why !== 'web.signup.nameRule') cancelSignup();
        setNotice(why);
        return false;
      }
      const session = await api.signIn(idToken, sentBrowserName());
      const result: Exchanged = session.ok ? await madeSession(session.value) : { notice: signInNotice(session.code) };
      cancelSignup();
      if (!('profile' in result)) { setNotice('notice' in result ? result.notice : 'web.signInFailed'); return false; }
      if (!result.adopted) setReplaced(result.replaced ?? null);
      toast.show(t('web.signup.done'));
      return true;
    } finally {
      dropBusy(owner);
    }
  }, [api, cancelSignup, dropBusy, holdBusy, lang, madeSession, t, toast]);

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
      // The cookie said who (the listener above). The same account: this dialog closed, and the page is as it was — nothing is
      // sent again for it. Another: nothing loaded for the old one is shown or written again — here (keyed pages) and in every
      // tab — and the page says so.
      if (result.profile.userId !== current.profile.userId) toast.show(t('web.otherAccount'));
    } finally {
      setReauthBusy(false);
    }
  }, [core, exchange, reauth, t, toast]);

  const giveUpReauth = useCallback(() => {
    if (!reauth) return;
    reauth.close();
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
   * Signed out there: the message only asks — is there still no session? None: followed, with that tab's word for why. A
   * session (a newer sign-in crossed the message): this page stays. No answer (offline, a hung request): nothing changes — the
   * page, and what the tab holds (an invite on its way), are not given up for a message alone (5th round: after 3 s they
   * were); the next question that is answered settles it.
   */
  const fromOtherTab = useCallback((message: SessionMessage) => {
    if (!message || deleted.current) return;
    if (message.type === 'signedIn') {
      told.current = null; // signed in after any sign-out heard before: a newer session, which that message is not about
      void core.ask();
      return;
    }
    if (message.type !== 'signedOut') return;
    const current = core.state;
    if (current.status !== 'signedIn' || current.profile.userId !== message.userId) return;
    told.current = { userId: message.userId, notice: message.notice, generation: core.generation };
    void core.ask();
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
    setDeletion(job);
    // Every session of the account ended: the other tabs sign out, and this browser forgets the account (ringing stops here too).
    const current = core.state;
    if (current.status === 'signedIn') {
      setRingingStopped(ringOn(current.profile.userId));
      tell({ type: 'signedOut', userId: current.profile.userId, notice: 'web.delDone' });
      const userId = current.profile.userId;
      cleaned.current = Promise.race([forgetAccount(userId, 'deleted').catch(() => undefined), new Promise((r) => setTimeout(r, LEAVE_WAIT_MS))]);
    }
  }, [core, tell]);
  const deletionUnanswered = useCallback((open: boolean) => { deletionOpen.current = open; }, []);
  const signOutAfterDeletion = useCallback((after: StringKey = 'web.delDone') => {
    // The server already ended every session of the account (and cleared nothing in this browser it needs): sign out here,
    // then the landing (web-simple). [after] was the sign-in page's note; the person has just read the status or the dialog.
    void after;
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
  }, [core, leaveWhenDone]);

  const dismissReplaced = useCallback(() => setReplaced(null), []);

  const value = useMemo<SessionValue>(() => ({ state, api, accountKey, busy, arriving, notice, prepareSignIn, signIn, signOut, reloadProfile, confirmIdentity,
    signup, qrSignedIn, qrClaim, qrSuperseded, completeSignup, cancelSignup, sessionGeneration, sessionEnded, deletion, accountDeletionAccepted, deletionUnanswered, signOutAfterDeletion,
    ringingStopped, replaced, dismissReplaced, accessExpired, unreachable }),
  [state, api, accountKey, busy, arriving, notice, prepareSignIn, signIn, signOut, reloadProfile, confirmIdentity, signup, qrSignedIn, qrClaim, qrSuperseded, completeSignup, cancelSignup,
    sessionGeneration, sessionEnded, deletion, accountDeletionAccepted, deletionUnanswered, signOutAfterDeletion, ringingStopped, replaced, dismissReplaced,
    accessExpired, unreachable]);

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
        {/* Signing in again is a web sign-in too (FR-031): said before the button, as on the sign-in page. */}
        <p className="muted small">{t('web.login.limit', { n: FREE_PLAN.webSessions })}</p>
        {reauthNotice ? <p className="notice-line" role="alert">{t(reauthNotice)}</p> : null}
      </Dialog>
      {/* The session ended: why, in one line, and whether this browser stopped ringing; then the landing. Replaced by a sign-in
          elsewhere: also that signing in here again signs that browser out (FR-031). */}
      <Dialog open={ended !== null} role="alertdialog" dismissible={false}
        title={ended ? t((ended.why && ENDED_TITLE[ended.why]) || 'web.end.generic') : ''}
        description={endedDescription(ended, t)}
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
