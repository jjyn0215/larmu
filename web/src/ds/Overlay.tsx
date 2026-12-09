import { useCallback, useEffect, useId, useLayoutEffect, useRef, useState, type KeyboardEvent, type ReactNode, type RefObject } from 'react';
import { createPortal } from 'react-dom';
import { trapTab } from '../a11y/focus';
import { MODAL_LAYER, useModal } from '../a11y/useModal';
import { useT } from '../i18n/I18nProvider';
import { Icon } from './Icon';
import { compactWidth, leave } from './motion';

/**
 * The one layer engine every picker stands on (web v4 plan 2.2 C3, B2 components.js “popover manager”): from 600 px wide a
 * popover under its button (above when there is no room below), under 600 a bottom sheet with a title and a close button. The
 * choice is made when it opens, by the window's width, not the pointer.
 *
 * - Popover: not modal. Escape closes it and focus goes back to the button; Tab closes it and goes on from the button; a press
 *   outside closes it. With `trap` (the sound list, the calendar) Tab stays inside instead.
 * - Sheet: a modal dialog (U4): the page behind is inert, Tab and Shift+Tab stay inside, Escape, the scrim and the close button
 *   close it and focus goes back to the button.
 * - A new width that would change popover for sheet closes it (focus back on the button).
 * - Leaving plays the exit on a still copy of its last frame (ds/motion.ts `leave`, none when motion is reduced).
 */
export type OverlayMode = 'pop' | 'sheet';

/** Open state of a picker: the mode is fixed when it opens; `close(true)` puts focus back on the button. */
export function useOverlay(anchor: RefObject<HTMLElement | null>) {
  const [open, setOpen] = useState(false);
  const [mode, setMode] = useState<OverlayMode>('pop');
  const show = useCallback(() => {
    setMode(compactWidth() ? 'sheet' : 'pop');
    setOpen(true);
  }, []);
  const close = useCallback((focusBack = true) => {
    setOpen(false);
    if (focusBack) anchor.current?.focus();
  }, [anchor]);
  return { open, mode, show, close };
}

/**
 * Where a picker's layer goes: the layer root at the end of <body> (`#pop-root`, ds.css), made on first use — or, for a button
 * inside a modal (a dialog, a sheet, the v4 editor over the page), a root of its own inside that modal's layer (a11y/useModal
 * marks it while it is modal): the modal makes everything outside it inert, the page's root too, so a list or sheet there
 * could not take a press or focus, and focus would leave the modal.
 */
export function popRoot(doc: Document = document, anchor?: Element | null): HTMLElement {
  const modal = anchor?.closest(`[${MODAL_LAYER}]`);
  if (modal) {
    let inner = modal.querySelector<HTMLElement>(':scope > .pop-root');
    if (!inner) {
      inner = doc.createElement('div');
      inner.className = 'pop-root';
      modal.append(inner);
    }
    return inner;
  }
  let root = doc.getElementById('pop-root');
  if (!root) {
    root = doc.createElement('div');
    root.id = 'pop-root';
    doc.body.append(root);
  }
  return root;
}

export interface OverlayProps {
  open: boolean;
  mode: OverlayMode;
  /** Close request: `focusBack` false when focus should stay where the user moved it (a press outside, Tab on). */
  onClose: (focusBack: boolean) => void;
  /** The button that opened it. */
  anchor: RefObject<HTMLElement | null>;
  /** The sheet's heading (and the popover dialog's name when `dialog`). */
  title: string;
  children: ReactNode;
  /** Buttons under the content (`.pop-foot`), in both modes. */
  foot?: ReactNode;
  /** Keep Tab inside the popover too. */
  trap?: boolean;
  /** Where focus goes when it opens (the list, the search field, the chosen day…); the first control by default. */
  initialFocus?: RefObject<HTMLElement | null>;
  /** The popover is a dialog of its own (the calendar, the sound list): role and name on the popover. */
  dialog?: boolean;
  id?: string;
}

export function Overlay(props: OverlayProps) {
  if (!props.open) return null;
  const root = popRoot(props.anchor.current?.ownerDocument ?? document, props.anchor.current);
  return createPortal(props.mode === 'sheet' ? <Sheet {...props} /> : <Popover {...props} />, root);
}

/** Space kept free at the window's edges, and the least height a popover shortened to fit is allowed before it moves inside. */
const EDGE = 8;
const GAP = 4;
export const MIN_POPOVER = 160;

/**
 * Where a popover goes: under its button when it fits, else above; when neither side holds it, on the side with more room,
 * shortened to it (the list scrolls); when that side is under [MIN_POPOVER] too, pulled inside the window over the button
 * (as tall as the window allows).
 */
export function popoverSpot(anchor: { top: number; bottom: number }, natural: number, windowHeight: number): { top: number; height: number; up: boolean } {
  const below = windowHeight - anchor.bottom - GAP - EDGE;
  const above = anchor.top - GAP - EDGE;
  if (natural <= below) return { top: anchor.bottom + GAP, height: natural, up: false };
  if (natural <= above) return { top: anchor.top - GAP - natural, height: natural, up: true };
  if (Math.max(below, above) >= MIN_POPOVER) {
    const up = above > below;
    const height = up ? above : below;
    return { top: up ? anchor.top - GAP - height : anchor.bottom + GAP, height, up };
  }
  const height = Math.min(natural, windowHeight - 2 * EDGE);
  return { top: Math.min(Math.max(EDGE, anchor.bottom + GAP), windowHeight - EDGE - height), height, up: false };
}

