import { useLayoutEffect, useRef, type CSSProperties, type ReactNode } from 'react';
import b2 from '../../../ui-contract/b2-tokens.json';
import { orbIndex } from '../groups/Orb';
import { reducedMotion } from './motion';

/**
 * Who and which group (web v4 plan 2.2 C8). A group's colour is its stored number 0–5 (PRD 4; a group without one takes it from
 * its ID, groups/Orb.tsx orbIndex), named by ui-contract/b2-tokens.json `groups.order` and drawn from the tokens
 * `--b2-group-<name>` and `-hi`: changing a colour (U8 is waiting for the user's look) touches the tokens only. Orbs and rings
 * are not decoration but never alone: the group's name is always written next to them.
 */
export const GROUP_COLORS: readonly string[] = b2.groups.order;

export const groupColor = (color: number | null | undefined, groupId: string) => GROUP_COLORS[orbIndex(color, groupId) % GROUP_COLORS.length];

const orbStyle = (name: string) => ({ '--orb': `var(--b2-group-${name})`, '--orb-hi': `var(--b2-group-${name}-hi)` }) as CSSProperties;

export function Orb({ color, groupId, personal, size }: { color?: number | null; groupId?: string; personal?: boolean; size?: 'sm' | 'big' }) {
  const cls = ['orb', size, personal && 'o-me'].filter(Boolean).join(' ');
  return <i className={cls} aria-hidden="true" style={personal ? undefined : orbStyle(groupColor(color, groupId ?? ''))} />;
}

/** Initials in a circle: the group's colour as its ring, or the accent filled for “me”. */
export function Avatar({ name, color, groupId, me, size }: { name: string; color?: number | null; groupId?: string; me?: boolean; size?: 'sm' | 'lg' }) {
  const initial = Array.from(name.trim())[0] ?? '';
  const cls = ['av', me ? 'me' : groupId !== undefined ? 'g' : null, size].filter(Boolean).join(' ');
  return <span className={cls} aria-hidden="true" style={!me && groupId !== undefined ? orbStyle(groupColor(color, groupId)) : undefined}>{initial}</span>;
}

/** How many of the plan's number are used, as a ring and “n/max” with its label; full turns the ring red. */
export function LimitRing({ used, max, label }: { used: number; max: number; label: string }) {
  const c = 2 * Math.PI * 16;
  const share = max > 0 ? Math.min(1, used / max) : 0;
  return (
    <div className={used >= max ? 'um full' : 'um'} role="img" aria-label={`${label} ${used}/${max}`}>
      <svg width="40" height="40" viewBox="0 0 40 40" aria-hidden="true">
        <circle cx="20" cy="20" r="16" className="um-bg" />
        <circle cx="20" cy="20" r="16" className="um-fg" strokeDasharray={c.toFixed(1)} strokeDashoffset={(c * (1 - share)).toFixed(1)} />
      </svg>
      <span aria-hidden="true"><b className="num">{used}<small>/{max}</small></b><small>{label}</small></span>
    </div>
  );
}

export const Kbd = ({ children }: { children: ReactNode }) => <kbd>{children}</kbd>;

/** A list of 64 px rows with a line between (an `ul`); under 720 px of its own width the end of each row folds under the text. */
export const List = ({ label, children }: { label?: string; children: ReactNode }) => <ul className="li-list" aria-label={label}>{children}</ul>;

/**
 * A row: something at the start (an icon, an avatar), a title and a quieter line, and what is at the end (a value, a picker, a
 * switch). A row that leaves folds its height away (none when motion is reduced).
 */
export function ListItem({ lead, title, sub, end, selected, off }: { lead?: ReactNode; title: ReactNode; sub?: ReactNode; end?: ReactNode; selected?: boolean; off?: boolean }) {
  const ref = useRef<HTMLLIElement>(null);
  useLayoutEffect(() => {
    const el = ref.current;
    return () => foldAway(el);
  }, []);
  return (
    <li ref={ref} className={['li', selected && 'sel', off && 'is-off'].filter(Boolean).join(' ')}>
      {lead ? <span className="li-lead">{lead}</span> : null}
      <span className="li-t"><strong>{title}</strong>{sub ? <small>{sub}</small> : null}</span>
      {end ? <span className="li-r">{end}</span> : null}
    </li>
  );
}

/** A copy of a leaving row that folds its height to nothing where the row was, then goes. */
export function foldAway(el: HTMLElement | null) {
  if (!el || !el.isConnected || typeof el.animate !== 'function' || reducedMotion(el.ownerDocument)) return;
  const parent = el.parentNode;
  const next = el.nextSibling;
  const h = el.offsetHeight;
  const ghost = el.cloneNode(true) as HTMLElement;
  ghost.inert = true;
  ghost.setAttribute('aria-hidden', 'true');
  ghost.style.overflow = 'hidden';
  queueMicrotask(() => {
    if (el.isConnected || !parent?.isConnected) return;
    parent.insertBefore(ghost, next?.parentNode === parent ? next : null);
    const css = getComputedStyle(ghost);
    const ms = parseFloat(css.getPropertyValue('--b2-dur-slow')) || 260;
    const anim = ghost.animate([{ height: `${h}px`, opacity: 1 }, { height: '0px', minHeight: '0px', paddingTop: '0px', paddingBottom: '0px', opacity: 0 }],
      { duration: ms, easing: css.getPropertyValue('--b2-ease-out').trim() || 'ease-out' });
    anim.onfinish = () => ghost.remove();
    anim.oncancel = () => ghost.remove();
  });
}
