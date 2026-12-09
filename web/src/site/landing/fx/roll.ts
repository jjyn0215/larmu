/*
 * fx `roll`: the hero's giant 07:00 rolls into place like a mechanical counter, digit by digit, once, after the title (one moving
 * text at a time, FxContext.queue). Each digit becomes a window one line tall (the giant's own line height, inline-block at the
 * top of the line: the line box and the digit's width do not change) over a reel of digits that slides up to the digit; then
 * the digits are text again. Reduced motion: nothing happens.
 */
import './roll.css';
import type { FxContext } from './fx';

const DURATION = 1100;
const STAGGER = 110;

/** The digits a reel shows on its way to [digit]: a full turn from 0 and on to the digit (at least ten steps). */
export function reel(digit: number): number[] {
  return [...Array.from({ length: 10 }, (_, i) => i), ...Array.from({ length: digit + 1 }, (_, i) => i)];
}

export function start(ctx: FxContext): Promise<void> | void {
  const giant = document.querySelector<HTMLElement>('.lp-giant');
  const root = document.documentElement;
  if (!giant || !ctx.moving) { root.classList.add('fx-go-roll'); return; }
  return ctx.queue(async () => {
    const parts = Array.from(giant.children) as HTMLElement[];
    const original = parts.map((p) => p.textContent ?? '');
    const reels: { el: HTMLElement; steps: number }[] = [];
    for (const part of parts) {
      const text = part.textContent ?? '';
      if (!/^\d+$/.test(text)) continue;
      part.textContent = '';
      for (const ch of text) {
        const win = Object.assign(document.createElement('span'), { className: 'fx-roll' });
        const strip = Object.assign(document.createElement('span'), { className: 'fx-reel' });
        const digits = reel(Number(ch));
        for (const d of digits) strip.append(Object.assign(document.createElement('span'), { textContent: String(d) }));
        win.append(strip);
        part.append(win);
        reels.push({ el: strip, steps: digits.length - 1 });
      }
    }
    root.classList.add('fx-go-roll');
    await Promise.all(reels.map(({ el, steps }, i) => el.animate(
      [{ transform: 'translateY(0)' }, { transform: `translateY(${-steps * 0.8}em)` }],
      { duration: DURATION, delay: i * STAGGER, easing: 'cubic-bezier(.2, .8, .2, 1)', fill: 'forwards' },
    ).finished.catch(() => undefined)));
    parts.forEach((p, i) => { p.textContent = original[i]; });
  });
}
