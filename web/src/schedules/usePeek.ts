import { useCallback } from 'react';
import { getLocation, useSearchParam } from '../router/router';

/** The history entry this page pushed for its open peek (location key), or null if the peek came with the URL. */
let pushedKey: number | null = null;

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
      pushedKey = getLocation().key;
    } else {
      const ours = pushedKey === getLocation().key;
      setPeek(id, { replace: true });
      pushedKey = ours ? getLocation().key : null;
    }
  }, [peek, setPeek]);
  const closePeek = useCallback(() => {
    if (pushedKey !== null && pushedKey === getLocation().key) {
      pushedKey = null;
      window.history.back();
    } else {
      pushedKey = null;
      setPeek(null, { replace: true });
    }
  }, [setPeek]);
  return { peek, openPeek, closePeek };
}
