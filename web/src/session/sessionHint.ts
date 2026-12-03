import { readPref, writePref } from '../platform/prefs';

/**
 * What this browser last learned about its cookie session (web-check bug 10): `in` after a sign-in or a probe that found one,
 * `out` once the server said there is none or the session ended here; null when it never learned (an older version, storage
 * cleared) — then the pages ask the server as before. The cookie is HttpOnly, so only this hint lets the landing and the
 * sign-in page skip a probe whose answer is a known 401 (one per visit in the console before). Nothing about the account is
 * kept: one word, shared by the tabs (another tab's sign-in writes `in` before anything here reads it).
 */
export type SessionHint = 'in' | 'out';
const NAME = 'session';

export function sessionHint(): SessionHint | null {
  const v = readPref(NAME);
  return v === 'in' || v === 'out' ? v : null;
}

export function setSessionHint(hint: SessionHint): void {
  writePref(NAME, hint);
}
