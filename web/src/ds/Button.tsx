import type { ButtonHTMLAttributes, ReactNode } from 'react';
import { Icon, type IconName } from './Icon';
import { Tooltip } from './Tooltip';

/**
 * B2 buttons (web v4 plan 2.2 C1): secondary (the default), primary, text and danger; sm (36 px to see, 44 to press, U5) and
 * lg (48). Loading keeps the label, spins an icon, says busy and ignores presses. Icon buttons carry their name as aria-label
 * and show it as a tooltip.
 */
export type ButtonVariant = 'secondary' | 'primary' | 'text' | 'danger' | 'danger-text';

export interface ButtonProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'type'> {
  variant?: ButtonVariant;
  size?: 'sm' | 'lg';
  icon?: IconName;
  loading?: boolean;
  type?: 'button' | 'submit';
  children: ReactNode;
}

export const buttonClass = (variant: ButtonVariant = 'secondary', size?: 'sm' | 'lg', extra?: string) =>
  ['btn', variant === 'secondary' ? null : variant === 'danger-text' ? 'danger text' : variant, size, extra].filter(Boolean).join(' ');

export function Button({ variant, size, icon, loading, type = 'button', className, children, onClick, ...rest }: ButtonProps) {
  return (
    <button {...rest} type={type} className={buttonClass(variant, size, [loading && 'is-loading', className].filter(Boolean).join(' '))}
      aria-busy={loading || undefined} onClick={loading ? (e) => e.preventDefault() : onClick}>
      {loading ? <Icon name="sync" size={18} className="spin-ic" /> : icon ? <Icon name={icon} size={18} /> : null}
      {children}
    </button>
  );
}

export interface IconButtonProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'type' | 'aria-label' | 'children'> {
  icon: IconName;
  /** The accessible name, also shown as the tooltip. */
  label: string;
  /** A toggle's state (aria-pressed). */
  pressed?: boolean;
  /** No tooltip (the name is written next to it). */
  noTip?: boolean;
  size?: number;
}

export function IconButton({ icon, label, pressed, noTip, size = 20, className, ...rest }: IconButtonProps) {
  const button = (
    <button {...rest} type="button" className={className ? `icon-btn ${className}` : 'icon-btn'} aria-label={label} aria-pressed={pressed}>
      <Icon name={icon} size={size} />
    </button>
  );
  return noTip ? button : <Tooltip text={label}>{button}</Tooltip>;
}
