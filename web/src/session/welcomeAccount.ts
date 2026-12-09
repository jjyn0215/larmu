/*
 * Signing in as an account drops what other accounts left in this browser (W13, forgetAccount.ts). Apart from forgetAccount.ts
 * (which reaches the app's React settings) so the landing's Google button can do it too, without React (site/landing/signIn.ts).
 */

/** Removes this browser's localStorage keys that [doomed] picks; storage refused means nothing was kept either. */
export function removeKeys(doomed: (key: string) => boolean): void {
  try {
    const keys: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const key = localStorage.key(i) ?? '';
      if (doomed(key)) keys.push(key);
    }
    keys.forEach((key) => localStorage.removeItem(key));
  } catch { /* storage refused: nothing kept either */ }
}

/** Signing in as [userId]: other accounts' settings here (ringing, seen owner notices) go now, their round ledgers next (W13). */
export function welcomeAccount(userId: string): Promise<void> {
  removeKeys((key) => {
    const m = /^larmu\.ring\.(?:on|off)\.(.+)$/.exec(key) ?? /^larmu\.ownerSeen\.([^.]+)\./.exec(key);
    return m !== null && m[1] !== userId;
  });
  return import('./accountCleanup').then((m) => m.keepOnlyAccount(userId));
}
