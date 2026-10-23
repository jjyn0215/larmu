import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';

interface Toast {
  id: number;
  message: string;
}

interface ToastValue {
  /** Short confirmation or problem after an action (design web toast; `status` live region, never steals focus). */
  show(message: string): void;
}

const ToastContext = createContext<ToastValue | null>(null);
/** Long enough to read a two-line message at 200% (design toasts stay a few seconds). */
export const TOAST_MS = 6000;

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toast, setToast] = useState<Toast | null>(null);
  const seq = useRef(0);
  const show = useCallback((message: string) => setToast({ id: ++seq.current, message }), []);
  useEffect(() => {
    if (!toast) return;
    const timer = setTimeout(() => setToast((t) => (t?.id === toast.id ? null : t)), TOAST_MS);
    return () => clearTimeout(timer);
  }, [toast]);
  const value = useMemo(() => ({ show }), [show]);
  return (
    <ToastContext.Provider value={value}>
      {children}
      {/* The live region is always present so screen readers announce each new message. */}
      <div className="toast-region" role="status" aria-live="polite">
        {toast ? <div key={toast.id} className="toast web-toast">{toast.message}</div> : null}
      </div>
    </ToastContext.Provider>
  );
}

export function useToast(): ToastValue {
  return useContext(ToastContext) ?? { show: () => {} };
}
