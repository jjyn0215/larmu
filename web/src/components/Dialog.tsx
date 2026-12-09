import { useEffect, useId, useLayoutEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { useModal, type InitialFocus } from '../a11y/useModal';
import { leaveGhost } from './exitGhost';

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
  /** The layer's own style (the ring screen in web v4's frame takes the top layer, V6 review). */
  layerStyle?: CSSProperties;
}

/**
 * Modal dialog on the page sky (web.css `.wdialog`): rendered in its own layer at the end of <body>, the rest of the page
 * inert, focus contained, Esc = close unless not dismissible, focus back to the opener (README 접근성). Closing — `open`
 * false or the dialog unmounted by its parent — plays the exit on a still copy of its last frame (leaveGhost), so what it
 * said does not empty out while it fades.
 */
export function Dialog(props: DialogProps) {
  const mounted = props.open;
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
  return createPortal(<DialogLayer {...props} />, host);
}

function DialogLayer({ open, onClose, title, description, children, actions, role = 'dialog', dismissible = true, initialFocus = 'first',
  size = 'md', className, fallbackFocus, layerStyle }: DialogProps) {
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
  // Its host goes with it: the copy lives at the end of <body>.
  useLayoutEffect(() => {
    const el = layer.current;
    return () => leaveGhost(el, el?.ownerDocument.body);
  }, []);
  return (
    // data-v3: old UI — with web v4 on it keeps to the old stylesheets (v4/v4.css), this layer and the copy it leaves alike.
    <div ref={layer} className="dlg-layer" data-state="open" data-v3="" style={layerStyle}>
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
