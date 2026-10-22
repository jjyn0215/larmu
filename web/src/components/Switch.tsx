import type { ButtonHTMLAttributes } from 'react';

type Named = { label: string; labelledBy?: never } | { label?: never; labelledBy: string };

export type SwitchProps = Named & Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'onChange' | 'role' | 'aria-checked' | 'aria-label' | 'children'> & {
  checked: boolean;
  onChange(next: boolean): void;
  /** Extra description (e.g. why it is disabled). */
  describedBy?: string;
};

/**
 * On/off switch (README 접근성: 스위치 `switch`): a button with role="switch" + aria-checked, 52×32 track in a 56×48
 * target. Enter and Space work as on any button. It must have a name: a label, or the id of visible text.
 */
export function Switch({ checked, onChange, label, labelledBy, describedBy, className, disabled, ...rest }: SwitchProps) {
  return (
    <button {...rest} type="button" role="switch" aria-checked={checked} aria-label={label} aria-labelledby={labelledBy} aria-describedby={describedBy}
      className={className ? `sw ${className}` : 'sw'} disabled={disabled} onClick={() => onChange(!checked)} />
  );
}
