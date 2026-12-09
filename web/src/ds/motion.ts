import { useEffect } from 'react';
import b2 from '../../../ui-contract/b2-tokens.json';
import { leaveGhost } from '../components/exitGhost';

/**
 * Motion for the v4 components (web v4 plan 2.1, 6.1): the system's “reduce motion” or `.reduce-motion` on <html> (the
 * tokens shorten every duration to 1 ms either way, generated/b2.css). Layers that leave keep a copy of their last frame
 * only when motion is on (B2's morph.js did the same).
 */
export const REDUCED_CLASS = 'reduce-motion';

export function reducedMotion(doc: Document = document): boolean {
  if (doc.documentElement.classList.contains(REDUCED_CLASS)) return true;
  const view = doc.defaultView;
  return !!view && typeof view.matchMedia === 'function' && view.matchMedia('(prefers-reduced-motion: reduce)').matches;
}

/** The exit of a layer that is leaving the page (components/exitGhost.ts), skipped when motion is reduced. */
export function leave(el: Element | null, into?: Node | null): void {
  if (el && reducedMotion(el.ownerDocument)) return;
  leaveGhost(el, into);
}

/** How a list or picker scrolls an item into view: smooth with motion, at once without. */
export const scrollBehavior = (doc: Document = document): ScrollBehavior => (reducedMotion(doc) ? 'auto' : 'smooth');

/** The breakpoints the layout and the pickers share (ui-contract/b2-tokens.json `breakpoint`). */
export const BREAKPOINT = b2.breakpoint;
/** Under 600 px wide a picker opens as a bottom sheet, from 600 as a popover under its button (B2: the width, not the pointer). */
export const compactWidth = (win: Window = window): boolean => win.innerWidth < BREAKPOINT.compact;

/** The glass blurs again this long after the last input or change (b2-tokens.json `behavior`). */
export const GLASS_IDLE_MS = b2.behavior['glass-idle-ms'];

/**
 * Glass blur only while nothing moves (web v4 plan 2.1): `.idle` on [root] from [GLASS_IDLE_MS] after the last pointer, key,
 * wheel or scroll, gone on the next one (on software rendering the blur halves the frame rate while things move).
 */
export function useGlassIdle(root: HTMLElement | null = typeof document === 'undefined' ? null : document.documentElement): void {
  useEffect(() => {
    if (!root) return;
    const win = root.ownerDocument.defaultView;
    if (!win) return;
    let timer = 0;
    const busy = () => {
      root.classList.remove('idle');
      win.clearTimeout(timer);
      timer = win.setTimeout(() => root.classList.add('idle'), GLASS_IDLE_MS);
    };
    const events = ['pointermove', 'pointerdown', 'keydown', 'wheel', 'scroll'] as const;
    for (const e of events) win.addEventListener(e, busy, { passive: true, capture: true });
    busy();
    return () => {
      for (const e of events) win.removeEventListener(e, busy, { capture: true });
      win.clearTimeout(timer);
      root.classList.remove('idle');
    };
  }, [root]);
}
