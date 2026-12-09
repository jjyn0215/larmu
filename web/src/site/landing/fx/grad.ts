/*
 * fx `grad`: the hero title's key word — 함께, shared, 一緒に — in a gradient (grad.css). The word is found in the title as
 * written (no text changes) and wrapped in a span; a language without its word is left as it is. Still: nothing moves.
 */
import './grad.css';
import type { FxContext } from './fx';

export const KEY_WORD: Record<string, string> = { ko: '함께', en: 'shared', ja: '一緒に' };

export function start(ctx: FxContext): void {
  const title = document.querySelector<HTMLElement>('#hero-title');
  const word = KEY_WORD[ctx.lang];
  const node = title?.firstChild;
  if (!word || !(node instanceof Text)) return;
  const at = node.data.indexOf(word);
  if (at < 0) return;
  const rest = node.splitText(at);
  rest.splitText(word.length);
  const em = Object.assign(document.createElement('span'), { className: 'fx-em' });
  rest.replaceWith(em);
  em.append(rest);
}
