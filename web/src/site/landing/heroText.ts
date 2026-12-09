/*
 * The hero's text in motion (user decisions 2026-12-09, design/landing-text-fx): the title rises line by line, then the giant
 * clock rolls into place like a mechanical counter — on this device's own time now, kept on the minute. One moving text at a
 * time (the title, then the clock; a minute's change waits for them). No layout shift: the title's lines are measured where the
 * browser broke them (character by character, so Korean keep-all, Japanese phrase breaks and balanced wrapping stay), split into
 * blocks of the same text for the rise and given back as text; the clock's digits are tabular, each reel window is one line of
 * the giant numeral at the top of its line.
 *
 * Hidden until set up (landing.css): with script, the clock (it would show the page's 07:00 first); with motion, the title too.
 * Reduced motion: the title as it is, the clock set at once and changed in place each minute. No script: the page's 07:00.
 * The clock is decoration (the frame is aria-hidden): nothing is announced, minute after minute.
 */
const STAGGER = 90;
const LINE_MS = 700;
const ROLL_MS = 1100;
const ROLL_STAGGER = 110;
const TICK_MS = 380;
const EASE = 'cubic-bezier(.2, .8, .2, 1)';

/** Hours and minutes as the clock shows them, whatever the locale: 24-hour, two digits each. */
export function clockText(now: Date): [string, string] {
  return [String(now.getHours()).padStart(2, '0'), String(now.getMinutes()).padStart(2, '0')];
}

/** Milliseconds from [now] to the start of the next minute. */
export function untilNextMinute(now: Date): number {
  return 60_000 - (now.getSeconds() * 1000 + now.getMilliseconds());
}

/** The title's lines as [start, end) character offsets, by the top of each character's box. */
export function lineBreaks(tops: number[]): [number, number][] {
  const lines: [number, number][] = [];
  let start = 0;
  for (let i = 1; i <= tops.length; i++) {
    if (i === tops.length || tops[i] > tops[i - 1] + 2) { lines.push([start, i]); start = i; }
  }
  return lines.filter(([a, b]) => b > a);
}

/** The digits a reel shows on its first roll to [digit]: a full turn from 0 and on to it. */
export function reel(digit: number): number[] {
  return [...Array.from({ length: 10 }, (_, i) => i), ...Array.from({ length: digit + 1 }, (_, i) => i)];
}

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

/**
 * A line of the title as nodes, with every inline element it sits in (the key word): Range.cloneContents keeps the elements
 * a range crosses but not the ones around its common ancestor — a line that is all of the key word came out as bare text, its
 * gradient gone while the title rose (review 2026-12-10). Those ancestors up to the title are copied around it.
 */
export function lineContents(title: Element, range: Range): DocumentFragment {
  let content: Node = range.cloneContents();
  let node: Node | null = range.commonAncestorContainer;
  if (node.nodeType !== Node.ELEMENT_NODE) node = node.parentNode;
  while (node && node !== title) {
    const shell = node.cloneNode(false);
    shell.appendChild(content);
    content = shell;
    node = node.parentNode;
  }
  if (content instanceof DocumentFragment) return content;
  const out = document.createDocumentFragment();
  out.append(content);
  return out;
}

/** The fonts the text will be shown in, but never more than [ms] (a slow font must not keep the title hidden). */
const fontsOr = (ms: number) => Promise.race([document.fonts?.ready ?? Promise.resolve(), new Promise((r) => setTimeout(r, ms))]);

async function riseLines(title: HTMLElement, root: HTMLElement): Promise<void> {
  await fontsOr(1000);
  const nodes = textNodes(title);
  const text = nodes.map((n) => n.node.data).join('');
  const tops: number[] = [];
  for (let i = 0; i < text.length; i++) tops.push(/\s/.test(text[i]) && i > 0 ? tops[i - 1] : rangeOf(nodes, i, i + 1).getBoundingClientRect().top);
  const parts = lineBreaks(tops).map(([a, b]) => lineContents(title, rangeOf(nodes, a, b)));
  const original = document.createDocumentFragment();
  original.append(...Array.from(title.childNodes).map((n) => n.cloneNode(true)));
  const inner = parts.map((part) => {
    const line = Object.assign(document.createElement('span'), { className: 'lp-line' });
    const rise = Object.assign(document.createElement('span'), { className: 'lp-line-in' });
    rise.append(part);
    line.append(rise);
    return { line, rise };
  });
  title.replaceChildren(...inner.map((x) => x.line));
  root.classList.add('lp-go-lines');
  await Promise.all(inner.map(({ rise }, i) => rise.animate([{ transform: 'translateY(150%)' }, { transform: 'none' }],
    { duration: LINE_MS, delay: i * STAGGER, easing: EASE, fill: 'backwards' }).finished.catch(() => undefined)));
  title.replaceChildren(original);
}

