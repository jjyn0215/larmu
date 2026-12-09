import { useEffect, useRef, useSyncExternalStore, type RefObject } from 'react';
import { focusElement, inertOthers, tabbables, trapTab } from './focus';

/** Open modals, innermost last: only the top one answers Tab/Esc. */
const stack: symbol[] = [];
let scrollLocks = 0;
const watchers = new Set<() => void>();
const changed = () => { for (const watch of [...watchers]) watch(); };

/**
 * Marks a modal's layer while it is modal (the layer it keeps interactive: its scrim and panel). A picker opened inside it
 * puts its list or sheet in this layer (ds/Overlay popRoot), never in the page's root that the modal made inert.
 */
export const MODAL_LAYER = 'data-modal-layer';

export type InitialFocus = 'first' | 'container' | RefObject<HTMLElement | null>;

export interface ModalOptions {
  /** Esc. Leave undefined to ignore Esc (the ringing dialog, W9). */
  onEscape?: () => void;
  initialFocus?: InitialFocus;
  /** Element to focus after closing when the opener is gone (e.g. the page heading). */
  fallbackFocus?: () => HTMLElement | null;
  /** Wrapper kept interactive with the modal (its scrim, which must still take clicks); the modal itself by default. */
  layer?: RefObject<HTMLElement | null>;
  /**
   * Read when it closes: false leaves focus where the page puts it (a drawer link that went to another page, whose heading
   * takes focus). True by default.
   */
  returnFocus?: () => boolean;
}

/**
 * Modal behaviour for `ref` while `active`: the rest of the page becomes inert (screen readers and Tab stay inside),
 * Tab wraps, Esc goes to `onEscape`, page scroll is locked, focus moves inside (unless it is there already) and returns to
 * whatever opened it (README 접근성).
 */
export function useModal(ref: RefObject<HTMLElement | null>, active: boolean, options: ModalOptions = {}): void {
  const opts = useRef(options);
  opts.current = options;

  useEffect(() => {
    const root = ref.current;
    if (!active || !root) return;
    const doc = root.ownerDocument;
    const id = Symbol('modal');
    const opener = doc.activeElement instanceof HTMLElement && doc.activeElement !== doc.body ? doc.activeElement : null;
    stack.push(id);
    const layer = opts.current.layer?.current ?? root;
    const marked = !layer.hasAttribute(MODAL_LAYER);
    if (marked) layer.setAttribute(MODAL_LAYER, '');
    const release = inertOthers(layer);
    changed();
    if (scrollLocks++ === 0) doc.documentElement.classList.add('modal-open');

    // Focus already inside (a panel that became modal while someone was typing in it) stays where it is.
    if (!root.contains(doc.activeElement)) {
      const initial = opts.current.initialFocus ?? 'first';
      focusElement(initial === 'container' ? root : initial === 'first' ? tabbables(root)[0] ?? root : initial.current ?? root);
    }

    const onKeyDown = (e: KeyboardEvent) => {
      if (stack[stack.length - 1] !== id || e.defaultPrevented) return;
      if (e.key === 'Escape') {
        e.preventDefault();
        opts.current.onEscape?.();
      } else {
        trapTab(e, root);
      }
    };
    doc.addEventListener('keydown', onKeyDown);

    return () => {
      doc.removeEventListener('keydown', onKeyDown);
      const at = stack.indexOf(id);
      if (at >= 0) stack.splice(at, 1);
      release();
      if (marked) layer.removeAttribute(MODAL_LAYER);
      changed();
      if (--scrollLocks === 0) doc.documentElement.classList.remove('modal-open');
      if (opts.current.returnFocus?.() === false) return;
      if (!focusElement(opener)) focusElement(opts.current.fallbackFocus?.() ?? null);
    };
  }, [ref, active]);
}

/** True while some modal is open (other layers, e.g. menus, use it to stay out of the way). */
export const modalOpen = (): boolean => stack.length > 0;

/** How many modals are open, followed as they open and close (a panel that becomes modal waits while another is on top). */
export function useModalCount(): number {
  return useSyncExternalStore((watch) => { watchers.add(watch); return () => { watchers.delete(watch); }; }, () => stack.length, () => 0);
}
