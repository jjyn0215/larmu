import { useId, type InputHTMLAttributes, type ReactNode, type TextareaHTMLAttributes } from 'react';
import { Icon } from './Icon';

/**
 * A labelled field (web v4 plan 2.2 C1): the label above in 12 px bold, a help line, an error line under it (one line, an icon
 * and text, read with the field: aria-describedby, aria-invalid). The control comes from `children(ids)`.
 */
export interface FieldIds { id: string; describedBy?: string; invalid: boolean }

export function Field({ label, help, error, id, children }: { label: string; help?: ReactNode; error?: ReactNode; id?: string; children: (ids: FieldIds) => ReactNode }) {
  const auto = useId();
  const fieldId = id ?? `f${auto}`;
  const helpId = help ? `${fieldId}-h` : undefined;
  const errorId = error ? `${fieldId}-e` : undefined;
  return (
    <div className="field">
      <label className="field-l" htmlFor={fieldId}>{label}</label>
      {children({ id: fieldId, describedBy: [errorId, helpId].filter(Boolean).join(' ') || undefined, invalid: !!error })}
      {error ? <p id={errorId} className="field-e"><Icon name="alert" size={16} />{error}</p> : null}
      {help ? <p id={helpId} className="field-h">{help}</p> : null}
    </div>
  );
}

export function Input({ invalid, size, className, ...rest }: Omit<InputHTMLAttributes<HTMLInputElement>, 'size'> & { invalid?: boolean; size?: 'lg' }) {
  return <input {...rest} className={['input', size, className].filter(Boolean).join(' ')} aria-invalid={invalid || undefined} />;
}

export function Textarea({ invalid, className, ...rest }: TextareaHTMLAttributes<HTMLTextAreaElement> & { invalid?: boolean }) {
  return <textarea {...rest} className={className ? `textarea ${className}` : 'textarea'} aria-invalid={invalid || undefined} />;
}

/** Field + Input in one, the common case. */
export function TextField({ label, help, error, id, ...input }: { label: string; help?: ReactNode; error?: ReactNode; id?: string; size?: 'lg' } & Omit<InputHTMLAttributes<HTMLInputElement>, 'id' | 'size'>) {
  return <Field label={label} help={help} error={error} id={id}>{(ids) => <Input {...input} id={ids.id} aria-describedby={ids.describedBy} invalid={ids.invalid} />}</Field>;
}
