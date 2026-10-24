import type { RoundStore } from './roundStore';

/**
 * Opening the account's round store (W11 review L-b): one retry, then the reason. Refused for good — the browser does not let
 * this page keep IndexedDB data (private windows: InvalidStateError, SecurityError, NotAllowedError) — means ringing is not
 * supported in this browser (turned off, registration released); any other failure (a lost connection, a busy disk) stops
 * only this page, which says so and tries again on the next load.
 */
export type StoreOpening = { ok: true; store: RoundStore } | { ok: false; refused: boolean };

const FOR_GOOD = new Set(['InvalidStateError', 'SecurityError', 'NotAllowedError']);
export const STORE_RETRY_MS = 500;

export async function openRoundStoreOnce(open: (userId: string) => Promise<RoundStore>, userId: string,
  wait: (ms: number) => Promise<void> = (ms) => new Promise((r) => setTimeout(r, ms))): Promise<StoreOpening> {
  let error: unknown;
  for (let attempt = 0; attempt < 2; attempt++) {
    try {
      return { ok: true, store: await open(userId) };
    } catch (e) {
      error = e;
      if (refusedForGood(e)) break;
      if (attempt === 0) await wait(STORE_RETRY_MS);
    }
  }
  return { ok: false, refused: refusedForGood(error) };
}

export function refusedForGood(error: unknown): boolean {
  return typeof error === 'object' && error !== null && FOR_GOOD.has((error as { name?: string }).name ?? '');
}
