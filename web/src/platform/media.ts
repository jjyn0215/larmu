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

/**
 * Phone or tablet browser (web-ringing-plan W-D9: ringing settings are hidden there, management stays). UA Client Hints
 * `mobile` where the browser has them, or a coarse primary pointer (iOS Safari has no Client Hints; Android tablets
 * report mobile=false but still freeze background tabs).
 */
export function isMobileBrowser(): boolean {
  const ua = typeof navigator === 'undefined' ? undefined : (navigator as Navigator & { userAgentData?: UserAgentData }).userAgentData;
  return ua?.mobile === true || mediaMatches('(pointer: coarse)');
}

export function useIsMobileBrowser(): boolean {
  const coarse = useMediaQuery('(pointer: coarse)');
  return coarse || isMobileBrowser();
}
