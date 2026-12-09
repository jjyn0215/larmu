import { useCallback, useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import b2 from '../../../ui-contract/b2-tokens.json';
import { useT } from '../i18n/I18nProvider';
import { Icon, type IconName } from './Icon';
import { leave } from './motion';

/**
 * Toasts, bands and banners (web v4 plan 2.2 C6). A toast says what just happened, with one action at most (undo, in the
 * inverse link colour) and a close button; it goes after --dur-toast, not while the pointer or focus is on it (WCAG 2.2.1).
 * Bands are strips over the page that fold open and shut; one shows at a time (the first). Banners: `req` must be dealt with
 * for ringing to work, `aux` is good to know.
 */
export const TOAST_MS = parseInt(b2.motion['dur-toast'], 10);

export interface ToastItem { id: number; message: string; action?: { label: string; run: () => void } }

/** The page's toasts: `show` adds one (a new one replaces what is there), `dismiss` takes one away. */
export function useToasts() {
  const [items, setItems] = useState<ToastItem[]>([]);
  const next = useRef(1);
  const show = useCallback((message: string, action?: ToastItem['action']) => {
    const id = next.current++;
    setItems([{ id, message, action }]);
    return id;
  }, []);
  const dismiss = useCallback((id: number) => setItems((all) => all.filter((x) => x.id !== id)), []);
  return { items, show, dismiss };
}

export function ToastRegion({ items, onDismiss }: { items: readonly ToastItem[]; onDismiss: (id: number) => void }) {
  return (
    <div className="toast-region" role="status" aria-live="polite">
      {items.map((x) => <Toast key={x.id} item={x} onDismiss={() => onDismiss(x.id)} />)}
    </div>
  );
}

function Toast({ item, onDismiss }: { item: ToastItem; onDismiss: () => void }) {
  const t = useT();
  const ref = useRef<HTMLDivElement>(null);
  // Held while the pointer is on it or focus is in it; the time starts again only when neither is.
  const [pointer, setPointer] = useState(false);
  const [focus, setFocus] = useState(false);
  const held = pointer || focus;
  useEffect(() => {
    if (held) return;
    const timer = window.setTimeout(onDismiss, TOAST_MS);
    return () => window.clearTimeout(timer);
  }, [held, onDismiss]);
  useLayoutEffect(() => {
    const el = ref.current;
    return () => leave(el, el?.parentNode);
  }, []);
  return (
    <div ref={ref} className="toast" onPointerEnter={() => setPointer(true)} onPointerLeave={() => setPointer(false)}
      onFocus={() => setFocus(true)} onBlur={(e) => { if (!e.currentTarget.contains(e.relatedTarget)) setFocus(false); }}>
      <span>{item.message}</span>
      {item.action ? <button type="button" className="toast-act" onClick={() => { item.action!.run(); onDismiss(); }}>{item.action.label}</button> : null}
      <button type="button" className="toast-x" aria-label={t('common.close')} onClick={onDismiss}><Icon name="close" size={16} /></button>
    </div>
  );
}

export interface BandItem { id: string; tone: 'req' | 'aux'; icon: IconName; text: ReactNode; action?: ReactNode; urgent?: boolean }

/** The strips over the page: one at a time, the first; it folds open when it comes and shut when it goes. */
export function Bands({ items }: { items: readonly BandItem[] }) {
  const shown = items[0] ?? null;
  const [kept, setKept] = useState<BandItem | null>(shown);
  useEffect(() => { if (shown) setKept(shown); }, [shown]);
  return (
    <div className="bands">
      {kept ? (
        <div className="band-wrap" data-open={shown ? 'true' : 'false'} onTransitionEnd={() => { if (!shown) setKept(null); }}>
          <div className="band-in">
            <Banner tone={kept.tone} icon={kept.icon} action={kept.action} role={kept.urgent ? 'alert' : 'status'}>{kept.text}</Banner>
          </div>
        </div>
      ) : null}
    </div>
  );
}

export function Banner({ tone, icon, action, role, children }: { tone: 'req' | 'aux'; icon: IconName; action?: ReactNode; role?: 'status' | 'alert'; children: ReactNode }) {
  return (
    <div className={`banner ${tone}`} role={role}>
      <Icon name={icon} size={20} />
      <p>{children}</p>
      {action}
    </div>
  );
}
