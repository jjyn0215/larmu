import { useLayoutEffect, useState } from 'react';

const measurable = (el: Element | null | undefined): el is Element => !!el && typeof ResizeObserver !== 'undefined';

/** [el]'s content-box width now: its client width less its padding (what ResizeObserver reports as contentRect). */
function contentWidth(el: Element): number {
  const style = getComputedStyle(el);
  return el.clientWidth - (parseFloat(style.paddingLeft) || 0) - (parseFloat(style.paddingRight) || 0);
}

/**
 * Whether [el]'s content box is at least [min] px wide, or null where that cannot be measured (no element yet, or no
 * ResizeObserver — test DOMs, very old engines): callers then fall back to a media query. When the element is there on the
 * first render it is measured right away, so no frame shows the fallback's layout; then a ResizeObserver follows it, and the
 * component renders again only when the answer changes, not for every pixel (web v2 step 3 review).
 */
export function useWidthAtLeast(el: Element | null | undefined, min: number): boolean | null {
  const [fits, setFits] = useState<boolean | null>(() => (measurable(el) ? contentWidth(el) >= min : null));
  useLayoutEffect(() => {
    if (!measurable(el)) { setFits(null); return; }
    setFits(contentWidth(el) >= min); // an element that came after the first render: before it is painted
    const observer = new ResizeObserver((entries) => setFits(entries[entries.length - 1]!.contentRect.width >= min));
    observer.observe(el);
    return () => observer.disconnect();
  }, [el, min]);
  return fits;
}
