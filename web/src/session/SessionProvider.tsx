import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { ApiClient, NO_ANSWER, newIdempotencyKey, type ApiResult } from '../api';
import type { Profile } from '../api';
import { apiBaseUrl } from '../app/config';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { useToast } from '../layout/Toaster';
import { isOnline } from '../platform/online';
import { firebaseIdTokenSource, SignInError, type IdTokenSource } from './googleSignIn';

export type SessionState =
  | { status: 'checking' }
  | { status: 'signedOut' }
  | { status: 'signedIn'; profile: Profile };

export interface SessionValue {
  state: SessionState;
  api: ApiClient;
  /** Changes when the signed-in account changes: pages keyed on it drop everything they loaded for the old account. */
  accountKey: string;
  /** Sign-in in progress (popup open or session request running). */
  busy: boolean;
  /** Why the last sign-in did not finish (shown on the login page), or a note such as “signed out”. */
  notice: StringKey | null;
  prepareSignIn(): void;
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
}

export type DeletionJob = { jobId: string; statusToken: string | null };

const SessionContext = createContext<SessionValue | null>(null);

/** Server answers to `POST /sessions/web` that the login page explains (others: generic failure). */
const SIGN_IN_CODES: Record<string, StringKey> = {
  ENROLLMENT_REQUIRED: 'web.enrollRequired',
  ACCOUNT_DELETION_PENDING: 'web.deletionPending',
};

const FAILURE_NOTICE: Record<SignInError['reason'], StringKey | null> = {
  cancelled: null,
  popupBlocked: 'web.popupBlocked',
  network: 'offline.login',
  unavailable: 'web.signInUnavailable',
  failed: 'web.signInFailed',
};

export interface SessionProviderProps {
  children: ReactNode;
  /** Test/development doubles for the network and Google; production uses `fetch` and Firebase Google sign-in. */
  fetch?: typeof fetch;
  tokenSource?: IdTokenSource;
}

/**
 * W1 web session: Google (Firebase JS) → fresh ID token → `POST /sessions/web` → HttpOnly cookie set by the server, CSRF
 * token kept in the client's memory. The web stores no token. On start the cookie session is probed with
 * `GET /sessions/csrf` + `GET /account/profile`. A 401 later asks the user to sign in again in a dialog (a popup needs their
 * click); the request is repeated once with the same Idempotency-Key only if the same account comes back.
 */
