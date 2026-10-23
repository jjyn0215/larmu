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

/**
 * Phone or tablet browser (web-ringing-plan W-D9: ringing settings are hidden there, management stays). Decided for W7
 * (2026-10-23), any of:
 * - UA Client Hints `mobile` (Chromium on phones);
 * - the primary pointer is coarse **and** cannot hover — phones and tablets, including Android tablets (which report
 *   mobile=false but still freeze background tabs) and iOS/iPadOS Safari (no Client Hints). A 2-in-1 PC whose primary pointer
 *   is a mouse or trackpad keeps the setting (P6 had “coarse” alone, which hid it on touch PCs);
 * - iPadOS in desktop mode (reports a Mac: `MacIntel` with touch points) — its Safari freezes background tabs too.
 * Re-checked on real devices in W6 (m4-m5-plan O2).
 */
export function isMobileBrowser(): boolean {
  if (typeof navigator === 'undefined') return false;
  const ua = (navigator as Navigator & { userAgentData?: UserAgentData }).userAgentData;
  const iPadDesktop = navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1;
  return ua?.mobile === true || mediaMatches(TOUCH_ONLY) || iPadDesktop;
}

export function useIsMobileBrowser(): boolean {
  const touchOnly = useMediaQuery(TOUCH_ONLY);
  return touchOnly || isMobileBrowser();
}
