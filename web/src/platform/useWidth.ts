import { useEffect, useState } from 'react';

/**
 * Content-box width of [el] while it is shown (ResizeObserver), or null where that cannot be measured (no element yet, or no
 * ResizeObserver — test DOMs, very old engines): callers then fall back to a media query.
 */
export function useElementWidth(el: Element | null | undefined): number | null {
  const [width, setWidth] = useState<number | null>(null);
  useEffect(() => {
    if (!el || typeof ResizeObserver === 'undefined') { setWidth(null); return; }
    const observer = new ResizeObserver((entries) => setWidth(entries[entries.length - 1]!.contentRect.width));
    observer.observe(el);
    return () => observer.disconnect();
  }, [el]);
  return width;
}
