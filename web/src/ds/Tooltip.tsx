import { cloneElement, useEffect, useLayoutEffect, useRef, useState, type FocusEvent, type PointerEvent, type ReactElement } from 'react';
import { createPortal } from 'react-dom';
import { leave } from './motion';

/**
 * B2's tooltip for icon buttons (web v4 plan 2.2 C1): on hover and on keyboard focus, gone on Escape, on leaving and on blur
 * (WCAG 1.4.13: dismissable without moving, persists while the control is hovered or focused). The button keeps its own name
 * (aria-label); the tip shows the same words for sighted users and is hidden from screen readers so they are not read twice.
 * Placed under the control, above it when there is no room, inside the window.
 */
export function Tooltip({ text, children }: { text: string; children: ReactElement<{ onPointerEnter?: (e: PointerEvent) => void; onPointerLeave?: (e: PointerEvent) => void; onFocus?: (e: FocusEvent) => void; onBlur?: (e: FocusEvent) => void }> }) {
  const [at, setAt] = useState<HTMLElement | null>(null);
  const p = children.props;
  return (
    <>
      {cloneElement(children, {
        onPointerEnter: (e: PointerEvent) => { p.onPointerEnter?.(e); if (e.pointerType !== 'touch') setAt(e.currentTarget as HTMLElement); },
        onPointerLeave: (e: PointerEvent) => { p.onPointerLeave?.(e); setAt(null); },
        // Keyboard focus only: a click's focus would show it under the finger or the menu it opens.
        onFocus: (e: FocusEvent) => { p.onFocus?.(e); if (keyboardFocus(e.currentTarget as HTMLElement)) setAt(e.currentTarget as HTMLElement); },
        onBlur: (e: FocusEvent) => { p.onBlur?.(e); setAt(null); },
      })}
      {at ? <Tip text={text} target={at} onDismiss={() => setAt(null)} /> : null}
    </>
  );
}

/** Focus that shows its ring (keyboard), where the browser can tell; otherwise yes. */
function keyboardFocus(el: HTMLElement): boolean {
  try { return el.matches(':focus-visible'); } catch { return true; }
}

function Tip({ text, target, onDismiss }: { text: string; target: HTMLElement; onDismiss: () => void }) {
  const ref = useRef<HTMLDivElement>(null);
  const doc = target.ownerDocument;
  let root = doc.getElementById('tip-root');
  if (!root) {
    root = doc.createElement('div');
    root.id = 'tip-root';
    doc.body.append(root);
  }
  useLayoutEffect(() => {
    const tip = ref.current;
    if (!tip) return;
    const win = doc.defaultView ?? window;
    const r = target.getBoundingClientRect();
    const below = r.bottom + 6 + tip.offsetHeight <= win.innerHeight;
    tip.style.top = `${below ? r.bottom + 6 : r.top - tip.offsetHeight - 6}px`;
    tip.style.left = `${Math.max(8, Math.min(r.left + r.width / 2 - tip.offsetWidth / 2, win.innerWidth - tip.offsetWidth - 8))}px`;
    return () => leave(tip, root);
  }, [doc, root, target]);
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onDismiss(); };
    doc.addEventListener('keydown', onKey);
    // A target that goes away (a re-render, a closed panel) takes its tip with it.
    const watch = new MutationObserver(() => { if (!target.isConnected) onDismiss(); });
    watch.observe(doc.body, { childList: true, subtree: true });
    return () => { doc.removeEventListener('keydown', onKey); watch.disconnect(); };
  }, [doc, target, onDismiss]);
  return createPortal(<div ref={ref} className="tip" aria-hidden="true">{text}</div>, root);
}
