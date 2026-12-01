import mark from '../brandMark.json';

/**
 * The dawn bell (public/site/logo.svg), drawn inline so its ink and hands follow the theme — dark ink on the light page, light
 * ink on the dark one, the peach sun in both (theme/web.css --w-logo-*). Shared with the static site's header
 * (scripts/site-pages.mjs). Decorative unless a label is supplied.
 */
export function Logo({ size = 32, label }: { size?: number; label?: string }) {
  return (
    <svg className="logo-mark" viewBox={mark.viewBox} width={size} height={size} focusable="false"
      {...(label ? { role: 'img', 'aria-label': label } : { 'aria-hidden': true })}>
      <path className="lm-ink" d={mark.bells} />
      <path className="lm-legs" d={mark.legs} fill="none" strokeWidth="2.2" strokeLinecap="round" />
      <circle className="lm-ink" cx={mark.face.cx} cy={mark.face.cy} r={mark.face.r} />
      <path className="lm-sun" d={mark.sun} />
      <path className="lm-hands" d={mark.hands} fill="none" strokeWidth="2.1" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}
