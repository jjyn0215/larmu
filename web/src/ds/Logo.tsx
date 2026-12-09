import mark from '../brandMark.json';

/** The dawn bell in B2's ink (ds.css `.logo`): the theme's text colour, the peach sun, hands in the sky's colour. */
export function Logo({ size = 28, label }: { size?: number; label?: string }) {
  return (
    <svg className="logo" viewBox={mark.viewBox} width={size} height={size} focusable="false"
      {...(label ? { role: 'img', 'aria-label': label } : { 'aria-hidden': true })}>
      <path className="lm-ink" d={mark.bells} />
      <path className="lm-legs" d={mark.legs} fill="none" strokeWidth="2.2" strokeLinecap="round" />
      <circle className="lm-ink" cx={mark.face.cx} cy={mark.face.cy} r={mark.face.r} />
      <path className="lm-sun" d={mark.sun} />
      <path className="lm-hands" d={mark.hands} fill="none" strokeWidth="2.1" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}
