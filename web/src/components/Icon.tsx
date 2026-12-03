/**
 * Line icons drawn for the design (design/final js/core.js, 24 grid, stroke 1.7). No third-party icon set or marks.
 * Always decorative: the control around an icon carries the accessible name.
 */
const PATHS = {
  plus: ['M12 5v14M5 12h14'],
  close: ['M6 6l12 12M18 6L6 18'],
  menu: ['M4 7h16M4 12h16M4 17h16'],
  sidebar: ['M4 5h16v14H4z', 'M9.5 5v14'],
  back: ['M20 12H5', 'M11 6l-6 6 6 6'],
  chev: ['M9 5l7 7-7 7'],
  chevDown: ['M6 9l6 6 6-6'],
  check: ['M5 12.5l4.5 4.5L19 7'],
  minus: ['M5 12h14'],
  sun: ['M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8z', 'M12 2.5v2M12 19.5v2M4.6 4.6L6 6M18 18l1.4 1.4M2.5 12h2M19.5 12h2M4.6 19.4L6 18M18 6l1.4-1.4'],
  moon: ['M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z'],
  sunrise: ['M3 19h18', 'M6 19a6 6 0 0 1 12 0', 'M12 4.5v4M4.9 10.9l1.4 1.4M19.1 10.9l-1.4 1.4'],
  users: ['M9 11a3.5 3.5 0 1 0 0-7a3.5 3.5 0 0 0 0 7z', 'M2.5 20a6.5 6.5 0 0 1 13 0', 'M16 4.3a3.5 3.5 0 0 1 0 6.4', 'M18 14.3a6.5 6.5 0 0 1 3.5 5.7'],
  history: ['M12 7.5V12l3 2', 'M3.6 12a8.4 8.4 0 1 0 2.5-6', 'M3 4v4.2h4.2'],
  shield: ['M12 3l7 3v5.5c0 4.3-3 7.8-7 9.5-4-1.7-7-5.2-7-9.5V6z', 'M9 12l2 2 4-4'],
  bell: ['M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15z', 'M10 20.5a2 2 0 0 0 4 0'],
  bellOff: ['M3 3l18 18', 'M8.2 5.6A6 6 0 0 1 18 11v4.2', 'M6 11v5l-1.5 2H16', 'M10 20.5a2 2 0 0 0 4 0'],
  snooze: ['M4.5 5h5l-5 6h5', 'M12.5 11h7l-7 8h7'],
  phone: ['M8 2.5h8a1.5 1.5 0 0 1 1.5 1.5v16a1.5 1.5 0 0 1-1.5 1.5H8A1.5 1.5 0 0 1 6.5 20V4A1.5 1.5 0 0 1 8 2.5z', 'M11 18.5h2'],
  tablet: ['M5.5 3h13A1.5 1.5 0 0 1 20 4.5v15a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 19.5v-15A1.5 1.5 0 0 1 5.5 3z', 'M11 18h2'],
  globe: ['M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z', 'M3 12h18', 'M12 3c2.5 2.6 3.8 5.6 3.8 9s-1.3 6.4-3.8 9c-2.5-2.6-3.8-5.6-3.8-9S9.5 5.6 12 3z'],
  lock: ['M6 11h12v9.5H6z', 'M8.5 11V8a3.5 3.5 0 0 1 7 0v3'],
  info: ['M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z', 'M12 11v5.5M12 7.8v.2'],
  alert: ['M12 3.8L21.2 20H2.8z', 'M12 10v4.5M12 17.2v.2'],
  trash: ['M4 7h16M10 11v6M14 11v6', 'M6 7l1 13h10l1-13', 'M9 7V4h6v3'],
  link: ['M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1', 'M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1'],
  wifiOff: ['M3 3l18 18', 'M8.5 16.5a5 5 0 0 1 7 0', 'M5 12.6a10 10 0 0 1 4.2-2.4M19 12.6a10 10 0 0 0-3-2', 'M12 20h.01'],
  sync: ['M4 12a8 8 0 0 1 13.7-5.6L20 9', 'M20 4v5h-5', 'M20 12a8 8 0 0 1-13.7 5.6L4 15', 'M4 20v-5h5'],
  volume: ['M4 9.5h3.5L12 5.5v13l-4.5-4H4z', 'M16 9a4 4 0 0 1 0 6', 'M18.5 6.5a7.5 7.5 0 0 1 0 11'],
  battery: ['M3 8h15v8H3z', 'M21 11v2', 'M6 11v2'],
  full: ['M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5'],
  edit: ['M4 20h4L19 9l-4-4L4 16z', 'M13.5 6.5l4 4'],
  power: ['M12 3.5v8', 'M7.2 6.3a7.5 7.5 0 1 0 9.6 0'],
  user: ['M12 12a4 4 0 1 0 0-8a4 4 0 0 0 0 8z', 'M4 21a8 8 0 0 1 16 0'],
  logout: ['M15 4h4v16h-4', 'M10 8l-4 4 4 4', 'M6 12h10'],
  clock: ['M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z', 'M12 7v5l3 2'],
  alarm: ['M12 21a8 8 0 1 0 0-16a8 8 0 0 0 0 16z', 'M12 9v4l2.5 1.5', 'M4 5l2.5-2M20 5l-2.5-2'],
  send: ['M4 12l16-8-6 16-2.5-6.5z', 'M11.5 13.5L20 4'],
  signal: ['M4 20h2v-3H4zM9 20h2v-7H9zM14 20h2V9h-2zM19 20h2V4h-2z'],
  wifi: ['M2 9a15 15 0 0 1 20 0', 'M5 12.6a10 10 0 0 1 14 0', 'M8.5 16.2a5 5 0 0 1 7 0', 'M12 20h.01'],
  keyboard: ['M3 6.5h18v11H3z', 'M6.5 10h.01M10 10h.01M14 10h.01M17.5 10h.01M8 14h8'],
  dialMode: ['M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z', 'M12 12l4-4', 'M12 5.5v1M18.5 12h-1M12 18.5v-1M5.5 12h1'],
  download: ['M12 4v11', 'M7 10.5l5 5 5-5', 'M5 20h14'],
  eye: ['M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z', 'M12 9.2a2.8 2.8 0 1 0 0 5.6a2.8 2.8 0 0 0 0-5.6z'],
  crown: ['M4 18h16', 'M4 15l1.5-8 4.5 4 2-6 2 6 4.5-4L20 15z'],
  archive: ['M3.5 5h17v4h-17z', 'M5 9v10h14V9', 'M10 13h4'],
  swap: ['M7 7h12l-3-3', 'M17 17H5l3 3'],
  calendar: ['M4 6h16v14H4z', 'M4 10h16', 'M8 3.5v4M16 3.5v4'],
  table: ['M4 5h16v14H4z', 'M4 10h16M4 14.5h16M10 5v14'],
  peek: ['M4 5h16v14H4z', 'M13 5v14'],
  undo: ['M9 7L5 11l4 4', 'M5 11h9a5 5 0 0 1 0 10h-2'],
  merge: ['M6 4v5a5 5 0 0 0 5 5h7', 'M15 11l3 3-3 3', 'M6 20v-4'],
  tz: ['M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z', 'M3.5 9h17M3.5 15h17', 'M12 3c-2.5 3-2.5 15 0 18'],
  sparkle: ['M12 3v4M12 17v4M3 12h4M17 12h4', 'M12 8.5l1.2 2.3 2.3 1.2-2.3 1.2L12 15.5l-1.2-2.3L8.5 12l2.3-1.2z'],
} as const satisfies Record<string, readonly string[]>;

export type IconName = keyof typeof PATHS;

export function Icon({ name, size = 24, className }: { name: IconName; size?: number; className?: string }) {
  return (
    <svg className={className ? `ic ${className}` : 'ic'} viewBox="0 0 24 24" width={size} height={size} fill="none" stroke="currentColor"
      strokeWidth={1.7} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false" data-icon={name}>
      {PATHS[name].map((d) => <path key={d} d={d} />)}
    </svg>
  );
}
