import { NO_ANSWER, type WebSession } from '../api';
import type { StringKey } from '../i18n/strings';
import { regionTag, type Lang } from '../i18n/languages';

/*
 * What a web sign-in needs besides React (W1): the app's SessionProvider and the landing's Google button (site/landing/signIn.ts,
 * user decision 2026-12-09) make the same `POST /sessions/web` and `POST /account/enroll` and read their answers the same way.
 * Nothing here keeps a token, and nothing here needs React (the landing loads none of the app).
 */

/** platform/online.ts `isOnline`, without its React hook beside it. */
const isOnline = () => typeof navigator === 'undefined' || navigator.onLine !== false;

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

/** Server answers to `POST /sessions/web` that the sign-in explains (others: the generic failure). */
const SIGN_IN_CODES: Record<string, StringKey> = {
  ACCOUNT_DELETION_PENDING: 'web.deletionPending',
};

/** The line for a `POST /sessions/web` that made no session ([code]: its error code). */
export const signInNotice = (code: string): StringKey =>
  SIGN_IN_CODES[code] ?? (code === NO_ANSWER && !isOnline() ? 'offline.login' : 'web.signInFailed');

/**
 * The line for a `POST /account/enroll` that made no account: `nameRule` when only the name was wrong (the sign-up step stays),
 * otherwise why it is over.
 */
export function enrollNotice(answer: { status: number | null; code: string }): StringKey {
  if (answer.code === 'INVALID_DISPLAY_NAME') return 'web.signup.nameRule';
  return answer.status === 401 ? 'web.signup.expired' : answer.code === 'ACCOUNT_DELETION_PENDING' ? 'web.deletionPending'
    : answer.code === NO_ANSWER && !isOnline() ? 'offline.login' : 'web.signInFailed';
}

/** What the browser says about the person's formats, for a new account (changed later in the app's settings). */
export function browserPreferences(lang: Lang) {
  const zone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
  const tag = typeof navigator !== 'undefined' && /^[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*$/.test(navigator.language) ? navigator.language : regionTag(lang);
  const cycle = new Intl.DateTimeFormat(tag, { hour: 'numeric' }).resolvedOptions().hourCycle;
  return { uiLanguage: lang, formatLocale: tag, displayZoneId: zone, hourCycle: cycle === 'h11' || cycle === 'h12' ? 'H12' as const : 'H23' as const };
}

/**
 * A sign-in made on the landing (its Google button), told to the app page it opens next in this tab: what only that sign-in's
 * answer knows — the browsers it signed out (FR-031, the app's band) and whether it made the account. Never a token: the
 * session is the cookie, which the app asks as always. Taken once, within a minute, and only for the account the cookie has.
 */
export type LandingSignIn = { userId: string; replaced: ReplacedBrowsers | null; signedUp: boolean };
const HANDOVER = 'larmu:landingSignIn';
const HANDOVER_MS = 60_000;

export function handOverSignIn(record: LandingSignIn, now = Date.now()): void {
  try {
    sessionStorage.setItem(HANDOVER, JSON.stringify({ ...record, at: now }));
  } catch { /* storage refused: the app just does not say it */ }
}

let taken: LandingSignIn | null | undefined;

/** Once per page load (the same answer to every later call, StrictMode's double render included), removed from storage at once. */
export function takeLandingSignIn(now = Date.now()): LandingSignIn | null {
  if (taken === undefined) taken = readHandedOver(now);
  return taken;
}

/** Tests: a new page load. */
export function resetLandingSignIn(): void {
  taken = undefined;
}

function readHandedOver(now: number): LandingSignIn | null {
  let raw: string | null = null;
  try {
    raw = sessionStorage.getItem(HANDOVER);
    sessionStorage.removeItem(HANDOVER);
  } catch {
    return null;
  }
  try {
    const r = JSON.parse(raw ?? 'null') as Partial<LandingSignIn & { at: number }> | null;
    if (!r || typeof r.userId !== 'string' || typeof r.at !== 'number' || now - r.at > HANDOVER_MS || r.at > now + 5_000) return null;
    const replaced = r.replaced && Array.isArray(r.replaced.names) && typeof r.replaced.count === 'number'
      ? { names: r.replaced.names.filter((n): n is string => typeof n === 'string'), count: r.replaced.count, ringing: r.replaced.ringing === true } : null;
    return { userId: r.userId, replaced, signedUp: r.signedUp === true };
  } catch {
    return null;
  }
}
