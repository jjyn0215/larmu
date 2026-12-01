import { createContext, useContext } from 'react';
import type { MobileKind } from '../platform/media';

export type NotificationState = NotificationPermission | 'unsupported';

/**
 * What the shell needs from features that come later: the web session (W1) and this browser's ringing setting (W7).
 * Until they exist the defaults describe a signed-out browser with ringing off.
 */
export interface ShellStatus {
  signedIn: boolean;
  /** “Ring in this browser” (browser-local, off by default, web-ringing-plan W-D6). */
  ringEnabled: boolean;
  notificationPermission: NotificationState;
}

export function currentNotificationPermission(): NotificationState {
  return typeof Notification === 'undefined' ? 'unsupported' : Notification.permission;
}

export const defaultShellStatus = (): ShellStatus => ({ signedIn: false, ringEnabled: false, notificationPermission: currentNotificationPermission() });

export const ShellStatusContext = createContext<ShellStatus | null>(null);

export function useShellStatus(): ShellStatus {
  return useContext(ShellStatusContext) ?? defaultShellStatus();
}

/**
 * The banner states of the design (webring.js W.banner), in priority order; tablets get their own wording (W6). The top bar is
 * the signed-in frame's: before signing in there is no ringing status (design/web-v3 로그인 전).
 */
export type BannerState = 'mobile' | 'tablet' | 'denied' | 'on' | 'off';

export function bannerState(status: ShellStatus, mobile: MobileKind | null): BannerState {
  if (mobile) return mobile === 'tablet' ? 'tablet' : 'mobile';
  if (status.ringEnabled && status.notificationPermission === 'denied') return 'denied';
  return status.ringEnabled ? 'on' : 'off';
}
