import { forgetInviteToken } from '../groups/inviteToken';
import { resetRingEvents } from '../ringing/ringBus';
import { setRingOn } from '../ringing/settings';
import { clearRingPrefs } from '../schedules/ringPrefs';

/*
 * What a browser keeps of an account after its session ends (W13, web-ringing-plan W13).
 *
 * - `followed`: another tab ended the session (and cleaned up as its ending says), or this tab switched to the account another
 *   tab signed in as (that tab drops other accounts' data): only this page's memory — the last ring decisions, an invite token.
 * - `expired`: the session ran out (401 → “later”): also the account's cached ring plan, and its round ledger down to the keys
 *   that stop a round ringing twice if the same account signs in again before it expires (no titles; `RoundStore.forget`,
 *   review L2). This browser's ringing intent and per-alarm list stay, and signing in again continues them.
 * - `signedOut` (sign-out, or replaced by a sign-in in another browser — the server turned this browser's ringing off): the
 *   same, and also the ringing intent and per-alarm list, the group owner notices this account has seen, and Firebase's
 *   heartbeat record (privacy policy 9, docs/legal).
 * - `deleted` (the account is being deleted): the same, and the ledger goes entirely.
 * Settings and memory go at once (so a sign-in right after never races them); the databases afterwards (accountCleanup.ts,
 * loaded only then).
 */
export type SessionEnding = 'followed' | 'expired' | 'signedOut' | 'deleted';

export function forgetAccountNow(userId: string, ending: SessionEnding): void {
  resetRingEvents();
  forgetInviteToken();
  if (ending === 'followed' || ending === 'expired') return;
  clearRingPrefs(userId);
  setRingOn(userId, null);
  removeKeys((key) => key.startsWith(`larmu.ownerSeen.${userId}.`));
}

/** Removes this browser's localStorage keys that [doomed] picks; storage refused means nothing was kept either. */
function removeKeys(doomed: (key: string) => boolean): void {
  try {
    const keys: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const key = localStorage.key(i) ?? '';
      if (doomed(key)) keys.push(key);
    }
    keys.forEach((key) => localStorage.removeItem(key));
  } catch { /* storage refused: nothing kept either */ }
}

/** Settings and memory now, the databases next. */
export function forgetAccount(userId: string, ending: SessionEnding): Promise<void> {
  forgetAccountNow(userId, ending);
  if (ending === 'followed') return Promise.resolve();
  return import('./accountCleanup').then((m) => m.forgetAccountStorage(userId, ending));
}

/** Signing in as [userId]: other accounts' settings here (ringing, seen owner notices) go now, their round ledgers next (W13). */
export function welcomeAccount(userId: string): Promise<void> {
  removeKeys((key) => {
    const m = /^larmu\.ring\.(?:on|off)\.(.+)$/.exec(key) ?? /^larmu\.ownerSeen\.([^.]+)\./.exec(key);
    return m !== null && m[1] !== userId;
  });
  return import('./accountCleanup').then((m) => m.keepOnlyAccount(userId));
}
