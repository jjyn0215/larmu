/*
 * fx `lines`: the hero's title rises line by line from behind its own baseline (a mask per line), once, at the start. The lines
 * are where the browser broke them — measured character by character before anything changes, so Korean keep-all, Japanese
 * phrase breaks and balanced wrapping stay as they are — then each line is its own block (same text, same breaks: no layout
 * shift) for the rise, and the title gets its own text back afterwards (it wraps again with the window). Inline parts (the
 * `grad` effect's word) are kept. Reduced motion: nothing happens.
 */
import './lines.css';
import type { FxContext } from './fx';

const STAGGER = 90;
const DURATION = 700;

/** The title's lines as [start, end) character offsets over its text, by the top of each character's box. */
export function lineBreaks(tops: number[]): [number, number][] {
  const lines: [number, number][] = [];
  let start = 0;
  for (let i = 1; i <= tops.length; i++) {
    if (i === tops.length || tops[i] > tops[i - 1] + 2) { lines.push([start, i]); start = i; }
  }
  return lines.filter(([a, b]) => b > a);
}

/** Every text node under [el] with the offset of its first character in the element's text. */
function textNodes(el: HTMLElement): { node: Text; at: number }[] {
  const out: { node: Text; at: number }[] = [];
  const walk = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
  let at = 0;
  for (let n = walk.nextNode() as Text | null; n; n = walk.nextNode() as Text | null) { out.push({ node: n, at }); at += n.data.length; }
  return out;
}

function rangeOf(nodes: { node: Text; at: number }[], from: number, to: number): Range {
  const r = document.createRange();
  const find = (i: number, end: boolean) => {
    const hit = nodes.find(({ node, at }) => (end ? i <= at + node.data.length : i < at + node.data.length)) ?? nodes[nodes.length - 1];
    return { node: hit.node, offset: Math.min(hit.node.data.length, i - hit.at) };
  };
  const a = find(from, false), b = find(to, true);
  r.setStart(a.node, a.offset);
  r.setEnd(b.node, b.offset);
  return r;
}

export function start(ctx: FxContext): Promise<void> | void {
  const title = document.querySelector<HTMLElement>('#hero-title');
  const root = document.documentElement;
  if (!title || !ctx.moving) { root.classList.add('fx-go-lines'); return; }
  return ctx.queue(async () => {
    await document.fonts?.ready; // the lines of the font it will be shown in
    const nodes = textNodes(title);
    const text = nodes.map((n) => n.node.data).join('');
    const tops: number[] = [];
    for (let i = 0; i < text.length; i++) {
      const rect = rangeOf(nodes, i, i + 1).getBoundingClientRect();
      tops.push(/\s/.test(text[i]) && i > 0 ? tops[i - 1] : rect.top); // a space belongs to the line it ends
    }
    const lines = lineBreaks(tops);
    const original = document.createDocumentFragment();
    const parts = lines.map(([a, b]) => rangeOf(nodes, a, b).cloneContents());
    original.append(...Array.from(title.childNodes).map((n) => n.cloneNode(true)));
    title.textContent = '';
    const inner: HTMLElement[] = [];
    for (const part of parts) {
      const line = Object.assign(document.createElement('span'), { className: 'fx-line' });
      const rise = Object.assign(document.createElement('span'), { className: 'fx-line-in' });
      rise.append(part);
      line.append(rise);
      title.append(line);
      inner.push(rise);
    }
    root.classList.add('fx-go-lines');
    await Promise.all(inner.map((el, i) => el.animate(
      [{ transform: 'translateY(150%)' }, { transform: 'none' }],
      { duration: DURATION, delay: i * STAGGER, easing: 'cubic-bezier(.2, .8, .2, 1)', fill: 'backwards' },
    ).finished.catch(() => undefined)));
    title.replaceChildren(original);
  });
}
