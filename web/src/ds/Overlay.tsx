import { useCallback, useEffect, useId, useLayoutEffect, useRef, useState, type KeyboardEvent, type ReactNode, type RefObject } from 'react';
import { createPortal } from 'react-dom';
import { trapTab } from '../a11y/focus';
import { useModal } from '../a11y/useModal';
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

/** The layer root at the end of <body> (`#pop-root`, ds.css), made on first use. */
export function popRoot(doc: Document = document): HTMLElement {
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
  const root = popRoot(props.anchor.current?.ownerDocument ?? document);
  return createPortal(props.mode === 'sheet' ? <Sheet {...props} /> : <Popover {...props} />, root);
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

  // Under the button (above it when there is no room below and more above), its start edge kept inside the window.
  const place = useCallback(() => {
    const p = ref.current;
    const a = anchor.current;
    if (!p || !a) return;
    const win = p.ownerDocument.defaultView ?? window;
    const tr = a.getBoundingClientRect();
    p.style.minWidth = `${Math.max(tr.width, 200)}px`;
    const h = p.offsetHeight;
    const below = win.innerHeight - tr.bottom;
    const flip = below < h + 16 && tr.top > below;
    setUp(flip);
    p.style.top = `${flip ? tr.top - h - 4 : tr.bottom + 4}px`;
    p.style.left = `${Math.max(8, Math.min(tr.left, win.innerWidth - p.offsetWidth - 8))}px`;
  }, [anchor]);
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
    return () => leave(el, el?.ownerDocument.getElementById('pop-root'));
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
    return () => leave(el, el?.ownerDocument.getElementById('pop-root'));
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
