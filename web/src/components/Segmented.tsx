import { useRef, type KeyboardEvent } from 'react';

export interface SegmentOption<V extends string> {
  value: V;
  label: string;
}

/**
 * Single-choice segmented control (design `.seg`, README 접근성: 세그먼트 `radiogroup/radio`): one tab stop, ←/→ (and ↑/↓)
 * move and select, Home/End jump. The thumb slides under the checked option.
 */
export function Segmented<V extends string>({ label, options, value, onChange }: { label: string; options: readonly SegmentOption<V>[]; value: V; onChange(v: V): void }) {
  const group = useRef<HTMLDivElement>(null);
  const index = Math.max(0, options.findIndex((o) => o.value === value));
  const select = (i: number) => {
    const next = options[(i + options.length) % options.length];
    onChange(next.value);
    group.current?.querySelectorAll<HTMLElement>('[role="radio"]')[(i + options.length) % options.length]?.focus();
  };
  const onKeyDown = (e: KeyboardEvent) => {
    const rtl = group.current ? getComputedStyle(group.current).direction === 'rtl' : false;
    const step = { ArrowRight: rtl ? -1 : 1, ArrowLeft: rtl ? 1 : -1, ArrowDown: 1, ArrowUp: -1 }[e.key];
    if (step !== undefined) { e.preventDefault(); select(index + step); }
    else if (e.key === 'Home') { e.preventDefault(); select(0); }
    else if (e.key === 'End') { e.preventDefault(); select(options.length - 1); }
  };
  return (
    <div ref={group} className="seg" role="radiogroup" aria-label={label} onKeyDown={onKeyDown}
      style={{ ['--n' as string]: String(options.length), ['--i' as string]: String(index) }}>
      <span className="seg-thumb" aria-hidden="true" />
      {options.map((o) => (
        <button key={o.value} type="button" role="radio" aria-checked={o.value === value} tabIndex={o.value === value ? 0 : -1} onClick={() => onChange(o.value)}>
          {o.label}
        </button>
      ))}
    </div>
  );
}
