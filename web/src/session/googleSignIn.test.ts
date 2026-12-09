// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest';
import '../test/dom';

/* The Firebase wrapper with the SDK replaced: in-memory persistence, account chooser, signed out right after the token. */
const calls: string[] = [];
let popup: () => Promise<{ user: { getIdToken(): Promise<string>; displayName: string | null } }> = async () => ({ user: { getIdToken: async () => 'fresh-token', displayName: 'Ji-min Kim' } });
type Credential = { user: { getIdToken(): Promise<string>; displayName: string | null } };
let leave: () => Promise<void> = async () => {};
let back: () => Promise<Credential | null> = async () => ({ user: { getIdToken: async () => 'back-token', displayName: 'Ji-min Kim' } });
let withCredential: (googleIdToken: string) => Promise<Credential> = async () => ({ user: { getIdToken: async () => 'firebase-token', displayName: 'Ji-min Kim' } });

vi.mock('firebase/app', () => ({
  getApps: () => [],
  initializeApp: (_config: unknown, name: string) => { calls.push(`initializeApp:${name}`); return { name }; },
}));
vi.mock('firebase/auth', () => {
  class GoogleAuthProvider {
    static credential(idToken: string) { return { googleIdToken: idToken }; }
    params: Record<string, string> = {};
    setCustomParameters(p: Record<string, string>) { this.params = p; calls.push(`params:${JSON.stringify(p)}`); }
  }
  return {
    inMemoryPersistence: 'IN_MEMORY',
    browserPopupRedirectResolver: 'POPUP_RESOLVER',
    GoogleAuthProvider,
    initializeAuth: (_app: unknown, deps: { persistence: string; popupRedirectResolver: string }) => {
      calls.push(`initializeAuth:${deps.persistence}:${deps.popupRedirectResolver}`);
      return { auth: true };
    },
    signInWithPopup: async () => { calls.push('signInWithPopup'); return popup(); },
    signInWithRedirect: async (_auth: unknown, provider: { params: Record<string, string> }) => {
      calls.push(`signInWithRedirect:${JSON.stringify(provider.params)}`);
      return leave();
    },
    getRedirectResult: async () => { calls.push('getRedirectResult'); return back(); },
    signInWithCredential: async (_auth: unknown, credential: { googleIdToken: string }) => {
      calls.push(`signInWithCredential:${credential.googleIdToken}`);
      return withCredential(credential.googleIdToken);
    },
    signOut: async () => { calls.push('signOut'); },
  };
});

const { firebaseConfigFromEnv, firebaseIdTokenSource, SignInError, signInFailureOf } = await import('./googleSignIn');
const config = { apiKey: 'k', authDomain: 'd', projectId: 'p', appId: 'a' };

describe('Firebase Google sign-in (W1: no token kept)', () => {
  beforeEach(() => { calls.length = 0; });

  it('in-memory persistence, account chooser, token read then signed out', async () => {
    const source = firebaseIdTokenSource(config);
    expect(await source.googleAccount()).toEqual({ idToken: 'fresh-token', displayName: 'Ji-min Kim' });
    expect(calls).toEqual(['initializeApp:larmu', 'initializeAuth:IN_MEMORY:POPUP_RESOLVER', 'params:{"prompt":"select_account"}', 'signInWithPopup', 'signOut']);
  });

  it('maps popup errors and still signs out', async () => {
    popup = async () => { throw Object.assign(new Error('x'), { code: 'auth/popup-blocked' }); };
    const source = firebaseIdTokenSource(config);
    await expect(source.googleAccount()).rejects.toMatchObject({ reason: 'popupBlocked' });
    expect(calls.at(-1)).toBe('signOut');
    expect(signInFailureOf({ code: 'auth/popup-closed-by-user' })).toBe('cancelled');
    expect(signInFailureOf({ code: 'auth/network-request-failed' })).toBe('network');
    expect(signInFailureOf(new Error('?'))).toBe('failed');
  });

  it('without the VITE_FIREBASE_* config sign-in is unavailable (and nothing loads)', async () => {
    expect(firebaseConfigFromEnv({ VITE_FIREBASE_API_KEY: 'k' })).toBeNull();
    expect(firebaseConfigFromEnv({ VITE_FIREBASE_API_KEY: 'k', VITE_FIREBASE_AUTH_DOMAIN: 'd', VITE_FIREBASE_PROJECT_ID: 'p', VITE_FIREBASE_APP_ID: 'a' })).toEqual(config);
    const source = firebaseIdTokenSource(null);
    await expect(source.googleAccount()).rejects.toBeInstanceOf(SignInError);
    expect(calls).toEqual([]);
  });
});

/*
 * The whole-page sign-in (user decision 2026-12-02): to Google and back through the auth domain on this very host, the result
 * read once on return, Firebase signed out right after the token as with the popup.
 */
