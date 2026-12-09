import { useLayoutEffect, useRef, type ReactNode } from 'react';

/**
 * Switch, checkbox and radio (web v4 plan 2.2 C1). The switch is a button with role="switch" for settings that apply at once;
 * checkboxes are several of a kind, radios one of a kind, both native inputs drawn in B2's colours.
 */
export function Switch({ checked, onChange, label, labelledBy, disabled, id }: { checked: boolean; onChange: (on: boolean) => void; label?: string; labelledBy?: string; disabled?: boolean; id?: string }) {
  return (
    <button type="button" id={id} className="switch" role="switch" aria-checked={checked} aria-label={labelledBy ? undefined : label} aria-labelledby={labelledBy}
      disabled={disabled} onClick={() => onChange(!checked)}>
      <i />
    </button>
  );
}

export function Checkbox({ checked, onChange, children, disabled, invalid, indeterminate, name }: { checked: boolean; onChange: (on: boolean) => void; children: ReactNode; disabled?: boolean; invalid?: boolean; indeterminate?: boolean; name?: string }) {
  const ref = useRef<HTMLInputElement>(null);
  // Before the first paint: a mixed state never shows as empty for a frame.
  useLayoutEffect(() => { if (ref.current) ref.current.indeterminate = !!indeterminate; }, [indeterminate]);
  return (
    <label className="chk">
      <input ref={ref} type="checkbox" className="check" name={name} checked={checked} disabled={disabled} aria-invalid={invalid || undefined} onChange={(e) => onChange(e.target.checked)} />
      <span>{children}</span>
    </label>
  );
}

export function Radio({ name, value, checked, onChange, children, disabled }: { name: string; value: string; checked: boolean; onChange: (value: string) => void; children: ReactNode; disabled?: boolean }) {
  return (
    <label className="chk">
      <input type="radio" className="radio" name={name} value={value} checked={checked} disabled={disabled} onChange={() => onChange(value)} />
      <span>{children}</span>
    </label>
  );
}
