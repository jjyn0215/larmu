import { forgetInviteToken } from '../groups/inviteToken';
import { resetRingEvents } from '../ringing/ringBus';
import { setRingOn } from '../ringing/settings';
import { clearRingPrefs } from '../schedules/ringPrefs';

/*
 * What a browser keeps of an account after its session ends (W13, web-ringing-plan W13).
 *
 * - `expired`: the session ran out (401 → “later”), or another tab ended it: only this page's memory — the last ring
 *   decisions, an invite token. The account's settings stay, and signing in again continues them.
 * - `signedOut` (sign-out, or replaced by a sign-in in another browser — the server turned this browser's ringing off): also
 *   this browser's ringing intent and per-alarm list, Firebase's heartbeat record, and the account's round ledger down to the
 *   keys that stop a round ringing twice if the same account signs in again before it expires (no titles; `RoundStore.forget`).
 * - `switched` (another account signed in here) and `deleted` (the account is being deleted): the same, and the ledger goes
 *   entirely.
 * Settings and memory go at once (so a sign-in right after never races them); the databases afterwards (accountCleanup.ts,
 * loaded only then).
 */
export type SessionEnding = 'expired' | 'signedOut' | 'switched' | 'deleted';

export function forgetAccountNow(userId: string, ending: SessionEnding): void {
  resetRingEvents();
  forgetInviteToken();
  if (ending === 'expired') return;
  clearRingPrefs(userId);
  setRingOn(userId, null);
}

/** Settings and memory now, the databases next. */
export function forgetAccount(userId: string, ending: SessionEnding): Promise<void> {
  forgetAccountNow(userId, ending);
  if (ending === 'expired') return Promise.resolve();
  return import('./accountCleanup').then((m) => m.forgetAccountStorage(userId, ending));
}

/** Signing in as [userId]: other accounts' settings here go now, their round ledgers next (W13). */
export function welcomeAccount(userId: string): Promise<void> {
  try {
    const doomed: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const key = localStorage.key(i) ?? '';
      const m = /^larmu\.ring\.(on|off)\.(.+)$/.exec(key);
      if (m && m[2] !== userId) doomed.push(key);
    }
    doomed.forEach((key) => localStorage.removeItem(key));
  } catch { /* storage refused: nothing kept either */ }
  return import('./accountCleanup').then((m) => m.keepOnlyAccount(userId));
}
