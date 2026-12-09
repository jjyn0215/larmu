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
 * (SessionProvider.signIn) in the same press, and this browser stops asking for a week ([fedCmBroken]) — a broken or changed API
 * costs one detour to Google's page a week, never a failed press on every page.
 *
 * Telling a closed chooser from a broken one is not possible: the browser rejects both with the same `NetworkError` (the FedCM
 * spec does not tell the page why, so a page cannot learn whether the person has a Google session; the web-platform tests expect
 * `NetworkError` after the dialog is cancelled and when Google lists no account), and the rejection's timing says nothing either
 * (a failure may be answered late on purpose). Google's own error, shown in the chooser, comes as `IdentityCredentialError`. So
 * every refusal but an abort is taken as “this does not work here”: Google's page now and a week without the chooser — for a
 * person who closed it on purpose that is the sign-in the site had before (redirect), never a dead end. Offline at the time is
 * the network, not the API: said, and the chooser stays.
 */
export const FEDCM_ACTIVE_CONFIG = 'https://accounts.google.com/gsi/fedcm/config/active.json';

/**
 * `broken`: no chooser, closed, refused, or an answer that cannot be used (see above) — Google's page now, no chooser for a week.
 * `cancelled`: the request was aborted before an answer — said as a sign-in not finished; the next press goes to Google's page.
 * `network`: offline when it failed — said; the chooser is asked again next time.
 */
export type FedCmFailure = 'broken' | 'cancelled' | 'network';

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
   * picked, with this request's nonce. Throws [FedCmError]; a `broken` one has already stopped the asking ([fedCmBroken]).
   */
  request(): Promise<string>;
}

/** The first Chromium GIS asks for `mode: 'active'` (earlier ones called it `button`, an origin trial). */
export const MIN_CHROMIUM = 131;
/** How long this browser stops asking after the chooser did not sign in. */
export const BROKEN_FOR_MS = 7 * 24 * 60 * 60_000;
const PREF = 'fedcm';

type NavigatorLike = Pick<Navigator, 'userAgent'> & { userAgentData?: { brands?: { brand: string; version: string }[] };
  credentials?: { get?: (options: unknown) => Promise<unknown> }; onLine?: boolean };
type WindowLike = { isSecureContext: boolean; IdentityCredential?: unknown; location: { origin: string } };

/** The Chromium major version (client hints first, then the user agent string), or null when this is not Chromium. */
export function chromiumMajor(nav: NavigatorLike): number | null {
  const brand = nav.userAgentData?.brands?.find((b) => b.brand === 'Chromium');
  if (brand) return Number.parseInt(brand.version, 10) || null;
  const m = /\bChrom(?:e|ium)\/(\d+)/.exec(nav.userAgent);
  return m ? Number(m[1]) : null;
}

/**
 * This browser gave up on the chooser (until when, ms), or 0. Never longer than [BROKEN_FOR_MS] from now: a mark further out (a
 * clock set back, an edited value) is not believed, so nothing stops the chooser for good.
 */
export function fedCmOffUntil(now = Date.now()): number {
  const m = /^off:(\d{1,16})$/.exec(readPref(PREF) ?? '');
  const until = m ? Number(m[1]) : 0;
  return until > now && until - now <= BROKEN_FOR_MS ? until : 0;
}

/** The chooser did not sign in (see the top): no chooser here for a week (Google's page instead). */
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

/** What a refusal of the browser's request means here (see the top). */
export function fedCmFailureOf(error: unknown, online: boolean): FedCmFailure {
  if ((error as { name?: unknown } | null)?.name === 'AbortError') return 'cancelled';
  if (!online) return 'network';
  return 'broken';
}

/** The real chooser, or null without a client ID (the build's `VITE_GOOGLE_CLIENT_ID`). */
export function googleFedCm(clientId: string | undefined = import.meta.env.VITE_GOOGLE_CLIENT_ID,
  env: { win?: WindowLike; nav?: NavigatorLike } = {}): FedCmPort | null {
  if (!clientId) return null;
  const win = env.win ?? (window as unknown as WindowLike);
  const nav = env.nav ?? (navigator as unknown as NavigatorLike);
  const broken = (cause?: unknown) => { fedCmBroken(); return new FedCmError('broken', cause); };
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
      let credential: unknown;
      try {
        // Called before anything is awaited: active mode needs the press's user activation.
        credential = await nav.credentials!.get!({ identity: { context: 'signin', mode: 'active', providers: [provider] }, mediation: 'required' });
      } catch (error) {
        const reason = fedCmFailureOf(error, nav.onLine !== false);
        throw reason === 'broken' ? broken(error) : new FedCmError(reason, error);
      }
      // No answer, no ID token, or not this request's: Google's answer is not what this page reads.
      const idToken = idTokenOf(credential);
      if (!idToken || nonceOf(idToken) !== nonce) throw broken();
      return idToken;
    },
  };
}
