/**
 * Google sign-in through the Firebase JS SDK, used only to get a fresh ID token for `POST /sessions/web` (W1). The web keeps
 * no token: Firebase runs with in-memory persistence and is signed out right after the token is read; the server session is
 * the HttpOnly cookie. Firebase is loaded on demand (its own chunk).
 *
 * Signing in asks the browser's own Google account chooser first where it has one (FedCM, user decision 2026-12-09, fedcm.ts):
 * Google's ID token from it becomes a Firebase ID token (`signInWithCredential`), the page never leaves. Elsewhere, or once the
 * chooser was closed in this tab, the page leaves for Google's own sign-in and comes back (`signInWithRedirect`, user decision 2026-12-02):
 * the auth domain is this site (`larmu.app/__/auth`, proxied to Firebase Hosting), so the way back reads nothing from another
 * site's storage (Safari ITP, Chrome without third-party cookies). Firebase keeps only its “a redirect is under way” mark in
 * this tab's sessionStorage until the result is read. Where the auth domain is another host, the popup instead. The landing's
 * Google button (GIS, gis.ts) hands over a Google ID token the same way ([IdTokenSource.fromGoogle]).
 */
import type { FirebaseOptions } from 'firebase/app';
import { fedCmBroken, FedCmError, googleFedCm, type FedCmFailure, type FedCmPort } from './fedcm';

/**
 * `noChooser`: the browser's account chooser (FedCM) is certainly broken here (fedcm.ts) — an answer that does not work, Firebase
 * refusing its token, or not shown twice in a row: Google's page instead, at once and without a word. A chooser closed is
 * `cancelled` (said, Google's page on the next press in this tab).
 */
export type SignInFailure = 'cancelled' | 'popupBlocked' | 'network' | 'unavailable' | 'failed' | 'noChooser';

export class SignInError extends Error {
  constructor(readonly reason: SignInFailure, cause?: unknown) {
    super(`google sign-in: ${reason}`, { cause });
  }
}

export interface GoogleAccount {
  idToken: string;
  /** The Google account's name (offered as the display name on web sign-up); null when Google has none. */
  displayName: string | null;
}

/** Where ID tokens come from; tests and the development mock pass their own. */
export interface IdTokenSource {
  /** Loads Firebase ahead of the click, so the popup opens inside the user's gesture and the redirect leaves at once. */
  prepare(): void;
  /**
   * Firebase's popup: resolves with a fresh ID token (and the name) or throws [SignInError]. Used for the checks made in the
   * middle of a signed-in page (sign in again, recent sign-in before export or deletion) and where a redirect cannot work.
   */
  googleAccount(): Promise<GoogleAccount>;
  /** Whether this page can sign in by leaving for Google and coming back ([redirect]); absent: never. */
  canRedirect?(): boolean;
  /** Leaves the page for Google's sign-in. Returns only by failing to leave: throws [SignInError]. */
  redirect?(): Promise<void>;
  /** Back from Google: the account, null when none came back (the person went back), or throws [SignInError]. */
  redirectResult?(): Promise<GoogleAccount | null>;
  /** Whether the browser's own Google account chooser can be asked for here ([fedCm]); absent: never. */
  canFedCm?(): boolean;
  /**
   * The browser's account chooser (FedCM), opened inside the press — nothing is awaited before it: the account picked, made a
   * Firebase sign-in. Throws [SignInError]: `noChooser` (certainly broken: Google's page now), `cancelled` (closed or not shown),
   * `network`, or another reason.
   */
  fedCm?(): Promise<GoogleAccount>;
  /** A Google ID token from Google's own button (GIS, the landing) made a Firebase sign-in, or throws [SignInError]. */
  fromGoogle?(googleIdToken: string): Promise<GoogleAccount>;
}

/** Only the four values sign-in needs, read one by one so the build inlines just these (not every `VITE_*`). */
const BUILD_ENV: Record<string, string | undefined> = {
  VITE_FIREBASE_API_KEY: import.meta.env.VITE_FIREBASE_API_KEY, VITE_FIREBASE_AUTH_DOMAIN: import.meta.env.VITE_FIREBASE_AUTH_DOMAIN,
  VITE_FIREBASE_PROJECT_ID: import.meta.env.VITE_FIREBASE_PROJECT_ID, VITE_FIREBASE_APP_ID: import.meta.env.VITE_FIREBASE_APP_ID,
};

/** The public Firebase web config from `VITE_FIREBASE_*` (web/.env.local, project letsalarm-dev); null when incomplete. */
export function firebaseConfigFromEnv(env: Record<string, string | undefined> = BUILD_ENV): FirebaseOptions | null {
  const config = {
    apiKey: env.VITE_FIREBASE_API_KEY, authDomain: env.VITE_FIREBASE_AUTH_DOMAIN, projectId: env.VITE_FIREBASE_PROJECT_ID, appId: env.VITE_FIREBASE_APP_ID,
  };
  return Object.values(config).every((v) => typeof v === 'string' && v.length > 0) ? (config as FirebaseOptions) : null;
}

const FAILURES: Record<string, SignInFailure> = {
  'auth/popup-closed-by-user': 'cancelled',
  'auth/cancelled-popup-request': 'cancelled',
  'auth/user-cancelled': 'cancelled',
  'auth/redirect-cancelled-by-user': 'cancelled',
  'auth/popup-blocked': 'popupBlocked',
  'auth/network-request-failed': 'network',
};

