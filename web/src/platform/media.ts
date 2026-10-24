import { useSyncExternalStore } from 'react';

/** `matchMedia` that is false where the API is missing (old engines, test DOMs) instead of throwing. */
export function mediaMatches(query: string): boolean {
  return typeof window !== 'undefined' && typeof window.matchMedia === 'function' && window.matchMedia(query).matches;
}

export function useMediaQuery(query: string): boolean {
  return useSyncExternalStore(
    (onChange) => {
      if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return () => {};
      const list = window.matchMedia(query);
      list.addEventListener('change', onChange);
      return () => list.removeEventListener('change', onChange);
    },
    () => mediaMatches(query),
    () => false,
  );
}

/** Layout breakpoint of the design (README “React 이식 메모”): at or below 768px the side nav, peek and tables change form. */
export const NARROW = '(max-width: 768px)';
export const REDUCED_MOTION = '(prefers-reduced-motion: reduce)';

interface UserAgentData {
  mobile?: boolean;
}

/** A touch screen as the only way to point (phones, tablets without a mouse or trackpad). */
export const TOUCH_ONLY = '(pointer: coarse) and (hover: none)';

export type MobileKind = 'phone' | 'tablet';

interface NavigatorLike {
  userAgentData?: UserAgentData;
  platform?: string;
  maxTouchPoints?: number;
}

/**
 * Shorter screen side (CSS px) from which a touch-only device counts as a tablet (W6): phones stay under it (the largest are
 * about 480 wide), the smallest tablets reach it (7-inch Android about 600, iPad mini 744).
 */
export const TABLET_MIN_SIDE = 600;

/**
 * Phone or tablet browser (web-ringing-plan W-D9: ringing settings are hidden there, management stays). Decided for W7
 * (2026-10-23), any of:
 * - UA Client Hints `mobile` (Chromium on phones) — a phone;
 * - iPadOS in desktop mode (reports a Mac: `MacIntel` with touch points) — its Safari freezes background tabs too; a tablet;
 * - the primary pointer is coarse **and** cannot hover ([touchOnly]) — phones and tablets, including Android tablets (which
 *   report mobile=false but still freeze background tabs) and iOS/iPadOS Safari (no Client Hints); a tablet from
 *   [TABLET_MIN_SIDE] (W6, so the wording says “tablet” there). A 2-in-1 PC whose primary pointer is a mouse or trackpad
 *   keeps the setting (P6 had “coarse” alone, which hid it on touch PCs).
 * Null: a computer. Real phones, tablets and 2-in-1s are re-checked by hand (m4-m5-plan O2).
 */
export function mobileKindOf(nav: NavigatorLike, touchOnly: boolean, screen: { width: number; height: number } | undefined): MobileKind | null {
  if (nav.userAgentData?.mobile === true) return 'phone';
  if (nav.platform === 'MacIntel' && (nav.maxTouchPoints ?? 0) > 1) return 'tablet';
  if (!touchOnly) return null;
  return screen && Math.min(screen.width, screen.height) >= TABLET_MIN_SIDE ? 'tablet' : 'phone';
}

export function mobileKind(touchOnly: boolean = mediaMatches(TOUCH_ONLY)): MobileKind | null {
  if (typeof navigator === 'undefined') return null;
  return mobileKindOf(navigator as Navigator & NavigatorLike, touchOnly, typeof screen === 'undefined' ? undefined : screen);
}

export const isMobileBrowser = (): boolean => mobileKind() !== null;

export function useMobileKind(): MobileKind | null {
  return mobileKind(useMediaQuery(TOUCH_ONLY));
}

export const useIsMobileBrowser = (): boolean => useMobileKind() !== null;
