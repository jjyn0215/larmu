import { readPref, writePref } from '../platform/prefs';

/**
 * What this browser last learned about its cookie session (web-check bug 10): `in` as soon as a sign-in's session answer sets the
 * cookie or a page finds one, `out` once the server said there is none (a 401 from the API itself — never a timeout, no network,
 * a proxy's or Access's page) or the session ended here; null when it never learned (storage cleared).
 * Taken as an answer by the public landing only (Codex H2), to skip its “signed in → to the app” check when the answer is a known
 * 401 — a stale hint there only means the landing stays where it is. The app's pages always ask the cookie and never take this
 * for the answer: to them an `in` (another tab's sign-in, heard as a storage event or found newer than a “no session” they were
 * just told) is only a reason to ask the cookie again (sessionCore.ts). The cookie is HttpOnly, so this is all a page can know
 * without asking. Nothing about the account is kept: one word and when it was learned, shared by the tabs.
 */
export type SessionHint = 'in' | 'out';
const NAME = 'session';
/** The localStorage key (prefs.ts adds `larmu.`): the landing listens for another tab's sign-in on it. */
export const SESSION_HINT_KEY = 'larmu.' + NAME;
/** A known `out` is trusted this long: after it the landing asks once more (one 401 a day at most there when signed out). */
export const OUT_TRUSTED_MS = 24 * 60 * 60_000;

/** `in:<ms>` / `out:<ms>`, when it was learned (a bare word: time 0). */
export function parseSessionHint(raw: string | null): { hint: SessionHint; at: number } | null {
  const m = raw ? /^(in|out)(?::(\d{1,16}))?$/.exec(raw) : null;
  return m ? { hint: m[1] as SessionHint, at: m[2] ? Number(m[2]) : 0 } : null;
}

/** The hint now (tests and the landing's checks read it; the app's pages do not). */
export function sessionHint(): SessionHint | null {
  return parseSessionHint(readPref(NAME))?.hint ?? null;
}

/** The hint with when it was learned: which sign-in an `in` is (sessionCore.ts tells one it has not asked the cookie about yet). */
export function sessionHintRecord(): { hint: SessionHint; at: number } | null {
  return parseSessionHint(readPref(NAME));
}

/** Learned now, for certain: signed in here, signed out here or in another tab. */
export function setSessionHint(hint: SessionHint, at = Date.now()): void {
  writePref(NAME, `${hint}:${at}`);
}

/**
 * A probe's answer, sent at [askedAt]: kept only when nothing else was learned since it was sent — a sign-in (here or in another
 * tab) after a probe went out writes `in` later than [askedAt], and that probe's late “no session” does not undo it (Codex H2).
 * Returns the hint in force afterwards. [now]: when it is learned (the answer's arrival).
 */
export function learnSessionHint(hint: SessionHint, askedAt: number, now = Date.now()): SessionHint {
  const known = parseSessionHint(readPref(NAME));
  if (known && known.hint !== hint && known.at >= askedAt) return known.hint;
  setSessionHint(hint, now);
  return hint;
}

/** Known to be signed out, learned within [OUT_TRUSTED_MS]: no probe (its answer would be a known 401). */
export function knownSignedOut(now = Date.now()): boolean {
  const h = parseSessionHint(readPref(NAME));
  return h?.hint === 'out' && Math.abs(now - h.at) < OUT_TRUSTED_MS; // a clock set back far: asked again too
}
