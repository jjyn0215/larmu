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
 * This is not an API Google documents for pages of their own, so whatever is certainly broken falls back to Google's own page
 * (SessionProvider.signIn) in the same press, and this browser stops asking for a week ([fedCmBroken]) — a broken or changed API
 * costs one detour to Google's page a week, never a failed press on every page.
 *
 * A closed chooser is not broken (operations 2026-12-09, Chrome 158: closing it gives `NetworkError` “Error retrieving a token.”,
 * and taking that as broken sent the person who closed it to Google's page). The browser rejects a closed chooser and one it
 * could not show (settings, embargo, Google's config or accounts failing) alike with `NetworkError` — the FedCM spec does not tell
 * the page why, and the web-platform tests expect `NetworkError` both after the dialog is cancelled and when no account is listed.
 * So (orchestrator decision 2026-12-09) `NetworkError` and `NotAllowedError` are “closed or failed”: one line, no Google page, and
 * only this tab sends the next press to Google's page ([skipChooserHere], sessionStorage) — no week. The week is for what is
 * certainly broken: an answer that cannot be used (none, not a token, another request's nonce), a request the browser no longer
 * takes (`TypeError`), Firebase refusing the token (googleSignIn.ts), or — on a desktop only ([missesCounted]) — the chooser
 * failing twice in a row in this browser without being seen ([QUICK_MS], [MISS_WINDOW_MS]). Whether the chooser was seen is not
 * told to the page; the page losing focus while asking (the chooser, or Google's sign-in window, took it) says it was, else a
 * refusal sooner than a person can close it ([QUICK_MS], on a monotonic clock) is taken as not seen. Chrome may answer a failure
 * late on purpose, so a failure can pass for a closing — the safe side: a line and Google's page next press, as for a closing.
 * Google's own error, shown in the chooser (`IdentityCredentialError`), and any other refusal are a failure: said, Google's page
 * next press in this tab. Offline at the time is the network, not the API: said, and the chooser stays.
 *
 * The chain of refusals not seen: a chooser seen breaks it — a sign-in through it, a refusal while the page lost focus (of any
 * kind), Google's own error (it is shown in the chooser), or a closing refusal that took [QUICK_MS] or longer. An abort, being
 * offline and another refusal without focus lost leave it as it is. A week already marked is never overwritten by a note.
 */
export const FEDCM_ACTIVE_CONFIG = 'https://accounts.google.com/gsi/fedcm/config/active.json';

/**
 * `broken`: certainly broken (see above) — Google's page now, no chooser for a week.
 * `closed`: closed, aborted, or not shown (`NetworkError`, `NotAllowedError`, `AbortError`) — said as a sign-in not finished; the
 * next press in this tab goes to Google's page.
 * `failed`: another refusal (Google's own error in the chooser, anything else) — said; the next press in this tab goes to Google's page.
 * `network`: offline when it failed — said; the chooser is asked again next time.
 */
export type FedCmFailure = 'broken' | 'closed' | 'failed' | 'network';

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
/** How long this browser stops asking once the chooser is certainly broken. */
export const BROKEN_FOR_MS = 7 * 24 * 60 * 60_000;
/**
 * A refusal this soon after asking, with the page never losing focus, is taken as a chooser not shown: the chooser itself takes
 * a moment to appear and a person a moment more to close it (a guess — the browser does not say; see the top).
 */
export const QUICK_MS = 1_000;
/** Two such refusals in this browser this close together (nothing between them signing in or being seen) are certainly broken. */
export const MISS_WINDOW_MS = 24 * 60 * 60_000;
/**
 * localStorage `larmu.fedcm`, one time value: `off2:<until>` (a week without the chooser) or `miss2:<at>` (one refusal not seen).
 * The `2` is this format's: the first release's `off:<until>` was written for a closed chooser too, which cannot be told apart
 * from a broken one afterwards, so it is not read (and goes when this browser next writes the key).
 */
const PREF = 'fedcm';
/** sessionStorage: this tab's chooser did not sign in, its next press goes to Google's page (gone once a session is made). */
const SKIP_HERE = 'larmu:fedcmSkip';

type NavigatorLike = Pick<Navigator, 'userAgent'> & { userAgentData?: { brands?: { brand: string; version: string }[]; mobile?: boolean };
  credentials?: { get?: (options: unknown) => Promise<unknown> }; onLine?: boolean };
type WindowLike = { isSecureContext: boolean; IdentityCredential?: unknown; location: { origin: string };
  addEventListener?: (type: 'blur', listener: () => void) => void; removeEventListener?: (type: 'blur', listener: () => void) => void;
  matchMedia?: (query: string) => { matches: boolean } };

/**
 * Whether refusals not seen are counted toward the week here (orchestrator decision 2026-12-09): a desktop only — not a mobile
 * client (client hints), and the primary input a fine pointer that hovers (`(hover: hover) and (pointer: fine)`). Why: on a
 * desktop the chooser is a dialog over the page that takes its focus (the `blur` this reads) and a person needs a moment to
 * reach it; on a phone or tablet it is a sheet in the same window, focus is not certainly told, and a slow device or a quick
 * thumb blurs the one-second guess. There a closed or failed chooser is a line and this tab's next press on Google's page only.
 */
export function missesCounted(win: WindowLike, nav: NavigatorLike): boolean {
  if (nav.userAgentData?.mobile === true) return false;
  try {
    return win.matchMedia?.('(hover: hover) and (pointer: fine)').matches === true;
  } catch {
    return false;
  }
}

/** The Chromium major version (client hints first, then the user agent string), or null when this is not Chromium. */
export function chromiumMajor(nav: NavigatorLike): number | null {
  const brand = nav.userAgentData?.brands?.find((b) => b.brand === 'Chromium');
  if (brand) return Number.parseInt(brand.version, 10) || null;
  const m = /\bChrom(?:e|ium)\/(\d+)/.exec(nav.userAgent);
  return m ? Number(m[1]) : null;
}

/** The time in `larmu.fedcm` with this tag (`off2`, `miss2`), or 0. */
function prefTime(tag: string): number {
  const m = new RegExp(`^${tag}:(\\d{1,16})$`).exec(readPref(PREF) ?? '');
  return m ? Number(m[1]) : 0;
}

/**
 * This browser gave up on the chooser (until when, ms), or 0. Never longer than [BROKEN_FOR_MS] from now: a mark further out (a
 * clock set back, an edited value) is not believed, so nothing stops the chooser for good. The first release's `off:` is not read.
 */
export function fedCmOffUntil(now = Date.now()): number {
  const until = prefTime('off2');
  return until > now && until - now <= BROKEN_FOR_MS ? until : 0;
}

/** The chooser is certainly broken here (see the top): no chooser in this browser for a week (Google's page instead). */
export function fedCmBroken(now = Date.now()): void {
  writePref(PREF, `off2:${now + BROKEN_FOR_MS}`);
}

/** Whether a refusal not seen was noted here within [MISS_WINDOW_MS] (not one from the future: a clock set back). */
export function fedCmMissedRecently(now = Date.now()): boolean {
  const at = prefTime('miss2');
  return at > 0 && at <= now && now - at <= MISS_WINDOW_MS;
}

/** One refusal not seen: noted, the second in a row is certainly broken ([fedCmBroken]). A week already marked stays. */
export function fedCmMissed(now = Date.now()): void {
  if (fedCmOffUntil(now) === 0) writePref(PREF, `miss2:${now}`);
}

/** The chain of refusals not seen is broken (a sign-in, a chooser seen): the note goes; a week's mark stays. */
export function fedCmSeen(): void {
  if (prefTime('miss2') > 0) writePref(PREF, null);
}

/** Whether this tab's next press skips the chooser (it did not sign in here): Google's page. */
export function chooserSkippedHere(): boolean {
  try {
    return globalThis.sessionStorage?.getItem(SKIP_HERE) === '1';
  } catch {
    return false;
  }
}

/** This tab's chooser did not sign in: its next press goes to Google's page; another tab asks the chooser again. */
export function skipChooserHere(): void {
  try {
    globalThis.sessionStorage?.setItem(SKIP_HERE, '1');
  } catch {
    // The caller keeps it in memory too.
  }
}

/** A session was made in this tab: the skip was for the next press only, the chooser is asked again after a sign-out. */
export function forgetChooserSkip(): void {
  try {
    globalThis.sessionStorage?.removeItem(SKIP_HERE);
  } catch {
    // Nothing kept.
  }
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

/** Refusals the browser gives for a chooser closed or not shown (see the top). */
const CLOSED = new Set(['NetworkError', 'NotAllowedError']);

/** What a refusal of the browser's request means here (see the top); [request] adds the two-in-a-row rule. */
export function fedCmFailureOf(error: unknown, online: boolean): FedCmFailure {
  const name = (error as { name?: unknown } | null)?.name;
  if (name === 'AbortError') return 'closed';
  if (!online) return 'network';
  if (typeof name === 'string' && CLOSED.has(name)) return 'closed';
  if (error instanceof TypeError) return 'broken'; // the request no longer fits the browser
  return 'failed';
}

/**
 * The real chooser, or null without a client ID (the build's `VITE_GOOGLE_CLIENT_ID`). `now` is the wall clock of the marks
 * kept ([fedCmBroken], [fedCmMissed]); `elapsed` the monotonic clock of [QUICK_MS] (a wall clock set meanwhile does not count).
 */
export function googleFedCm(clientId: string | undefined = import.meta.env.VITE_GOOGLE_CLIENT_ID,
  env: { win?: WindowLike; nav?: NavigatorLike; now?: () => number; elapsed?: () => number } = {}): FedCmPort | null {
  if (!clientId) return null;
  const win = env.win ?? (window as unknown as WindowLike);
  const nav = env.nav ?? (navigator as unknown as NavigatorLike);
  const now = env.now ?? Date.now;
  const elapsed = env.elapsed ?? (() => performance.now());
  const broken = (cause?: unknown) => { fedCmBroken(now()); return new FedCmError('broken', cause); };
  return {
    available() {
      return win.isSecureContext && typeof win.IdentityCredential === 'function' && typeof nav.credentials?.get === 'function'
        && (chromiumMajor(nav) ?? 0) >= MIN_CHROMIUM && fedCmOffUntil(now()) === 0;
    },
    async request() {
      const nonce = newNonce();
      const provider = {
        configURL: FEDCM_ACTIVE_CONFIG, clientId, nonce,
        params: { response_type: 'id_token', scope: 'email profile openid', ss_domain: win.location.origin, nonce },
        fields: ['name', 'email', 'picture'],
      };
      let credential: unknown;
      const asked = elapsed();
      let seen = false; // the page lost focus while asking: the chooser (or Google's sign-in window) was shown
      const blurred = () => { seen = true; };
      try {
        // Called before anything is awaited: active mode needs the press's user activation.
        const answer = nav.credentials!.get!({ identity: { context: 'signin', mode: 'active', providers: [provider] }, mediation: 'required' });
        win.addEventListener?.('blur', blurred);
        credential = await answer;
      } catch (error) {
        const reason = fedCmFailureOf(error, nav.onLine !== false);
        if (reason === 'broken') throw broken(error);
        const name = (error as { name?: unknown } | null)?.name;
        if (seen || name === 'IdentityCredentialError') fedCmSeen(); // the chooser was shown: no chain
        else if (reason === 'closed' && typeof name === 'string' && CLOSED.has(name)) {
          if (elapsed() - asked >= QUICK_MS) fedCmSeen(); // closed by the person, or a failure answered late: no chain
          else if (missesCounted(win, nav)) {
            const at = now();
            if (fedCmMissedRecently(at)) throw broken(error); // not shown, twice in a row
            fedCmMissed(at);
          }
        }
        throw new FedCmError(reason, error);
      } finally {
        win.removeEventListener?.('blur', blurred);
      }
      // No answer, no ID token, or not this request's: Google's answer is not what this page reads.
      const idToken = idTokenOf(credential);
      if (!idToken || nonceOf(idToken) !== nonce) throw broken();
      fedCmSeen();
      return idToken;
    },
  };
}