/** Firebase refusing the token the chooser gave: Google's answer is not what this page expects (fedcm.ts gives up on it). */
const REFUSED_TOKEN = new Set(['auth/invalid-credential', 'auth/invalid-idp-response', 'auth/missing-or-invalid-nonce']);
const FEDCM_FAILURE: Record<FedCmFailure, SignInFailure> = { broken: 'noChooser', closed: 'cancelled', failed: 'failed', network: 'network' };

export function signInFailureOf(error: unknown): SignInFailure {
  const code = typeof error === 'object' && error !== null && 'code' in error ? String((error as { code: unknown }).code) : '';
  return FAILURES[code] ?? 'failed';
}

const asSignInError = (error: unknown) => (error instanceof SignInError ? error : new SignInError(signInFailureOf(error), error));

/** Whether this tab's sessionStorage works (Firebase's redirect mark and our way back live there). */
function sessionStorageWorks(): boolean {
  try {
    sessionStorage.setItem('larmu:probe', '1');
    sessionStorage.removeItem('larmu:probe');
    return true;
  } catch {
    return false;
  }
}

export function firebaseIdTokenSource(config: FirebaseOptions | null = firebaseConfigFromEnv(),
  fedcm: FedCmPort | null = googleFedCm()): IdTokenSource {
  type Loaded = { auth: import('firebase/auth').Auth; mod: typeof import('firebase/auth') };
  let loading: Promise<Loaded> | null = null;
  const load = () => {
    if (!config) return Promise.reject(new SignInError('unavailable'));
    loading ??= Promise.all([import('firebase/app'), import('firebase/auth')]).then(([appMod, mod]) => {
      const app = appMod.getApps().find((a) => a.name === 'larmu') ?? appMod.initializeApp(config, 'larmu');
      // The user in memory only. A redirect's own mark goes to sessionStorage (Firebase's redirect persistence) until read.
      const auth = mod.initializeAuth(app, { persistence: mod.inMemoryPersistence, popupRedirectResolver: mod.browserPopupRedirectResolver });
      return { auth, mod };
    });
    loading.catch(() => { loading = null; });
    return loading;
  };
  const googleProvider = (mod: Loaded['mod']) => {
    const provider = new mod.GoogleAuthProvider();
    provider.setCustomParameters({ prompt: 'select_account' });
    return provider;
  };
  /** The Firebase ID token and name of a sign-in just made; Firebase is signed out right after (nothing stays). */
  const accountOf = async (credential: import('firebase/auth').UserCredential): Promise<GoogleAccount> =>
    ({ idToken: await credential.user.getIdToken(), displayName: credential.user.displayName });
  /** Google's ID token (the chooser's, GIS's) as a Firebase sign-in; Firebase checks the token, the caller its nonce. */
  const fromGoogle = async (googleIdToken: string): Promise<GoogleAccount> => {
    const { auth, mod } = await load();
    try {
      return await accountOf(await mod.signInWithCredential(auth, mod.GoogleAuthProvider.credential(googleIdToken)));
    } catch (error) {
      throw asSignInError(error);
    } finally {
      await mod.signOut(auth).catch(() => {});
    }
  };
  return {
    prepare() {
      load().catch(() => {});
    },
    canRedirect() {
      // The way back reads the result through a frame on the auth domain: only first-party when that is this very host.
      // Elsewhere (the Tailscale address, a local server without the /__/auth proxy) it would need third-party storage.
      return config !== null && typeof location !== 'undefined' && location.host === config.authDomain && sessionStorageWorks();
    },
    async redirect() {
      const { auth, mod } = await load();
      try {
        await mod.signInWithRedirect(auth, googleProvider(mod));
      } catch (error) {
        throw asSignInError(error);
      }
    },
    async redirectResult() {
      const { auth, mod } = await load();
      try {
        const credential = await mod.getRedirectResult(auth);
        return credential ? await accountOf(credential) : null;
      } catch (error) {
        throw asSignInError(error);
      } finally {
        await mod.signOut(auth).catch(() => {});
      }
    },
    async googleAccount() {
      const { auth, mod } = await load();
      try {
        return await accountOf(await mod.signInWithPopup(auth, googleProvider(mod)));
      } catch (error) {
        throw asSignInError(error);
      } finally {
        await mod.signOut(auth).catch(() => {});
      }
    },
    canFedCm() {
      return config !== null && fedcm !== null && fedcm.available();
    },
    async fedCm() {
      if (!config || !fedcm) throw new SignInError('noChooser');
      let googleIdToken: string;
      try {
        googleIdToken = await fedcm.request(); // the browser is asked now, inside the press
      } catch (error) {
        throw new SignInError(error instanceof FedCmError ? FEDCM_FAILURE[error.reason] : 'failed', error);
      }
      try {
        return await fromGoogle(googleIdToken);
      } catch (error) {
        // Firebase refused the token: the chooser does not work here — a week without it, and Google's page in this press.
        if (error instanceof SignInError && REFUSED_TOKEN.has(String((error.cause as { code?: unknown } | undefined)?.code))) {
          fedCmBroken();
          throw new SignInError('noChooser', error);
        }
        throw error;
      }
    },
    fromGoogle,
  };
}
