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

/**
 * Side peek (Notion-style document panel, README “웹 사이드 피크”): non-modal `region` beside the table so the table stays
 * usable, focus to its title on open, Esc or the close button closes, focus back to what opened it. At ≤768px it is a
 * full-screen sheet and behaves as a modal dialog. URL state (`?peek=id`) belongs to the page (useSearchParam).
 */
export function SidePeek({ label, title, meta, onClose, children, footer, focusKey }: SidePeekProps) {
  const t = useT();
  const slot = useContext(PeekSlotContext);
  const narrow = useMediaQuery(NARROW);
  const panel = useRef<HTMLElement>(null);
  const heading = useRef<HTMLHeadingElement>(null);
  const titleId = useId();
  const opener = useRef<HTMLElement | null>(null);
  const focusWithin = useRef(false);

  useModal(panel, narrow, { onEscape: onClose, initialFocus: heading });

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
    if (!narrow) focusElement(heading.current);
  }, [focusKey, narrow]);

  const onKeyDown = (e: KeyboardEvent) => {
    if (e.key === 'Escape' && !narrow && !e.defaultPrevented) {
      e.preventDefault();
      onClose();
    }
  };

  const aside = (
    <aside ref={panel} className="peek glass" data-mode={narrow ? 'sheet' : 'side'} onKeyDown={onKeyDown}
      onFocus={() => { focusWithin.current = true; }} onBlur={(e) => { focusWithin.current = panel.current?.contains(e.relatedTarget as Node | null) ?? false; }}
      {...(narrow ? { role: 'dialog', 'aria-modal': true, 'aria-labelledby': titleId, tabIndex: -1 } : { role: 'region', 'aria-label': label })}>
      <div className="peek-top">
        <span className="muted small">{meta}</span>
        <IconButton icon="close" label={t('web.peekClose')} onClick={onClose} />
      </div>
      <h2 ref={heading} id={titleId} className="peek-title" tabIndex={-1}>{title}</h2>
      <div className="peek-body">{children}</div>
      {footer ? <div className="peek-save">{footer}</div> : null}
    </aside>
  );
  return slot ? createPortal(aside, slot) : aside;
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
