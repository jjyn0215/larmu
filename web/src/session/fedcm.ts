import { readPref, writePref } from '../platform/prefs';
import { newNonce, nonceOf } from './gis';

/**
 * The browser's own Google account chooser (FedCM, active mode) behind our “Google로 계속하기” button (user decision 2026-12-09:
 * the button keeps its look). Google offers FedCM to websites through its GIS library only, and GIS runs its FedCM button flow
 * only from the button GIS draws itself (`use_fedcm_for_button`); it has no call for a page's own button. So this asks the
 * browser directly, the way GIS's own button flow does (https://accounts.google.com/gsi/client, read 2026-12-09): the active-mode
 * config `gsi/fedcm/config/active.json`, the same `params` and `fields`, the nonce in both places, the answer `{"id_token": …}`
 * (or the bare token). Chromium 131+ only, as GIS (`mode: 'active'`); Firefox and Safari have no FedCM.
 *
 * This is not an API Google documents for pages of their own: whatever does not work falls back to Google's own page
 * (SessionProvider.signIn). An answer that cannot be used (no token, not this request's nonce) or that Firebase refuses stops this
 * browser asking for a week ([fedCmBroken]) — the person picked an account for nothing once, not at every sign-in.
 */
export const FEDCM_ACTIVE_CONFIG = 'https://accounts.google.com/gsi/fedcm/config/active.json';

/**
 * `unavailable`: no chooser was shown (FedCM off in the browser's settings, embargoed, blocked) — go to Google's page at once.
 * `cancelled`: the person closed the chooser (or it ended without an account) — say so; the next press goes to Google's page.
 * `failed`: an answer came that does not sign in.
 */
export type FedCmFailure = 'unavailable' | 'cancelled' | 'failed';

export class FedCmError extends Error {
  constructor(readonly reason: FedCmFailure, cause?: unknown) {
    super(`fedcm: ${reason}`, { cause });
  }
}

/** What the sign-in needs of FedCM; tests and the development mock pass their own. */
export interface FedCmPort {
  /** Whether the chooser can be asked for here (and this browser has not given up on it). */
  available(): boolean;
  /**
   * The chooser, opened inside the press (nothing is awaited before the browser is asked): Google's ID token for the account
   * picked, with this request's nonce. Throws [FedCmError].
   */
  request(): Promise<string>;
}

/** A refusal this soon after asking came without a chooser on screen: nobody closes it within a second. */
export const NO_CHOOSER_MS = 1_000;
/** The first Chromium GIS asks for `mode: 'active'` (earlier ones called it `button`, an origin trial). */
export const MIN_CHROMIUM = 131;
/** How long this browser stops asking after an answer that did not sign in. */
export const BROKEN_FOR_MS = 7 * 24 * 60 * 60_000;
const PREF = 'fedcm';

type NavigatorLike = Pick<Navigator, 'userAgent'> & { userAgentData?: { brands?: { brand: string; version: string }[] };
  credentials?: { get?: (options: unknown) => Promise<unknown> } };
type WindowLike = { isSecureContext: boolean; IdentityCredential?: unknown; location: { origin: string } };

/** The Chromium major version (client hints first, then the user agent string), or null when this is not Chromium. */
export function chromiumMajor(nav: NavigatorLike): number | null {
  const brand = nav.userAgentData?.brands?.find((b) => b.brand === 'Chromium');
  if (brand) return Number.parseInt(brand.version, 10) || null;
  const m = /\bChrom(?:e|ium)\/(\d+)/.exec(nav.userAgent);
  return m ? Number(m[1]) : null;
}

/** This browser gave up on the chooser (until when, ms), or 0. */
export function fedCmOffUntil(now = Date.now()): number {
  const m = /^off:(\d{1,16})$/.exec(readPref(PREF) ?? '');
  const until = m ? Number(m[1]) : 0;
  return until > now ? until : 0;
}

/** An answer from Google that did not sign in: no chooser here for a week (Google's page instead). */
export function fedCmBroken(now = Date.now()): void {
  writePref(PREF, `off:${now + BROKEN_FOR_MS}`);
}

/** Google's ID token in the browser's answer: `{"id_token": …}` as GIS reads it, or a bare token; null when neither. */
export function idTokenOf(credential: unknown): string | null {
  const token = (credential as { token?: unknown } | null)?.token;
  if (typeof token !== 'string' || token === '') return null;
  try {
    const parsed = JSON.parse(token) as { id_token?: unknown } | null;
    return typeof parsed?.id_token === 'string' ? parsed.id_token : null;
  } catch {
    return /^[\w-]+\.[\w-]+\.[\w-]+$/.test(token) ? token : null;
  }
}

/** The real chooser, or null without a client ID (the build's `VITE_GOOGLE_CLIENT_ID`). */
export function googleFedCm(clientId: string | undefined = import.meta.env.VITE_GOOGLE_CLIENT_ID,
  env: { win?: WindowLike; nav?: NavigatorLike; now?: () => number } = {}): FedCmPort | null {
  if (!clientId) return null;
  const win = env.win ?? (window as unknown as WindowLike);
  const nav = env.nav ?? (navigator as unknown as NavigatorLike);
  const now = env.now ?? (() => performance.now());
  return {
    available() {
      return win.isSecureContext && typeof win.IdentityCredential === 'function' && typeof nav.credentials?.get === 'function'
        && (chromiumMajor(nav) ?? 0) >= MIN_CHROMIUM && fedCmOffUntil() === 0;
    },
    async request() {
      const nonce = newNonce();
      const provider = {
        configURL: FEDCM_ACTIVE_CONFIG, clientId, nonce,
        params: { response_type: 'id_token', scope: 'email profile openid', ss_domain: win.location.origin, nonce },
        fields: ['name', 'email', 'picture'],
      };
      const asked = now();
      let credential: unknown;
      try {
        // Called before anything is awaited: active mode needs the press's user activation.
        credential = await nav.credentials!.get!({ identity: { context: 'signin', mode: 'active', providers: [provider] }, mediation: 'required' });
      } catch (error) {
        if (now() - asked < NO_CHOOSER_MS) throw new FedCmError('unavailable', error);
        // Google answered with an error of its own (shown in the chooser): not the person's choice.
        throw new FedCmError((error as { name?: string } | null)?.name === 'IdentityCredentialError' ? 'failed' : 'cancelled', error);
      }
      if (credential === null) throw new FedCmError('cancelled');
      const idToken = idTokenOf(credential);
      if (!idToken || nonceOf(idToken) !== nonce) {
        fedCmBroken();
        throw new FedCmError('failed');
      }
      return idToken;
    },
  };
}
