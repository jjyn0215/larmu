import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Button } from '../components/Button';

/** One button on a toast (실행 취소): pressing it runs [run] and closes the toast. */
export interface ToastAction {
  label: string;
  run(): void;
  /**
   * The account the action belongs to (실행 취소 of a delete, Codex H1): the toast goes as soon as another account — or none — is
   * signed in here (`keepOwner`). That the press acts in no other account is the server's check: its requests name the account.
   */
  owner?: string;
}

interface Toast {
  id: number;
  message: string;
  action?: ToastAction;
}

interface ToastValue {
  /**
   * Short confirmation or problem after an action (design web toast; `status` live region, never steals focus). With an
   * [action] (실행 취소) it stays longer and the button is reachable by Tab.
   */
  show(message: string, action?: ToastAction): void;
  /** The account signed in now ([current], null when none): a toast whose action belongs to another one goes. */
  keepOwner(current: string | null): void;
}

const ToastContext = createContext<ToastValue | null>(null);
/** Long enough to read a two-line message at 200% (design toasts stay a few seconds). */
export const TOAST_MS = 6000;
/** A toast with a button: time to reach it (the app's snackbar with an action stays about this long). */
export const TOAST_ACTION_MS = 10_000;

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toast, setToast] = useState<Toast | null>(null);
  const seq = useRef(0);
  const show = useCallback((message: string, action?: ToastAction) => setToast({ id: ++seq.current, message, action }), []);
  /** Kept while the pointer or focus is on it (WCAG 2.2.1: an action is not taken away mid-reach). */
  const [held, setHeld] = useState(false);
  useEffect(() => {
    if (!toast || held) return;
    const timer = setTimeout(() => setToast((t) => (t?.id === toast.id ? null : t)), toast.action ? TOAST_ACTION_MS : TOAST_MS);
    return () => clearTimeout(timer);
  }, [toast, held]);
  const keepOwner = useCallback((current: string | null) => {
    setToast((t) => (t?.action?.owner !== undefined && t.action.owner !== current ? null : t));
  }, []);
  // A toast taken away under the pointer or focus does not hold the next one.
  useEffect(() => { if (!toast) setHeld(false); }, [toast]);
  const value = useMemo(() => ({ show, keepOwner }), [show, keepOwner]);
  return (
    <ToastContext.Provider value={value}>
      {children}
      {/* The live region is always present so screen readers announce each new message. */}
      <div className="toast-region" role="status" aria-live="polite">
        {toast ? (
          <div key={toast.id} className="toast web-toast" onPointerEnter={() => setHeld(true)} onPointerLeave={() => setHeld(false)}
            onFocus={() => setHeld(true)} onBlur={() => setHeld(false)}>
            <span className="grow">{toast.message}</span>
            {toast.action ? (
              <Button size="sm" variant="text" onClick={() => { const a = toast.action; setHeld(false); setToast(null); a?.run(); }}>{toast.action.label}</Button>
            ) : null}
          </div>
        ) : null}
      </div>
    </ToastContext.Provider>
  );
}

const NO_TOASTS: ToastValue = { show: () => {}, keepOwner: () => {} };

export function useToast(): ToastValue {
  return useContext(ToastContext) ?? NO_TOASTS;
}
