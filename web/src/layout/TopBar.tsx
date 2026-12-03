import { forwardRef, type ReactNode } from 'react';

/**
 * The bar across the top, up to 1023px only (the nav is a drawer there): the menu button and the name. From 1024px the side
 * nav reaches the top of the window (web polish 2026-12-03); this browser's ringing and the bands are at the top of <main>
 * (RingStatus, BandStack) and the help is in the nav.
 */
export const TopBar = forwardRef<HTMLElement, { children: ReactNode }>(function TopBar({ children }, ref) {
  return <header ref={ref} className="web-top">{children}</header>;
});
