/*
 * The landing's text effects experiment (design/landing-text-fx, user request 2026-12-09): effects to compare one by one on the
 * real landing. Only in the dev server and in a build with VITE_LANDING_FX=1, and only when the address asks for it:
 * `?fx=lines,roll` (any of FX's names, comma separated), `?fx=all`, or `?fx=` for none — each of these shows a small panel in
 * a corner to turn effects on and off (the page reloads with the new list, so every effect starts as a visitor would see it).
 * Other builds have none of this (landing.ts loads this module only behind the flag).
 *
 * Rules every effect keeps: reduced motion makes it still (or leaves it out), B2's text stays AA on the sky as drawn, one moving
 * text per screen at a time (`queue`: the hero's motions run one after another), every language (ko, en, ja), no layout shift.
 * An effect's code and styles load only when it is on.
 */
import './fx.css';

export type FxName = 'lines' | 'roll' | 'fill' | 'ink' | 'grad' | 'glow';
export type FxContext = {
  /** Motion allowed (no reduced motion). */
  moving: boolean;
  lang: string;
  /** Runs [task] after the hero's other moving texts (one moving text on a screen at a time). */
  queue: (task: () => Promise<void>) => Promise<void>;
};
export type FxModule = { start: (ctx: FxContext) => void | Promise<void> };

/** In the order they start: the still ones first (they change what the moving ones measure), then the moving ones. */
export const FX: { name: FxName; label: string; load: () => Promise<FxModule> }[] = [
  { name: 'ink', label: '하늘 단계별 글자색(라이트)', load: () => import('./ink') },
  { name: 'grad', label: '강조어 그라데이션', load: () => import('./grad') },
  { name: 'glow', label: '빛 번짐(다크)', load: () => import('./glow') },
  { name: 'fill', label: '스크롤 글자 채움', load: () => import('./fill') },
  { name: 'lines', label: '제목 줄 떠오르기', load: () => import('./lines') },
  { name: 'roll', label: '07:00 숫자 롤링', load: () => import('./roll') },
];

export function parseFx(asked: string | null): FxName[] {
  if (asked === null) return [];
  const names = FX.map((f) => f.name);
  if (asked === 'all') return names;
  const wanted = new Set(asked.split(',').map((s) => s.trim()));
  return names.filter((n) => wanted.has(n as string));
}

/** The address with [on] as its effects (the other parameters kept). */
export function fxHref(href: string, on: FxName[]): string {
  const url = new URL(href);
  url.searchParams.set('fx', on.join(','));
  return url.pathname + url.search.replace(/%2C/g, ',') + url.hash;
}

export async function startFx(opts: { moving: boolean; lang: string }): Promise<FxName[]> {
  const on = parseFx(new URLSearchParams(location.search).get('fx'));
  const root = document.documentElement;
  // Reduced motion: the moving effects never hide their texts (fx-pre.js has not marked them either).
  if (!opts.moving) root.classList.add('fx-go-lines', 'fx-go-roll');
  for (const n of on) root.classList.add(`fx-${n}`);
  panel(on);
  let chain = Promise.resolve();
  const ctx: FxContext = { ...opts, queue: (task) => (chain = chain.then(task, task)) };
  // Every module first, then each started in FX's order (the hero's queue keeps that order whatever loaded first).
  const chosen = FX.filter((fx) => on.includes(fx.name));
  const modules = await Promise.all(chosen.map((fx) => fx.load().catch(() => null)));
  const started = chosen.map((fx, i) => Promise.resolve()
    .then(() => modules[i]?.start(ctx))
    .catch((e: unknown) => { console.error(`fx ${fx.name}:`, e); })
    .finally(() => root.classList.add(`fx-go-${fx.name}`))); // never left hidden, whatever happened
  await Promise.all(started);
  return on;
}

/** The corner panel, folded by default (it would cover the hero): one switch per effect; a change reloads with the new list. */
function panel(on: FxName[]): void {
  const box = document.createElement('details');
  box.className = 'fx-panel';
  const summary = Object.assign(document.createElement('summary'), { textContent: `FX ${on.length ? on.join(', ') : 'off'}` });
  const form = document.createElement('form');
  form.setAttribute('aria-label', 'Text effects (experiment)');
  for (const fx of FX) {
    const label = document.createElement('label');
    const input = Object.assign(document.createElement('input'), { type: 'checkbox', name: fx.name, checked: on.includes(fx.name) });
    label.append(input, ` ${fx.name} `, Object.assign(document.createElement('small'), { textContent: fx.label }));
    form.append(label);
  }
  form.addEventListener('change', () => {
    const next = FX.map((f) => f.name).filter((n) => (form.elements.namedItem(n) as HTMLInputElement).checked);
    location.replace(fxHref(location.href, next));
  });
  box.append(summary, form);
  document.body.append(box);
}
