import { mediaMatches, REDUCED_MOTION } from '../platform/media';

/** Controls that answer a press with the M3 state layer spreading from the pressed point (README 모션 스펙: 리플). */
export const RIPPLE_TARGETS = '.btn, .icon-btn, .rm-item, .web-nav a, .gcard, .wtabs button, .cf-opt, .ev, .day, .seg > button, [data-ripple]';

/**
 * Spread 420ms `(.2,0,0,1)` from scale .08 to the farthest corner, then fade 260ms (shown at least 140ms). Reduced motion:
 * no spread, the layer only fades in and out. Purely visual (aria-hidden span), behind the control's content.
 */
export function ripple(el: HTMLElement, clientX: number, clientY: number): void {
  const box = el.getBoundingClientRect();
  if (!box.width || typeof el.animate !== 'function') return;
  const x = clientX - box.left;
  const y = clientY - box.top;
  const size = 2 * Math.hypot(Math.max(x, box.width - x), Math.max(y, box.height - y));
  const span = document.createElement('span');
  span.className = 'rip';
  span.setAttribute('aria-hidden', 'true');
  Object.assign(span.style, { left: `${x - size / 2}px`, top: `${y - size / 2}px`, width: `${size}px`, height: `${size}px` });
  el.append(span);
  const reduced = mediaMatches(REDUCED_MOTION);
  const started = performance.now();
  if (reduced) span.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 90, easing: 'linear', fill: 'forwards' });
  else span.animate([{ transform: 'scale(.08)', opacity: 0.6 }, { transform: 'scale(1)', opacity: 1 }], { duration: 420, easing: 'cubic-bezier(.2,0,0,1)', fill: 'forwards' });
  let gone = false;
  const out = () => {
    if (gone) return;
    gone = true;
    const fade = () => span.animate([{ opacity: 1 }, { opacity: 0 }], { duration: reduced ? 120 : 260, easing: 'linear', fill: 'forwards' })
      .finished.then(() => span.remove(), () => span.remove());
    setTimeout(fade, reduced ? 0 : Math.max(0, 140 - (performance.now() - started)));
  };
  for (const type of ['pointerup', 'pointercancel', 'pointerleave']) el.addEventListener(type, out, { once: true });
  setTimeout(out, 1600);
}

/** One delegated listener for the whole page; returns the remover. */
export function installRipple(doc: Document = document): () => void {
  const onDown = (e: PointerEvent) => {
    if (e.button > 0) return;
    const el = (e.target as Element | null)?.closest<HTMLElement>(RIPPLE_TARGETS);
    if (!el || el.matches(':disabled') || el.getAttribute('aria-disabled') === 'true') return;
    ripple(el, e.clientX, e.clientY);
  };
  doc.addEventListener('pointerdown', onDown);
  return () => doc.removeEventListener('pointerdown', onDown);
}