/** Rolls the clock's digits to [to] (hours, minutes): every digit a full turn the first time, only the changed ones one step after. */
async function rollDigits(parts: HTMLElement[], to: [string, string], first: boolean): Promise<void> {
  const reels: { el: HTMLElement; steps: number; delay: number }[] = [];
  let k = 0;
  [parts[0], parts[2]].forEach((part, p) => {
    const from = part.textContent ?? '';
    const target = to[p];
    if (!first && from === target) return;
    part.textContent = '';
    for (let i = 0; i < target.length; i++) {
      const win = Object.assign(document.createElement('span'), { className: 'lp-roll' });
      const strip = Object.assign(document.createElement('span'), { className: 'lp-reel' });
      const digits = first ? reel(Number(target[i])) : from[i] === target[i] ? [Number(target[i])] : [Number(from[i]), Number(target[i])];
      for (const d of digits) strip.append(Object.assign(document.createElement('span'), { textContent: String(d) }));
      win.append(strip);
      part.append(win);
      if (digits.length > 1) reels.push({ el: strip, steps: digits.length - 1, delay: first ? k * ROLL_STAGGER : 0 });
      k++;
    }
  });
  await Promise.all(reels.map(({ el, steps, delay }) => el.animate([{ transform: 'translateY(0)' }, { transform: `translateY(${-steps * 0.8}em)` }],
    { duration: first ? ROLL_MS : TICK_MS, delay, easing: EASE, fill: 'forwards' }).finished.catch(() => undefined)));
  parts[0].textContent = to[0];
  parts[2].textContent = to[1];
}

export type HeroTextOptions = { moving: boolean; now?: () => Date };

export function startHeroText({ moving, now = () => new Date() }: HeroTextOptions): void {
  const root = document.documentElement;
  const title = document.querySelector<HTMLElement>('#hero-title');
  const giant = document.querySelector<HTMLElement>('.lp-giant');
  const parts = giant ? (Array.from(giant.children) as HTMLElement[]) : [];
  const clock = parts.length === 3 ? parts : null;
  // One moving text at a time: each motion waits for the one before.
  let chain: Promise<void> = Promise.resolve();
  const queue = (task: () => Promise<void>) => (chain = chain.then(task, task));
  const set = (to: [string, string]) => { if (clock) { clock[0].textContent = to[0]; clock[2].textContent = to[1]; } };
  const shown = () => (clock ? [clock[0].textContent ?? '', clock[2].textContent ?? ''] : ['', '']);

  if (!moving) {
    set(clockText(now()));
    root.classList.add('lp-go-lines', 'lp-go-roll');
  } else {
    if (title) void queue(() => riseLines(title, root)); else root.classList.add('lp-go-lines');
    void queue(async () => {
      root.classList.add('lp-go-roll');
      if (clock) await rollDigits(clock, clockText(now()), true);
    });
  }
  if (!clock) return;

  /* On the minute: the changed digits roll one step (at once with reduced motion, out of view, or back from a hidden tab). */
  let timer = 0;
  const tick = (animate: boolean) => {
    const to = clockText(now());
    const [h, m] = shown();
    if (to[0] !== h || to[1] !== m) {
      const inView = (giant?.getBoundingClientRect().bottom ?? 0) > 0;
      if (moving && animate && inView) void queue(() => rollDigits(clock, to, false));
      else void queue(async () => set(to));
    }
    schedule();
  };
  const schedule = () => {
    clearTimeout(timer);
    timer = window.setTimeout(() => tick(true), untilNextMinute(now()) + 20);
  };
  document.addEventListener('visibilitychange', () => { if (!document.hidden) tick(false); else clearTimeout(timer); });
  window.addEventListener('pageshow', (e) => { if (e.persisted) tick(false); });
  schedule();
}
