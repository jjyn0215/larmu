import { useEffect, useId, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { useModal, type InitialFocus } from '../a11y/useModal';
import { Button } from './Button';
import { leave } from './motion';

/**
 * Dialog and alert dialog (web v4 plan 2.2 C6): only for what cannot be undone. In a layer at the end of <body>, the page
 * behind inert, focus kept inside, Escape and the scrim close it (unless `dismissible` is false), focus back to what opened it
 * (a11y/useModal.ts). The dangerous button is last, at the end. Closing plays the exit on a copy of its last frame.
 */
export interface DialogProps {
  open: boolean;
  onClose: () => void;
  title: ReactNode;
  description?: ReactNode;
  children?: ReactNode;
  actions?: ReactNode;
  role?: 'dialog' | 'alertdialog';
  dismissible?: boolean;
  initialFocus?: InitialFocus;
  fallbackFocus?: () => HTMLElement | null;
}

export function Dialog(props: DialogProps) {
  const [host, setHost] = useState<HTMLElement | null>(null);
  useEffect(() => {
    if (!props.open) return;
    const el = document.createElement('div');
    el.className = 'b2-dlg-host';
    document.body.append(el);
    setHost(el);
    return () => { el.remove(); setHost(null); };
  }, [props.open]);
  if (!props.open || !host) return null;
  return createPortal(<Layer {...props} />, host);
}

function Layer({ onClose, title, description, children, actions, role = 'dialog', dismissible = true, initialFocus = 'first', fallbackFocus }: DialogProps) {
  const layer = useRef<HTMLDivElement>(null);
  const panel = useRef<HTMLDivElement>(null);
  const titleId = useId();
  const descId = useId();
  useModal(panel, true, { onEscape: dismissible ? onClose : undefined, initialFocus, fallbackFocus, layer });
  useLayoutEffect(() => {
    const el = layer.current;
    return () => leave(el, el?.ownerDocument.body);
  }, []);
  return (
    <div ref={layer} className="dlg-layer">
      <div className="scrim" aria-hidden="true" onClick={dismissible ? onClose : undefined} />
      <div ref={panel} className="dlg" role={role} aria-modal="true" aria-labelledby={titleId} aria-describedby={description ? descId : undefined} tabIndex={-1}>
        <h2 id={titleId}>{title}</h2>
        {description ? <p id={descId}>{description}</p> : null}
        {children}
        {actions ? <div className="dlg-a">{actions}</div> : null}
      </div>
    </div>
  );
}

/** A confirmation: cancel first, the action last (red when `danger`); the first focus is on cancel. */
export function AlertDialog({ open, title, description, confirmLabel, cancelLabel, danger, onConfirm, onCancel }: {
  open: boolean; title: ReactNode; description?: ReactNode; confirmLabel: string; cancelLabel: string; danger?: boolean; onConfirm: () => void; onCancel: () => void;
}) {
  return (
    <Dialog open={open} onClose={onCancel} role="alertdialog" title={title} description={description}
      actions={<><Button onClick={onCancel}>{cancelLabel}</Button><Button variant={danger ? 'danger' : 'primary'} onClick={onConfirm}>{confirmLabel}</Button></>} />
  );
}
