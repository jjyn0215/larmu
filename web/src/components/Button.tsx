import { forwardRef, type ButtonHTMLAttributes, type ReactNode } from 'react';
import { Icon, type IconName } from './Icon';

export type ButtonVariant = 'primary' | 'glass' | 'text' | 'danger' | 'danger-solid';

export interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  size?: 'sm' | 'md' | 'lg';
  block?: boolean;
  icon?: IconName;
}

const cx = (...names: (string | false | null | undefined)[]) => names.filter(Boolean).join(' ');

/** Pill button, 48px tall at least (README 간격: 터치 48). `type="button"` unless a form submit is asked for. */
export const Button = forwardRef<HTMLButtonElement, ButtonProps>(function Button(
  { variant = 'glass', size = 'md', block, icon, className, type = 'button', children, ...rest }, ref,
) {
  return (
    <button ref={ref} type={type} className={cx('btn', `btn-${variant}`, size !== 'md' && `btn-${size}`, block && 'btn-block', className)} {...rest}>
      {icon ? <Icon name={icon} size={size === 'sm' ? 18 : 20} /> : null}
      {children}
    </button>
  );
});

export interface IconButtonProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'aria-label' | 'children'> {
  icon: IconName;
  /** Accessible name (an icon alone has none). */
  label: string;
  children?: ReactNode;
}

/** Round 48px icon button; the name is required because the icon is decorative. */
export const IconButton = forwardRef<HTMLButtonElement, IconButtonProps>(function IconButton(
  { icon, label, className, type = 'button', children, ...rest }, ref,
) {
  return (
    <button ref={ref} type={type} className={cx('icon-btn', className)} aria-label={label} {...rest}>
      <Icon name={icon} />
      {children}
    </button>
  );
});
