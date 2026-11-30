import { useCallback } from 'react';
import { getLocation, useSearchParam } from '../router/router';

/**
 * The history entry this page pushed for its open peek (the router's entry number), or null if the peek came with the URL.
 * A number, not the location's key: switching rows replaces the entry and keeps its number, even when the switch waited for
 * “변경 버리기” (step 6 review) — so closing still goes back over that one entry.
 */
let pushedIndex: number | null = null;

/**
 * `?peek=<alarmId|new>` as the peek's state (W2; m4-m5-plan W2 비고 “피크 닫기 history”). Opening from the page pushes one
 * entry, switching rows while it is open replaces it, and closing goes back over that entry — so Back after closing does
 * not reopen it. A peek that arrived with the URL (link, reload) is closed by replacing the address.
 */
export function usePeek(): { peek: string | null; openPeek(id: string): void; closePeek(): void } {
  const [peek, setPeek] = useSearchParam('peek');
  const openPeek = useCallback((id: string) => {
    if (peek === null) {
      setPeek(id);
      pushedIndex = getLocation().index;
    } else {
      setPeek(id, { replace: true }); // the same entry: pushedIndex stands
    }
  }, [peek, setPeek]);
  const closePeek = useCallback(() => {
    const here = getLocation().index;
    if (pushedIndex !== null && here !== null && pushedIndex === here) {
      pushedIndex = null;
      window.history.back();
    } else {
      pushedIndex = null;
      setPeek(null, { replace: true });
    }
  }, [setPeek]);
  return { peek, openPeek, closePeek };
}
