import { createContext, useContext, useEffect, useId, useLayoutEffect, useRef, type KeyboardEvent, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { focusElement } from '../a11y/focus';
import { useModal } from '../a11y/useModal';
import { useT } from '../i18n/I18nProvider';
import { NARROW, useMediaQuery } from '../platform/media';
import { IconButton } from './Button';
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
}

/** How the peek sits: a column beside the table (≥1100px), a modal drawer from the end edge (769–1099px), a full sheet (≤768px). */
export type PeekMode = 'side' | 'drawer' | 'sheet';

/**
 * Below this the peek no longer fits beside the table: with the 236px nav, a 420px panel would cover most of the
 * content (WCAG 2.2 2.4.11 — focus must not hide under it), so it becomes modal.
 */
export const PEEK_MODAL = '(max-width: 1099px)';

/**
 * Side peek (Notion-style document panel, README “웹 사이드 피크”): on wide screens a non-modal `region` beside the table
 * so the table stays usable, focus to its title on open, Esc or the close button closes, focus back to what opened it.
 * Where it cannot sit beside the table it is a modal dialog (drawer, or full sheet at ≤768px): the page behind is inert,
 * Tab stays inside, Esc / scrim / close button close it. URL state (`?peek=id`) belongs to the page (useSearchParam).
 */
export function SidePeek({ label, title, meta, onClose, children, footer, focusKey }: SidePeekProps) {
  const t = useT();
  const slot = useContext(PeekSlotContext);
  const narrow = useMediaQuery(NARROW);
  const covering = useMediaQuery(PEEK_MODAL);
  const mode: PeekMode = narrow ? 'sheet' : covering ? 'drawer' : 'side';
  const modal = mode !== 'side';
  const layer = useRef<HTMLDivElement>(null);
  const panel = useRef<HTMLElement>(null);
  const heading = useRef<HTMLHeadingElement>(null);
  const titleId = useId();
  const opener = useRef<HTMLElement | null>(null);
  const focusWithin = useRef(false);

  useModal(panel, modal, { onEscape: onClose, initialFocus: heading, layer });

  useLayoutEffect(() => {
    const active = document.activeElement;
    if (opener.current === null && active instanceof HTMLElement && active !== document.body) opener.current = active;
    return () => {
      // Only give focus back if it was in the panel (or fell to <body> with it); never pull it from where the user moved.
      const now = document.activeElement;
      if (focusWithin.current || now === null || now === document.body || (panel.current?.contains(now) ?? false)) focusElement(opener.current);
    };
  }, []);

  useEffect(() => {
    if (!modal) focusElement(heading.current);
  }, [focusKey, modal]);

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

/** Property row of the peek: icon + name on the start side, value (text or control) on the end side. */
export function PeekProp({ icon, label, children, labelId }: { icon: IconName; label: ReactNode; children: ReactNode; labelId?: string }) {
  return (
    <div className="prop">
      <span className="pk" id={labelId}><Icon name={icon} size={18} />{label}</span>
      <div className="pv">{children}</div>
    </div>
  );
}
