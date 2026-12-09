/*
 * fx `fill`: one key sentence — the first feature's ("같은 시각에 함께 울려요") — fills word by word as it scrolls up the screen:
 * from B2's dim text to its full text colour, both AA on the sky (landing-sky.test.mjs measures --b2-text-3 and --b2-text).
 * Words come from Intl.Segmenter in the page's language (Japanese has no spaces), each an inline span (no layout change). The
 * chapter's title then stays where it is instead of rising, so the sentence is the one text that changes there. Reduced
 * motion: the sentence stays as it is.
 */
import './fill.css';
import type { FxContext } from './fx';

const TARGET = '#features .lp-copy > p';
/** The sentence fills while its top goes from 85 % to 40 % of the window's height. */
const FROM = 0.85, TO = 0.4;

/** The sentence's words and the spaces between them, in order (a word keeps what follows it up to the next word). */
export function words(text: string, lang: string): string[] {
  const Seg = (Intl as unknown as { Segmenter?: new (l: string, o: { granularity: string }) => { segment(t: string): Iterable<{ segment: string; isWordLike?: boolean }> } }).Segmenter;
  const parts = Seg ? Array.from(new Seg(lang, { granularity: 'word' }).segment(text)) : text.split(/(\s+)/).map((segment) => ({ segment, isWordLike: /\S/.test(segment) }));
  const out: string[] = [];
  for (const p of parts) {
    if (p.isWordLike || !out.length) out.push(p.segment);
    else out[out.length - 1] += p.segment;
  }
  return out;
}

/** How many of [n] words are filled when the sentence's top is at [top] in a window [height] tall. */
export function filled(top: number, height: number, n: number): number {
  const k = Math.min(1, Math.max(0, (FROM * height - top) / ((FROM - TO) * height)));
  return Math.round(k * n);
}

export function start(ctx: FxContext): void {
  const p = document.querySelector<HTMLElement>(TARGET);
  if (!p || !ctx.moving) return;
  document.querySelector('#features .lp-rise')?.classList.add('in'); // the title holds still
  const spans = words(p.textContent ?? '', ctx.lang).map((w) => Object.assign(document.createElement('span'), { className: 'fx-w', textContent: w }));
  p.replaceChildren(...spans);
  p.classList.add('fx-fill-on');
  let shown = -1, frame = 0;
  const update = () => {
    frame = 0;
    const n = filled(p.getBoundingClientRect().top, window.innerHeight, spans.length);
    if (n === shown) return;
    shown = n;
    spans.forEach((s, i) => s.classList.toggle('on', i < n));
  };
  const soon = () => { if (!frame) frame = requestAnimationFrame(update); };
  window.addEventListener('scroll', soon, { passive: true });
  window.addEventListener('resize', soon);
  update();
}
