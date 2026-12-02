/**
 * Google sign-in through the Firebase JS SDK, used only to get a fresh ID token for `POST /sessions/web` (W1). The web keeps
 * no token: Firebase runs with in-memory persistence and is signed out right after the token is read, so nothing stays in
 * localStorage/IndexedDB; the server session is the HttpOnly cookie. Firebase is loaded on demand (its own chunk).
 */
import type { FirebaseOptions } from 'firebase/app';
import { googleIdentityServices, type GisPort } from './gis';

export type SignInFailure = 'cancelled' | 'popupBlocked' | 'network' | 'unavailable' | 'failed';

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
  /** Loads what the popup needs ahead of the click, so the popup opens inside the user's gesture. */
  prepare(): void;
  /** Opens Google's account chooser in Firebase's popup (GIS's fallback); resolves with a fresh ID token (and the name) or throws [SignInError]. */
  googleAccount(): Promise<GoogleAccount>;
  /** A Google ID token from GIS (button or One Tap) → the same Firebase ID token and name, or throws [SignInError]. */
  fromGoogle?(googleIdToken: string): Promise<GoogleAccount>;
  /** Google Identity Services on the sign-in pages; absent or null: the popup button only. */
  gis?: GisPort | null;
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
  'auth/popup-blocked': 'popupBlocked',
  'auth/network-request-failed': 'network',
};

export function signInFailureOf(error: unknown): SignInFailure {
  const code = typeof error === 'object' && error !== null && 'code' in error ? String((error as { code: unknown }).code) : '';
  return FAILURES[code] ?? 'failed';
}

export function firebaseIdTokenSource(config: FirebaseOptions | null = firebaseConfigFromEnv(), gis: GisPort | null = googleIdentityServices()): IdTokenSource {
  type Loaded = { auth: import('firebase/auth').Auth; mod: typeof import('firebase/auth') };
  let loading: Promise<Loaded> | null = null;
  const load = () => {
    if (!config) return Promise.reject(new SignInError('unavailable'));
    loading ??= Promise.all([import('firebase/app'), import('firebase/auth')]).then(([appMod, mod]) => {
      const app = appMod.getApps().find((a) => a.name === 'larmu') ?? appMod.initializeApp(config, 'larmu');
      // In-memory only: the SDK writes nothing to the browser's storage.
      const auth = mod.initializeAuth(app, { persistence: mod.inMemoryPersistence, popupRedirectResolver: mod.browserPopupRedirectResolver });
      return { auth, mod };
    });
    loading.catch(() => { loading = null; });
    return loading;
  };
  return {
    gis: config ? gis : null,
    prepare() {
      load().catch(() => {});
    },
    async fromGoogle(googleIdToken) {
      const { auth, mod } = await load();
      try {
        // Firebase's Google credential takes the GIS token as it is (no nonce parameter: gis.ts checks the nonce).
        const credential = await mod.signInWithCredential(auth, mod.GoogleAuthProvider.credential(googleIdToken));
        return { idToken: await credential.user.getIdToken(), displayName: credential.user.displayName };
      } catch (error) {
        throw error instanceof SignInError ? error : new SignInError(signInFailureOf(error), error);
      } finally {
        await mod.signOut(auth).catch(() => {});
      }
    },
    async googleAccount() {
      const { auth, mod } = await load();
      const provider = new mod.GoogleAuthProvider();
      provider.setCustomParameters({ prompt: 'select_account' });
      try {
        const credential = await mod.signInWithPopup(auth, provider);
        return { idToken: await credential.user.getIdToken(), displayName: credential.user.displayName };
      } catch (error) {
        throw error instanceof SignInError ? error : new SignInError(signInFailureOf(error), error);
      } finally {
        await mod.signOut(auth).catch(() => {});
      }
    },
  };
}
