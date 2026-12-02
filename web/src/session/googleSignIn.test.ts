import { beforeEach, describe, expect, it, vi } from 'vitest';

/* The Firebase wrapper with the SDK replaced: in-memory persistence, account chooser, signed out right after the token. */
const calls: string[] = [];
let popup: () => Promise<{ user: { getIdToken(): Promise<string>; displayName: string | null } }> = async () => ({ user: { getIdToken: async () => 'fresh-token', displayName: 'Ji-min Kim' } });
let withCredential: () => Promise<{ user: { getIdToken(): Promise<string>; displayName: string | null } }> = async () => ({ user: { getIdToken: async () => 'firebase-token', displayName: 'Ji-min Kim' } });

vi.mock('firebase/app', () => ({
  getApps: () => [],
  initializeApp: (_config: unknown, name: string) => { calls.push(`initializeApp:${name}`); return { name }; },
}));
vi.mock('firebase/auth', () => {
  class GoogleAuthProvider {
    params: Record<string, string> = {};
    setCustomParameters(p: Record<string, string>) { this.params = p; calls.push(`params:${JSON.stringify(p)}`); }
    static credential(idToken: string | null, accessToken?: string | null) {
      calls.push(`credential:${idToken}:${accessToken ?? ''}`);
      return { providerId: 'google.com', idToken };
    }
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
    signInWithCredential: async (_auth: unknown, credential: { providerId: string; idToken: string }) => {
      calls.push(`signInWithCredential:${credential.providerId}:${credential.idToken}`);
      return withCredential();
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

describe('a GIS credential through Firebase (fromGoogle, user decision 2026-12-02)', () => {
  beforeEach(() => { calls.length = 0; });

  it('the Google ID token as Firebase’s Google credential (no access token, no nonce parameter), the Firebase token read, then signed out', async () => {
    const source = firebaseIdTokenSource(config, null);
    expect(await source.fromGoogle!('google-id-token')).toEqual({ idToken: 'firebase-token', displayName: 'Ji-min Kim' });
    expect(calls).toEqual(['initializeApp:larmu', 'initializeAuth:IN_MEMORY:POPUP_RESOLVER', 'credential:google-id-token:',
      'signInWithCredential:google.com:google-id-token', 'signOut']);
    expect(calls).not.toContain('signInWithPopup');
  });

  it('maps Firebase errors and still signs out', async () => {
    withCredential = async () => { throw Object.assign(new Error('x'), { code: 'auth/network-request-failed' }); };
    const source = firebaseIdTokenSource(config, null);
    await expect(source.fromGoogle!('google-id-token')).rejects.toMatchObject({ reason: 'network' });
    expect(calls.at(-1)).toBe('signOut');
    withCredential = async () => { throw Object.assign(new Error('x'), { code: 'auth/invalid-credential' }); };
    await expect(source.fromGoogle!('google-id-token')).rejects.toMatchObject({ reason: 'failed' });
  });

  it('GIS comes with the Firebase config only: without it, no GIS (nothing to turn its credential into)', () => {
    const gis = { start: async () => true } as never;
    expect(firebaseIdTokenSource(config, gis).gis).toBe(gis);
    expect(firebaseIdTokenSource(null, gis).gis).toBeNull();
  });
});
