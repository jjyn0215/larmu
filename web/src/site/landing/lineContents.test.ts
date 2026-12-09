// @vitest-environment jsdom
import { describe, expect, it } from 'vitest';
import { lineContents } from './heroText';

/* The title's lines keep the inline element they sit in (review 2026-12-10: a line that was all of the key word lost it). */
describe('lineContents', () => {
  const title = () => {
    document.body.innerHTML = '<h1 id="t">グループのアラーム時刻を<span class="lp-em">一緒に</span>決めましょう</h1>';
    return document.getElementById('t')!;
  };
  const html = (f: DocumentFragment) => { const d = document.createElement('div'); d.append(f); return d.innerHTML; };
  const range = (node: Node, from: number, to: number, endNode: Node = node) => { const r = document.createRange(); r.setStart(node, from); r.setEnd(endNode, to); return r; };

  it('a line that is all of the key word keeps its span', () => {
    const t = title();
    const word = t.querySelector('.lp-em')!.firstChild!;
    expect(html(lineContents(t, range(word, 0, 3)))).toBe('<span class="lp-em">一緒に</span>');
    expect(html(lineContents(t, range(word, 1, 3)))).toBe('<span class="lp-em">緒に</span>');
  });
  it('a line across the key word keeps it as cloneContents does; a line of plain text stays plain', () => {
    const t = title();
    const [before, em, after] = Array.from(t.childNodes);
    expect(html(lineContents(t, range(before, 5, 2, after)))).toBe('アラーム時刻を<span class="lp-em">一緒に</span>決め');
    expect(html(lineContents(t, range(before, 0, 5)))).toBe('グループの');
    expect(em).toBeTruthy();
  });
});
