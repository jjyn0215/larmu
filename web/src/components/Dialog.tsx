import { useEffect, useId, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { useModal, type InitialFocus } from '../a11y/useModal';
import { usePresence } from '../a11y/usePresence';

/** Close animation length (README 모션 스펙: 대화상자 닫기 150ms). */
export const DIALOG_EXIT_MS = 120; // theme/web.css --w-dur-out: the closing animation's length

export interface DialogProps {
  open: boolean;
  /** Esc and a click on the scrim, when `dismissible`. Buttons inside call their own handlers. */
  onClose?: () => void;
  title: ReactNode;
  /** Main explanatory text, read with the title (aria-describedby). */
  description?: ReactNode;
  children?: ReactNode;
  /** Buttons row, end-aligned. */
  actions?: ReactNode;
  /** `alertdialog` for confirmations and interruptions (owner transfer, conflict, ringing), `dialog` otherwise. */
  role?: 'dialog' | 'alertdialog';
  /** False: Esc and the scrim do nothing (the ringing dialog: only its buttons end it, W9). */
  dismissible?: boolean;
  /** First focus: first control (default), the title (ringing dialog), or a given element. */
  initialFocus?: InitialFocus | 'title';
  size?: 'md' | 'lg';
  className?: string;
  /** Focus target after closing if the opener has disappeared (e.g. a row that was deleted). */
  fallbackFocus?: () => HTMLElement | null;
}

/**
 * Modal dialog on the page sky (web.css `.wdialog`): rendered in its own layer at the end of <body>, the rest of the page
 * inert, focus contained, Esc = close unless not dismissible, focus back to the opener (README 접근성).
 */
export function Dialog(props: DialogProps) {
  const { mounted, closing } = usePresence(props.open, DIALOG_EXIT_MS);
  const [host, setHost] = useState<HTMLElement | null>(null);
  useEffect(() => {
    if (!mounted) return;
    const el = document.createElement('div');
    el.className = 'dlg-host';
    document.body.append(el);
    setHost(el);
    return () => {
      el.remove();
      setHost(null);
    };
  }, [mounted]);
  if (!mounted || !host) return null;
  return createPortal(<DialogLayer {...props} closing={closing} />, host);
}

function DialogLayer({ open, onClose, title, description, children, actions, role = 'dialog', dismissible = true, initialFocus = 'first',
  size = 'md', className, fallbackFocus, closing }: DialogProps & { closing: boolean }) {
  const layer = useRef<HTMLDivElement>(null);
  const panel = useRef<HTMLDivElement>(null);
  const heading = useRef<HTMLHeadingElement>(null);
  const titleId = useId();
  const descId = useId();
  useModal(panel, open, {
    onEscape: dismissible ? onClose : undefined,
    initialFocus: initialFocus === 'title' ? heading : initialFocus,
    fallbackFocus,
    layer,
  });
  return (
    <div ref={layer} className="dlg-layer" data-state={closing ? 'closing' : 'open'} {...(closing ? { inert: true } : {})}>
      <div className="scrim" aria-hidden="true" onClick={dismissible ? onClose : undefined} />
      <div ref={panel} role={role} aria-modal="true" aria-labelledby={titleId} aria-describedby={description ? descId : undefined} tabIndex={-1}
        className={['wdialog', 'glass', size === 'lg' && 'wdialog-lg', className].filter(Boolean).join(' ')}>
        <h2 ref={heading} id={titleId} className="wdialog-title" tabIndex={-1}>{title}</h2>
        {description ? <div id={descId} className="wdialog-desc">{description}</div> : null}
        {children}
        {actions ? <div className="dl-acts">{actions}</div> : null}
      </div>
    </div>
  );
}