describe('Google sign-in by redirect', () => {
  beforeEach(() => { calls.length = 0; sessionStorage.clear(); });

  it('leaves with the account chooser; nothing else happens on this side', async () => {
    const source = firebaseIdTokenSource({ ...config, authDomain: location.host });
    await source.redirect!();
    expect(calls).toEqual(['initializeApp:larmu', 'initializeAuth:IN_MEMORY:POPUP_RESOLVER', 'params:{"prompt":"select_account"}',
      'signInWithRedirect:{"prompt":"select_account"}']);
    expect(calls).not.toContain('signInWithPopup');
  });

  it('back: the Firebase token and the Google name, then signed out; none when nothing came back', async () => {
    const source = firebaseIdTokenSource(config);
    expect(await source.redirectResult!()).toEqual({ idToken: 'back-token', displayName: 'Ji-min Kim' });
    expect(calls.slice(-2)).toEqual(['getRedirectResult', 'signOut']);
    back = async () => null;
    expect(await source.redirectResult!()).toBeNull();
    expect(calls.at(-1)).toBe('signOut');
  });

  it('maps Firebase errors on either side (the person cancelling on the way back included) and still signs out', async () => {
    const source = firebaseIdTokenSource(config);
    back = async () => { throw Object.assign(new Error('x'), { code: 'auth/redirect-cancelled-by-user' }); };
    await expect(source.redirectResult!()).rejects.toMatchObject({ reason: 'cancelled' });
    expect(calls.at(-1)).toBe('signOut');
    back = async () => { throw Object.assign(new Error('x'), { code: 'auth/network-request-failed' }); };
    await expect(source.redirectResult!()).rejects.toMatchObject({ reason: 'network' });
    leave = async () => { throw Object.assign(new Error('x'), { code: 'auth/unauthorized-domain' }); };
    await expect(source.redirect!()).rejects.toMatchObject({ reason: 'failed' });
    await expect(firebaseIdTokenSource(null).redirect!()).rejects.toMatchObject({ reason: 'unavailable' });
  });

  it('only where the auth domain is this host (first-party way back) and sessionStorage works; else the popup', () => {
    expect(firebaseIdTokenSource({ ...config, authDomain: location.host }).canRedirect!()).toBe(true);
    expect(firebaseIdTokenSource({ ...config, authDomain: 'letsalarm-dev.firebaseapp.com' }).canRedirect!()).toBe(false);
    expect(firebaseIdTokenSource(null).canRedirect!()).toBe(false);
    vi.stubGlobal('sessionStorage', { setItem() { throw new Error('SecurityError'); }, removeItem() {} });
    try {
      expect(firebaseIdTokenSource({ ...config, authDomain: location.host }).canRedirect!()).toBe(false);
    } finally {
      vi.unstubAllGlobals();
    }
  });
});

/*
 * Google's own ID token — from the browser's account chooser (FedCM, our button) or Google's button on the landing (GIS) — made a
 * Firebase sign-in (user decision 2026-12-09): the same in-memory Firebase, signed out right after the token.
 */
const { FedCmError, fedCmOffUntil } = await import('./fedcm');
describe('Google ID tokens from the chooser and Google’s button', () => {
  const chooser = (answer: () => Promise<string>, available = true) => ({ asked: 0, available: () => available,
    request() { this.asked++; return answer(); } });
  beforeEach(() => { calls.length = 0; localStorage.clear(); });

  it('fromGoogle: the Google token as a Firebase credential, the Firebase token and name read, then signed out', async () => {
    const source = firebaseIdTokenSource(config, null);
    expect(await source.fromGoogle!('google-id-token')).toEqual({ idToken: 'firebase-token', displayName: 'Ji-min Kim' });
    expect(calls).toEqual(['initializeApp:larmu', 'initializeAuth:IN_MEMORY:POPUP_RESOLVER', 'signInWithCredential:google-id-token', 'signOut']);
  });

  it('the chooser: asked inside the press, its token made a Firebase sign-in', async () => {
    const port = chooser(async () => 'chooser-token');
    const source = firebaseIdTokenSource(config, port);
    expect(source.canFedCm!()).toBe(true);
    const pending = source.fedCm!();
    expect(port.asked).toBe(1); // before anything was awaited (Firebase loads after)
    expect(await pending).toEqual({ idToken: 'firebase-token', displayName: 'Ji-min Kim' });
    expect(calls).toContain('signInWithCredential:chooser-token');
    expect(calls.at(-1)).toBe('signOut');
  });

  it('broken → noChooser; closed (or not shown) → cancelled; failed → failed; offline → network; nothing reaches Firebase', async () => {
    for (const [reason, expected] of [['broken', 'noChooser'], ['closed', 'cancelled'], ['failed', 'failed'], ['network', 'network']] as const) {
      const source = firebaseIdTokenSource(config, chooser(async () => { throw new FedCmError(reason); }));
      await expect(source.fedCm!()).rejects.toMatchObject({ reason: expected });
    }
    expect(calls.filter((c) => c.startsWith('signInWithCredential'))).toEqual([]);
  });

  it('Firebase refusing the chooser’s token: Google’s page now (noChooser), and this browser stops asking for a week; a network failure or another refusal does not', async () => {
    withCredential = async () => { throw Object.assign(new Error('x'), { code: 'auth/network-request-failed' }); };
    await expect(firebaseIdTokenSource(config, chooser(async () => 't')).fedCm!()).rejects.toMatchObject({ reason: 'network' });
    withCredential = async () => { throw Object.assign(new Error('x'), { code: 'auth/user-disabled' }); };
    await expect(firebaseIdTokenSource(config, chooser(async () => 't')).fedCm!()).rejects.toMatchObject({ reason: 'failed' });
    expect(fedCmOffUntil()).toBe(0);
    withCredential = async () => { throw Object.assign(new Error('x'), { code: 'auth/invalid-credential' }); };
    await expect(firebaseIdTokenSource(config, chooser(async () => 't')).fedCm!()).rejects.toMatchObject({ reason: 'noChooser' });
    expect(fedCmOffUntil()).toBeGreaterThan(Date.now());
    expect(calls.at(-1)).toBe('signOut');
  });

  it('no chooser without the Firebase config, the client ID, or where the browser has none', async () => {
    expect(firebaseIdTokenSource(null, chooser(async () => 't')).canFedCm!()).toBe(false);
    expect(firebaseIdTokenSource(config, null).canFedCm!()).toBe(false);
    expect(firebaseIdTokenSource(config, chooser(async () => 't', false)).canFedCm!()).toBe(false);
    await expect(firebaseIdTokenSource(config, null).fedCm!()).rejects.toMatchObject({ reason: 'noChooser' });
  });
});
