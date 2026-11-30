import { useEffect, useId, useLayoutEffect, useRef, useState, type PointerEvent, type ReactNode } from 'react';
import { useHelp, type HelpSection } from '../help/help';
import { useT } from '../i18n/I18nProvider';
import { Icon } from './Icon';

type Open = null | 'hover' | 'focus' | 'pinned';

/** The box a popover inside [el] may use: the viewport, narrowed by every ancestor that clips (a scrolling peek, a table). */
function room(el: Element): { left: number; right: number } {
  let left = 0;
  let right = el.ownerDocument.documentElement.clientWidth;
  for (let p = el.parentElement; p; p = p.parentElement) {
    if (getComputedStyle(p).overflowX === 'visible') continue;
    const r = p.getBoundingClientRect();
    left = Math.max(left, r.left);
    right = Math.min(right, r.right);
  }
  return { left, right };
}

/** Keyboard focus, not a click's (engines without `:focus-visible` count every focus). */
function focusVisible(el: Element): boolean {
  try { return el.matches(':focus-visible'); } catch { return true; }
}

const LEAVE_MS = 200;
const EDGE = 8;

/**
 * “ⓘ” with one sentence about [about] (design/web-v2 문구를 줄이는 위치: a tip is a label or one sentence) and, inside the page
 * frame, “자세히 보기” to the help's [more] section. A 44px button named “… 설명” whose sentence is its description.
 * It shows on hover (and stays while the pointer moves onto it), on keyboard focus, and on a press or tap (which keeps it until
 * pressed again, a press outside or focus leaving). Esc hides it wherever focus is, without moving focus, until the pointer or
 * focus leaves (WCAG 1.4.13); a modal above it keeps its own Esc.
 */
export function InfoTip({ about, children, more }: { about: string; children: ReactNode; more?: HelpSection }) {
  const t = useT();
  const help = useHelp();
  const popId = useId();
  const textId = useId();
  const wrap = useRef<HTMLSpanElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const pop = useRef<HTMLSpanElement>(null);
  const [open, setOpen] = useState<Open>(null);
  const [left, setLeft] = useState(0);
  const [above, setAbove] = useState(false);
  const escaped = useRef(false);
  /** Focus coming back to “ⓘ” from inside the closing tip (Esc on “자세히 보기”): not a new keyboard focus that reopens it. */
  const returning = useRef(false);
  const leave = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);

  const show = (how: Exclude<Open, null>) => {
    clearTimeout(leave.current);
    if (how !== 'pinned' && escaped.current) return;
    setOpen((o) => (o === 'pinned' ? o : how));
  };
  const hide = () => { clearTimeout(leave.current); setOpen(null); };
  useEffect(() => () => clearTimeout(leave.current), []);

  useEffect(() => {
    if (!open) return;
    const doc = wrap.current!.ownerDocument;
    const onKey = (e: KeyboardEvent) => {
      // Behind a modal (the page is inert) the modal's Esc is the one that counts.
      if (e.key !== 'Escape' || wrap.current?.closest('[inert]')) return;
      e.preventDefault();
      e.stopPropagation();
      // Focus inside the tip (“자세히 보기”) would be lost with it: back to “ⓘ” first, without that focus reopening it.
      if (pop.current?.contains(doc.activeElement)) {
        returning.current = true;
        button.current?.focus();
        returning.current = false;
      }
      escaped.current = true;
      hide();
    };
    const onDown = (e: globalThis.PointerEvent) => { if (!wrap.current?.contains(e.target as Node)) hide(); };
    doc.addEventListener('keydown', onKey, true);
    doc.addEventListener('pointerdown', onDown, true);
    return () => { doc.removeEventListener('keydown', onKey, true); doc.removeEventListener('pointerdown', onDown, true); };
  }, [open]);

  // Under the button, centred on it and kept inside the room it has; above it when there is no room below.
  useLayoutEffect(() => {
    if (!open) return;
    const place = () => {
      const w = wrap.current;
      const p = pop.current;
      const b = button.current;
      if (!w || !p || !b) return;
      const box = room(w);
      const br = b.getBoundingClientRect();
      const wr = w.getBoundingClientRect();
      const width = p.offsetWidth;
      const x = Math.min(Math.max(br.left + br.width / 2 - width / 2, box.left + EDGE), box.right - width - EDGE);
      setLeft(Math.round(x - wr.left));
      setAbove(br.bottom + p.offsetHeight + EDGE > w.ownerDocument.documentElement.clientHeight && br.top > p.offsetHeight + EDGE);
    };
    place();
    window.addEventListener('resize', place);
    window.addEventListener('scroll', place, true);
    return () => { window.removeEventListener('resize', place); window.removeEventListener('scroll', place, true); };
  }, [open]);

  const pointer = (e: PointerEvent, entering: boolean) => {
    if (e.pointerType === 'touch') return; // a tap is a press
    if (entering) { show('hover'); return; }
    clearTimeout(leave.current);
    leave.current = setTimeout(() => {
      escaped.current = false;
      setOpen((o) => (o === 'hover' ? null : o));
    }, LEAVE_MS);
  };

  return (
    <span ref={wrap} className="infotip" onPointerEnter={(e) => pointer(e, true)} onPointerLeave={(e) => pointer(e, false)}
      onBlur={(e) => {
        if (wrap.current?.contains(e.relatedTarget as Node | null)) return;
        escaped.current = false;
        if (e.relatedTarget !== null) hide(); else setOpen((o) => (o === 'focus' ? null : o));
      }}>
      <button ref={button} type="button" className="icon-btn infotip-btn" aria-label={t('web.info.a11y', { what: about })}
        aria-expanded={open !== null} aria-controls={popId} aria-describedby={textId}
        // A new keyboard focus is a new trigger: a tip dismissed with Esc earlier shows again.
        onFocus={(e) => { if (!returning.current && focusVisible(e.currentTarget)) { escaped.current = false; show('focus'); } }}
        onClick={() => {
          escaped.current = false;
          if (open === 'pinned') hide(); else { clearTimeout(leave.current); setOpen('pinned'); }
        }}>
        <Icon name="info" size={20} />
      </button>
      <span ref={pop} id={popId} className="infotip-pop" hidden={open === null} data-above={above || undefined} style={{ left }}>
        <span id={textId}>{children}</span>
        {more && help ? (
          <button type="button" className="infotip-more" onClick={() => {
            // Focus back on “ⓘ” first: the help returns it there when it closes (this button goes with the tip).
            const b = button.current;
            b?.focus();
            hide();
            help.open(more, () => b);
          }}>
            {t('web.help.more')}
          </button>
        ) : null}
      </span>
    </span>
  );
}