export function SessionProvider({ children, fetch: givenFetch, tokenSource: givenSource }: SessionProviderProps) {
  const t = useT();
  const toast = useToast();
  const [state, setState] = useState<SessionState>({ status: 'checking' });
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<StringKey | null>(null);
  const [accountKey, setAccountKey] = useState('none');
  const [reauth, setReauth] = useState<{ resolve(ok: boolean): void } | null>(null);
  const [reauthBusy, setReauthBusy] = useState(false);
  const [reauthNotice, setReauthNotice] = useState<StringKey | null>(null);
  const [deletion, setDeletion] = useState<DeletionJob | null>(null);
  /** A 401 while a deletion request is unanswered: the account is probably being deleted (shown on any page, review R1). */
  const [maybeDeleted, setMaybeDeleted] = useState(false);
  const stateRef = useRef(state);
  stateRef.current = state;
  const pendingReauth = useRef<Promise<boolean> | null>(null);
  /** A Google → session → profile exchange is running: its own 401s are answers, not a reason to ask again. */
  const exchanging = useRef(false);
  /** The account is (or may be) being deleted: its sessions are revoked, so a 401 is expected and never asks to sign in again. */
  const deleted = useRef(false);
  const deletionOpen = useRef(false);

  const source = useMemo(() => givenSource ?? firebaseIdTokenSource(), [givenSource]);
  // 401 while signed in: one dialog for every request waiting on it; while checking or signed out a 401 is just the answer.
  const relogin = useCallback((): Promise<boolean> => {
    if (stateRef.current.status === 'signedIn' && deletionOpen.current && !deleted.current) setMaybeDeleted(true);
    if (stateRef.current.status !== 'signedIn' || exchanging.current || deleted.current || deletionOpen.current) return Promise.resolve(false);
    pendingReauth.current ??= new Promise<boolean>((resolve) => {
      setReauthNotice(null);
      setReauth({ resolve: (ok) => { pendingReauth.current = null; setReauth(null); resolve(ok); } });
    });
    return pendingReauth.current;
  }, []);
  const [api] = useState(() => new ApiClient({ baseUrl: apiBaseUrl, fetch: givenFetch, reauthenticate: () => relogin() }));

  const loadProfile = useCallback(async (): Promise<ApiResult<Profile>> => api.profile(), [api]);

  // Start: is there a cookie session?
  useEffect(() => {
    let live = true;
    (async () => {
      const hasSession = await api.refreshCsrf();
      if (!live) return;
      if (!hasSession) { setState({ status: 'signedOut' }); return; }
      const profile = await loadProfile();
      if (!live) return;
      if (profile.ok) {
        setAccountKey(profile.value.userId);
        setState({ status: 'signedIn', profile: profile.value });
      } else {
        setState({ status: 'signedOut' });
      }
    })();
    return () => { live = false; };
  }, [api, loadProfile]);

  /** Google → session → profile once. Returns the profile, or the notice to show. */
  const exchangeOnce = useCallback(async (): Promise<{ profile: Profile } | { notice: StringKey | null }> => {
    let idToken: string;
    try {
      idToken = await source.googleIdToken();
    } catch (error) {
      return { notice: error instanceof SignInError ? FAILURE_NOTICE[error.reason] : 'web.signInFailed' };
    }
    const session = await api.signIn(idToken);
    if (!session.ok) {
      const code = session.code;
      return { notice: SIGN_IN_CODES[code] ?? (code === NO_ANSWER && !isOnline() ? 'offline.login' : 'web.signInFailed') };
    }
    const profile = await loadProfile();
    if (!profile.ok || profile.value.userId !== session.value.userId) return { notice: 'web.signInFailed' };
    return { profile: profile.value };
  }, [api, loadProfile, source]);

  /** The exchange with re-login switched off for its own requests (a 401 there is the answer, not a new prompt). */
  const exchange = useCallback(async (): Promise<{ profile: Profile } | { notice: StringKey | null }> => {
    if (!isOnline()) return { notice: 'offline.login' };
    exchanging.current = true;
    try {
      return await exchangeOnce();
    } finally {
      exchanging.current = false;
    }
  }, [exchangeOnce]);

  const signIn = useCallback(async () => {
    setBusy(true);
    setNotice(null);
    try {
      const result = await exchange();
      if ('profile' in result) {
        setAccountKey(result.profile.userId);
        setState({ status: 'signedIn', profile: result.profile });
        return true;
      }
      setNotice(result.notice);
      return false;
    } finally {
      setBusy(false);
    }
  }, [exchange]);

  const reauthenticate = useCallback(async () => {
    const current = stateRef.current;
    if (!reauth || current.status !== 'signedIn') return;
    setReauthBusy(true);
    setReauthNotice(null);
    try {
      const result = await exchange();
      if (!('profile' in result)) { setReauthNotice(result.notice); return; }
      if (result.profile.userId === current.profile.userId) {
        setState({ status: 'signedIn', profile: result.profile });
        reauth.resolve(true);
        return;
      }
      // Another account: nothing loaded for the old one may be shown or written again (W13 completes this across tabs).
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
    api.clearSession();
    setAccountKey('none');
    setState({ status: 'signedOut' });
  }, [api, reauth]);

  const signOut = useCallback(async () => {
    // The server forgets the session and clears the cookie; whatever the answer, this tab is signed out (W13 tells other tabs).
    await api.signOut(newIdempotencyKey());
    api.clearSession();
    setAccountKey('none');
    setNotice('web.signedOut');
    setState({ status: 'signedOut' });
  }, [api]);

  const reloadProfile = useCallback(async () => {
    const profile = await loadProfile();
    if (profile.ok && stateRef.current.status === 'signedIn' && profile.value.userId === stateRef.current.profile.userId) {
      setState({ status: 'signedIn', profile: profile.value });
    }
  }, [loadProfile]);

  const prepareSignIn = useCallback(() => source.prepare(), [source]);

  const confirmIdentity = useCallback(async (): Promise<{ validUntil: number } | { notice: StringKey | null }> => {
    if (!isOnline()) return { notice: 'web.offlineWrite' };
    let idToken: string;
    try {
      idToken = await source.googleIdToken();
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
  }, [api]);
  const deletionUnanswered = useCallback((open: boolean) => { deletionOpen.current = open; }, []);
  const signOutAfterDeletion = useCallback((after: StringKey = 'web.delDone') => {
    // The server already ended every session of the account (and cleared nothing in this browser it needs): sign out here.
    api.clearSession();
    setAccountKey('none');
    setNotice(after);
    setState({ status: 'signedOut' });
    setDeletion(null);
    setMaybeDeleted(false);
    deleted.current = false;
    deletionOpen.current = false;
  }, [api]);

  const value = useMemo<SessionValue>(() => ({ state, api, accountKey, busy, notice, prepareSignIn, signIn, signOut, reloadProfile, confirmIdentity,
    deletion, accountDeletionAccepted, deletionUnanswered, signOutAfterDeletion }),
  [state, api, accountKey, busy, notice, prepareSignIn, signIn, signOut, reloadProfile, confirmIdentity, deletion, accountDeletionAccepted, deletionUnanswered,
    signOutAfterDeletion]);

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
