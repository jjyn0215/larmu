import { heldInviteToken, holdInviteToken } from '../groups/inviteToken';

/**
 * The way back from Google's whole-page sign-in (user decision 2026-12-02): the page leaves, so what it held in memory and
 * must find again is put in this tab's sessionStorage right before leaving and taken out — once — on return.
 * - The address (path and query): Firebase comes back to the address it left from; kept too, so the page returns there even
 *   if it comes back elsewhere.
 * - The invite token of `/invite#<token>`: in memory only (inviteToken.ts, review H1), never in the address while Google is
 *   asked — Firebase sends the address to its handler — so it waits here, in this tab only, for the round trip.
 * A record older than [MAX_AGE_MS] (a tab left at Google's page, then opened again) is not used.
 */
const KEY = 'larmu:signInReturn';
export const MAX_AGE_MS = 15 * 60_000;

export type SignInReturn = { path: string; invite: string | null; at: number };

/** Kept right before the page leaves for Google. False: this tab cannot keep it (then the page does not leave). */
export function rememberSignInReturn(now = Date.now()): boolean {
  const record: SignInReturn = { path: window.location.pathname + window.location.search, invite: heldInviteToken(), at: now };
  try {
    sessionStorage.setItem(KEY, JSON.stringify(record));
    return true;
  } catch {
    return false;
  }
}

/** The page did not leave after all (an error, or the browser's back button brought this very page back). */
export function forgetSignInReturn(): void {
  try {
    sessionStorage.removeItem(KEY);
  } catch {
    // nothing kept
  }
}

function parse(raw: string | null, now: number): SignInReturn | null {
  if (!raw) return null;
  try {
    const r = JSON.parse(raw) as Partial<SignInReturn>;
    if (typeof r.path !== 'string' || !r.path.startsWith('/') || r.path.startsWith('//') || typeof r.at !== 'number') return null;
    if (now - r.at > MAX_AGE_MS || r.at - now > 60_000) return null;
    return { path: r.path, invite: typeof r.invite === 'string' ? r.invite : null, at: r.at };
  } catch {
    return null;
  }
}

let taken: SignInReturn | null | undefined;

/**
 * Once per page load (the same answer to every later call, StrictMode's double render included): the record left before
 * leaving for Google, removed from storage at once, its invite token back in memory. Null: this page load is not a return.
 */
export function takeSignInReturn(now = Date.now()): SignInReturn | null {
  if (taken !== undefined) return taken;
  let raw: string | null = null;
  try {
    raw = sessionStorage.getItem(KEY);
    sessionStorage.removeItem(KEY);
  } catch {
    raw = null;
  }
  taken = parse(raw, now);
  if (taken?.invite && heldInviteToken() === null) holdInviteToken(taken.invite);
  return taken;
}

/** Tests: a new page load. */
export function resetSignInReturn(): void {
  taken = undefined;
}
