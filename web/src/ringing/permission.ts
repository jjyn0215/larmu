import { useSyncExternalStore } from 'react';
import { currentNotificationPermission, type NotificationState } from '../layout/shellStatus';

/*
 * Notification permission, kept live (m4-m5-plan W7 · P6 이관): a change made in the browser's site settings shows through the
 * Permissions API `change` event where there is one, and is read again whenever the tab becomes visible or gets focus.
 */
function subscribe(onChange: () => void): () => void {
  let status: PermissionStatus | null = null;
  let live = true;
  navigator.permissions?.query({ name: 'notifications' as PermissionName })
    .then((s) => { if (!live) return; status = s; s.addEventListener('change', onChange); })
    .catch(() => {});
  document.addEventListener('visibilitychange', onChange);
  window.addEventListener('focus', onChange);
  return () => {
    live = false;
    status?.removeEventListener('change', onChange);
    document.removeEventListener('visibilitychange', onChange);
    window.removeEventListener('focus', onChange);
  };
}

export function useNotificationPermission(): NotificationState {
  return useSyncExternalStore(subscribe, currentNotificationPermission, () => 'default');
}

/**
 * Asks for notification permission. Call it directly in the click handler (browsers only ask inside a user gesture); older
 * Safari takes a callback instead of returning a promise.
 */
export function requestNotificationPermission(): Promise<NotificationState> {
  if (typeof Notification === 'undefined') return Promise.resolve('unsupported');
  return new Promise((resolve) => {
    const answer = Notification.requestPermission((p) => resolve(p));
    if (answer && typeof answer.then === 'function') answer.then(resolve, () => resolve(Notification.permission));
  });
}
