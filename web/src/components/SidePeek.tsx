import { createContext, useContext, useEffect, useId, useLayoutEffect, useRef, type KeyboardEvent, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { focusElement } from '../a11y/focus';
import { useModal } from '../a11y/useModal';
import { useT } from '../i18n/I18nProvider';
import { useMediaQuery } from '../platform/media';
import { useWidthAtLeast } from '../platform/useWidth';
import { IconButton } from './Button';
import { leaveGhost } from './exitGhost';
import { Icon, type IconName } from './Icon';

/** Where the shell wants peeks: next to <main>, outside it (AppShell provides it). Without one the peek renders in place. */
export const PeekSlotContext = createContext<HTMLElement | null>(null);

export interface SidePeekProps {
  /** Accessible name of the panel (e.g. web.peekA11y). */
  label: string;
  title: ReactNode;
  /** Small line above the title (group · rev). */
  meta?: ReactNode;
  onClose(): void;
  children: ReactNode;
  /** Sticky bottom bar (save · hint), shown only while there is something to save. */
  footer?: ReactNode;
  /** Changing it (another row opened in the same peek) moves focus back to the title. */
  focusKey?: string;
  /**
   * Where focus goes when the peek closes and what opened it is gone (a table row that became a list row as the panel
   * narrowed): the page knows its rows. Nothing: focus stays where the browser leaves it.
   */
  returnFallback?: () => HTMLElement | null;
}

/**
 * How the peek sits (design/web-v2 관리 레이아웃): a 400px column beside the content when the page body (the side nav
 * aside) is at least [PEEK_SIDE_MIN] wide — the content keeps 540px or more — a modal drawer from the end edge (at most 480px)
 * below that, and a full-height sheet up to 599px.
 */
export type PeekMode = 'side' | 'drawer' | 'sheet';

/** Up to this the peek is a full-height editing sheet. */
export const PEEK_SHEET = '(max-width: 599px)';
/** Page body width (beside the side nav) from which the peek sits beside the content. */
export const PEEK_SIDE_MIN = 980;
/**
 * Where the body cannot be measured (no ResizeObserver): modal below this viewport width, the nearest the media query can
 * say (1280px less the wide 224px nav leaves 1056px; 1200px with it, 976px).
 */
export const PEEK_MODAL = '(max-width: 1279px)';

/** The mode for a [sheet]-width screen and whether the body [sideFits] the peek beside it (null: unmeasured, then [modalFallback]). */
export function peekMode(sheet: boolean, sideFits: boolean | null, modalFallback: boolean): PeekMode {
  if (sheet) return 'sheet';
  return (sideFits ?? !modalFallback) ? 'side' : 'drawer';
}

/**
 * Side peek (Notion-style document panel, README “웹 사이드 피크”): on wide screens a non-modal `region` beside the table
 * so the table stays usable, focus to its title on open, Esc or the close button closes, focus back to what opened it.
 * Where it cannot sit beside the table it is a modal dialog (drawer, or full sheet up to 599px): the page behind is inert,
 * Tab stays inside, Esc / scrim / close button close it. URL state (`?peek=id`) belongs to the page (useSearchParam).
 *
 * A change of mode (the window resized, the nav folded) is not a close: focus stays where it is — in the field being edited —
 * and only moves into the panel when it becomes modal with focus outside. Focus goes back only when the peek really closes:
 * to what opened it, or where the page says if that is gone ([returnFallback]).
 */
export function SidePeek({ label, title, meta, onClose, children, footer, focusKey, returnFallback }: SidePeekProps) {
  const t = useT();
  const slot = useContext(PeekSlotContext);
  const sheet = useMediaQuery(PEEK_SHEET);
  const covering = useMediaQuery(PEEK_MODAL);
  // The slot sits in the page body (AppShell .web-body), whose width does not change with the peek beside it.
  const sideFits = useWidthAtLeast(slot?.parentElement, PEEK_SIDE_MIN);
  const mode = peekMode(sheet, sideFits, covering);
  const modal = mode !== 'side';
  const layer = useRef<HTMLDivElement>(null);
  const panel = useRef<HTMLElement>(null);
  const heading = useRef<HTMLHeadingElement>(null);
  const titleId = useId();
  const opener = useRef<HTMLElement | null>(null);
  const focusWithin = useRef(false);

  const fallback = useRef(returnFallback);
  fallback.current = returnFallback;

  // Modal only while it covers the page; it never gives focus back itself (a change of mode is not a close, see below).
  useModal(panel, modal, { onEscape: onClose, initialFocus: heading, layer, returnFocus: () => false });

  useLayoutEffect(() => {
    const active = document.activeElement;
    if (opener.current === null && active instanceof HTMLElement && active !== document.body) opener.current = active;
    // Closed: it leaves as it came (web polish 2026-12-03) — the column slides out, the drawer and the sheet go back to their edge.
    const el = layer.current;
    return () => leaveGhost(el);
  }, []);

  useEffect(() => () => {
    // Closed. Declared after useModal, so its clean-up has already let go of the page (the opener is no longer inert). Only if
    // focus was in the panel or fell to <body> with it — never pull it from where the user moved.
    const now = document.activeElement;
    if (!focusWithin.current && now !== null && now !== document.body) return;
    if (!focusElement(opener.current)) focusElement(fallback.current?.() ?? null);
  }, []);

  useEffect(() => {
    focusElement(heading.current); // opened, or another row in the same peek — not a change of mode
  }, [focusKey]);

  // React events from portals opened inside the peek (a confirm dialog, W2's 409 comparison) bubble here through the
  // component tree even though their DOM is elsewhere: only events from the panel's own DOM count.
  const inPanel = (target: EventTarget | null) => target instanceof Node && (panel.current?.contains(target) ?? false);

  const onKeyDown = (e: KeyboardEvent) => {
    if (e.key === 'Escape' && !modal && !e.defaultPrevented && inPanel(e.target)) {
      e.preventDefault();
      onClose();
    }
  };

  const content = (
    <div ref={layer} className="peek-layer" data-mode={mode}>
      {modal ? <div className="scrim" aria-hidden="true" onClick={onClose} /> : null}
      <aside ref={panel} className="peek glass" data-mode={mode} onKeyDown={onKeyDown}
        onFocus={(e) => { if (inPanel(e.target)) focusWithin.current = true; }}
        onBlur={(e) => { if (inPanel(e.target)) focusWithin.current = inPanel(e.relatedTarget); }}
        {...(modal ? { role: 'dialog', 'aria-modal': true, 'aria-labelledby': titleId, tabIndex: -1 } : { role: 'region', 'aria-label': label })}>
        <div className="peek-top">
          <span className="muted small">{meta}</span>
          <IconButton icon="close" label={t('web.peekClose')} onClick={onClose} />
        </div>
        <h2 ref={heading} id={titleId} className="peek-title" tabIndex={-1}>{title}</h2>
        <div className="peek-body">{children}</div>
        {footer ? <div className="peek-save">{footer}</div> : null}
      </aside>
    </div>
  );
  return slot ? createPortal(content, slot) : content;
}

/**
 * Property row of the peek: icon + name on the start side, value (text or control) on the end side — or, [stack]ed, the name
 * above a value that needs the whole width (the seven day buttons on one line, web v2 step 3).
 */
export function PeekProp({ icon, label, children, labelId, stack }: { icon: IconName; label: ReactNode; children: ReactNode; labelId?: string; stack?: boolean }) {
  return (
    <div className={stack ? 'prop prop-stack' : 'prop'}>
      <span className="pk" id={labelId}><Icon name={icon} size={18} />{label}</span>
      <div className="pv">{children}</div>
    </div>
  );
}
