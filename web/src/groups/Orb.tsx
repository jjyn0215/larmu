import type { CSSProperties } from 'react';

/**
 * Group orb colours (design/final js/social.js ORBS, light → mid → deep). The server stores the index 0–5 (D2); a group made
 * before colours existed has none and gets one from its ID (last hex digits mod 6) so every client shows the same orb.
 */
export const ORBS: readonly (readonly [string, string, string])[] = [
  ['#FFE3CF', '#F09A8C', '#5A3F8C'], ['#E2E8FF', '#8FA2F5', '#3A2F86'], ['#DDF7EA', '#7CC9B0', '#2C5C7A'],
  ['#FFF0C4', '#F2A65A', '#7A3E58'], ['#FBE0F0', '#D98BC0', '#4D2E6B'], ['#E6F1FF', '#7FB0E8', '#24456E'],
];

export function orbIndex(color: number | null | undefined, groupId: string): number {
  if (color != null && color >= 0 && color < ORBS.length) return color;
  const hex = groupId.replace(/[^0-9a-f]/gi, '').slice(-4) || '0';
  return parseInt(hex, 16) % ORBS.length;
}

/** Decorative sphere (aria-hidden); the group's name is always written next to it. */
export function Orb({ color, groupId, size = 44, text }: { color?: number | null; groupId: string; size?: number; text?: string }) {
  const [o1, o2, o3] = ORBS[orbIndex(color, groupId)];
  const style = { width: size, height: size, fontSize: Math.round(size * 0.36), '--o1': o1, '--o2': o2, '--o3': o3 } as CSSProperties;
  return <span className="orb" aria-hidden="true" style={style}>{text ?? ''}</span>;
}
