import { useId } from 'react';

/**
 * The design's symbol (dawn ring + rising sun, design/final js/core.js LA.logo). It never spells the name: the app name
 * text comes from the `appName` string. Decorative unless `label` is given.
 */
export function Logo({ size = 32, label }: { size?: number; label?: string }) {
  const gradient = useId();
  return (
    <svg className="logo-mark" viewBox="0 0 32 32" width={size} height={size} focusable="false"
      {...(label ? { role: 'img', 'aria-label': label } : { 'aria-hidden': true })}>
      <defs>
        <linearGradient id={gradient} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0" stopColor="#0A1130" />
          <stop offset=".62" stopColor="#463C70" />
          <stop offset="1" stopColor="#583A5E" />
        </linearGradient>
      </defs>
      <rect width="32" height="32" rx="9" fill={`url(#${gradient})`} />
      <circle cx="16" cy="16" r="9.5" fill="none" stroke="#F6F4FF" strokeOpacity=".62" strokeWidth="1.1" />
      <path d="M16 6.5A9.5 9.5 0 0 1 25.5 16" fill="none" stroke="#FFC59A" strokeWidth="1.8" strokeLinecap="round" />
      <circle cx="23" cy="9.5" r="2.4" fill="#FFD3B0" />
    </svg>
  );
}
