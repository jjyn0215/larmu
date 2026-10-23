import { useSyncExternalStore } from 'react';

/**
 * The browser's connection flag. Web writes are online-only (the web keeps no outbox, m4-m5-plan W 공통): a write starts
 * only when this is true, and a write that gets no answer is reported as such, never queued.
 */
export function isOnline(): boolean {
  return typeof navigator === 'undefined' || navigator.onLine !== false;
}

export function useOnline(): boolean {
  return useSyncExternalStore(
    (onChange) => {
      window.addEventListener('online', onChange);
      window.addEventListener('offline', onChange);
      return () => {
        window.removeEventListener('online', onChange);
        window.removeEventListener('offline', onChange);
      };
    },
    isOnline,
    () => true,
  );
}