/** The latest close handler, read when an event comes (callers pass a new function each render). */
function useLatest<T>(value: T) {
  const ref = useRef(value);
  ref.current = value;
  return ref;
}

function useCloseOnWidthChange(mode: OverlayMode, onClose: RefObject<(focusBack: boolean) => void>) {
  useEffect(() => {
    const onResize = () => { if ((compactWidth() ? 'sheet' : 'pop') !== mode) onClose.current?.(true); };
    window.addEventListener('resize', onResize);
    return () => window.removeEventListener('resize', onResize);
  }, [mode, onClose]);
}

function Popover({ onClose, anchor, title, children, foot, trap, initialFocus, dialog, id }: OverlayProps) {
  const ref = useRef<HTMLDivElement>(null);
  const [up, setUp] = useState(false);
  const close = useLatest(onClose);
  const first = useLatest(initialFocus);
  useCloseOnWidthChange('pop', close);

  const place = useCallback(() => {
    const p = ref.current;
    const a = anchor.current;
    if (!p || !a) return;
    const win = p.ownerDocument.defaultView ?? window;
    const tr = a.getBoundingClientRect();
    p.style.minWidth = `${Math.max(tr.width, 200)}px`;
    p.style.maxHeight = '';
    const spot = popoverSpot(tr, p.offsetHeight, win.innerHeight);
    setUp(spot.up);
    // Only the list scrolls inside a shortened popover (ds.css: .pop is a column, the search field and the foot stay).
    p.style.maxHeight = spot.height < p.offsetHeight ? `${spot.height}px` : '';
    p.style.top = `${spot.top}px`;
    p.style.left = `${Math.max(EDGE, Math.min(tr.left, win.innerWidth - p.offsetWidth - EDGE))}px`;
  }, [anchor]);
  // Again on every render: a combobox's list grows and shrinks as it filters.
  useLayoutEffect(() => { place(); });
  // Once, when it opens: placed, focus inside, a press outside and scrolling watched.
  useLayoutEffect(() => {
    place();
    (first.current?.current ?? ref.current?.querySelector<HTMLElement>('input, [tabindex="0"], button:not([tabindex="-1"])') ?? ref.current)?.focus();
    const doc = ref.current?.ownerDocument ?? document;
    // A press outside closes it (focus stays where the press put it); the button's own press toggles it.
    const onDown = (e: PointerEvent) => {
      const t = e.target as Node;
      if (ref.current?.contains(t) || anchor.current?.contains(t)) return;
      close.current(false);
    };
    const onScroll = () => place();
    doc.addEventListener('pointerdown', onDown, true);
    doc.addEventListener('scroll', onScroll, true);
    return () => {
      doc.removeEventListener('pointerdown', onDown, true);
      doc.removeEventListener('scroll', onScroll, true);
    };
  }, [anchor, close, first, place]);
  useLayoutEffect(() => {
    const el = ref.current;
    return () => leave(el, el?.parentElement);
  }, []);

  const onKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    if (e.defaultPrevented) return;
    if (e.key === 'Escape') {
      e.preventDefault();
      e.stopPropagation();
      onClose(true);
    } else if (e.key === 'Tab') {
      if (trap) { if (ref.current) trapTab(e, ref.current); return; }
      // Tab goes on from the button: focus it now, the browser's Tab then moves past it.
      anchor.current?.focus();
      onClose(false);
    }
  };
  return (
    <div ref={ref} id={id} className={up ? 'pop up' : 'pop'} onKeyDown={onKeyDown} {...(dialog ? { role: 'dialog', 'aria-label': title } : {})}>
      {children}
      {foot ? <div className="pop-foot">{foot}</div> : null}
    </div>
  );
}

function Sheet({ onClose, anchor, title, children, foot, initialFocus, id }: OverlayProps) {
  const t = useT();
  const layer = useRef<HTMLDivElement>(null);
  const sheet = useRef<HTMLDivElement>(null);
  const titleId = useId();
  useCloseOnWidthChange('sheet', useLatest(onClose));
  // Modal: the rest of the page inert, Tab kept inside, Escape closes, focus back on the opener (a11y/useModal.ts).
  useModal(sheet, true, { onEscape: () => onClose(true), layer, initialFocus: initialFocus ?? 'first', fallbackFocus: () => anchor.current });
  useLayoutEffect(() => {
    const el = layer.current;
    return () => leave(el, el?.parentElement);
  }, []);
  return (
    <div ref={layer} className="sheet-layer">
      <div className="scrim" aria-hidden="true" onClick={() => onClose(true)} />
      <div ref={sheet} id={id} className="bsheet" role="dialog" aria-modal="true" aria-labelledby={titleId}>
        <div className="bs-grip" aria-hidden="true" />
        <div className="bs-h">
          <h2 id={titleId}>{title}</h2>
          <button type="button" className="icon-btn" aria-label={t('common.close')} onClick={() => onClose(true)}><Icon name="close" /></button>
        </div>
        <div className="bs-b">{children}</div>
        {foot ? <div className="pop-foot">{foot}</div> : null}
      </div>
    </div>
  );
}
