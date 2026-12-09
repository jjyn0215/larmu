import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
// @ts-expect-error — a plain ES module of the build (scripts/), typed by use here
import { MORNING as MORNING_ANY, mix as mixAny, parse as parseAny } from '../../../../scripts/landing-sky.mjs';
// @ts-expect-error — a plain ES module of the build (scripts/), typed by use here
import { DARK as DARK_ANY, LIGHT as LIGHT_ANY } from '../../../../scripts/site-b2.mjs';
import { filled, words } from './fill';
import { KEY_WORD } from './grad';
import { FX, fxHref, parseFx } from './fx';
import { lineBreaks } from './lines';
import { reel } from './roll';

type Stage = { s1: string; s2: string; s3: string; s4: string; glow: string };
const MORNING = MORNING_ANY as Record<'dawn' | 'first-light' | 'day' | 'night', Stage>;
const parse = parseAny as (c: string) => number[];
const mix = mixAny as (a: number[], b: number[], k: number) => number[];
const LIGHT = LIGHT_ANY as Record<string, string>, DARK = DARK_ANY as Record<string, string>;

/* The landing's text effects experiment (fx/): the switches, the pieces each effect computes, and its colours' contrast. */
describe('fx switches', () => {
  it('?fx= names the effects in FX’s order; all, none, unknown names', () => {
    expect(FX.map((f) => f.name)).toEqual(['ink', 'grad', 'glow', 'fill', 'lines', 'roll']);
    expect(parseFx(null)).toEqual([]);
    expect(parseFx('')).toEqual([]);
    expect(parseFx('roll,lines,nope')).toEqual(['lines', 'roll']);
    expect(parseFx('all')).toEqual(FX.map((f) => f.name));
  });
  it('a new list keeps the other parameters and reads plainly', () => {
    expect(fxHref('http://x.test/ja/?mock=out&fx=lines#faq', ['ink', 'roll'])).toBe('/ja/?mock=out&fx=ink,roll#faq');
    expect(fxHref('http://x.test/', [])).toBe('/?fx=');
  });
});

describe('fx pieces', () => {
  it('lines: characters grouped by the top of their boxes', () => {
    expect(lineBreaks([10, 10, 10, 50, 50, 90])).toEqual([[0, 3], [3, 5], [5, 6]]);
    expect(lineBreaks([10, 11, 10.5])).toEqual([[0, 3]]); // sub-pixel differences are one line
  });
  it('roll: a full turn and on to the digit', () => {
    expect(reel(7)).toEqual([0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 0, 1, 2, 3, 4, 5, 6, 7]);
    expect(reel(0).at(-1)).toBe(0);
    expect(reel(0)).toHaveLength(11);
  });
  it('fill: words with their spaces in ko and en, Japanese words without spaces; the whole text kept', () => {
    const ko = '그룹 알람은 참여한 멤버의 휴대폰마다 따로 예약돼서, 정한 시각에 모두 함께 울려요.';
    expect(words(ko, 'ko').join('')).toBe(ko);
    expect(words(ko, 'ko')[0]).toBe('그룹 ');
    const ja = 'グループアラームは参加したメンバーのスマートフォンごとに設定されるので、決めた時刻にみんな一緒に鳴ります。';
    expect(words(ja, 'ja').join('')).toBe(ja);
    expect(words(ja, 'ja').length).toBeGreaterThan(8);
    expect(words('Set a time.', 'en')).toEqual(['Set ', 'a ', 'time.']);
  });
  it('fill: none filled low on the screen, all filled from 40 % up', () => {
    expect(filled(900, 1000, 10)).toBe(0);
    expect(filled(850, 1000, 10)).toBe(0);
    expect(filled(625, 1000, 10)).toBe(5);
    expect(filled(400, 1000, 10)).toBe(10);
    expect(filled(-50, 1000, 10)).toBe(10);
  });
  it('grad: the key word is in each shipped language’s hero title as written', () => {
    const strings = JSON.parse(readFileSync(new URL('../../../../../ui-contract/i18n/strings.json', import.meta.url), 'utf8'));
    const ja = JSON.parse(readFileSync(new URL('../../../../../ui-contract/i18n/l10n/ja.json', import.meta.url), 'utf8'));
    expect(strings['web.site.hero.title'].ko).toContain(KEY_WORD.ko);
    expect(strings['web.site.hero.title'].en).toContain(KEY_WORD.en);
    expect(JSON.stringify(ja)).toContain(KEY_WORD.ja);
  });
});

/* Contrast as drawn: landing.css's sky (four stops, the glow) down the screen, the way scripts/landing-sky.test.mjs measures. */
const lin = (c: number) => { c /= 255; return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; };
const lum = ([r, g, b]: number[]) => 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
const over = (fg: number[], bg: number[]) => fg.slice(0, 3).map((v, i) => v * fg[3] + bg[i] * (1 - fg[3])).concat(1);
const ratio = (a: number[], b: number[]) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };
function skyAt(stage: Stage, y: number): number[] {
  const s = (['s1', 's2', 's3', 's4'] as const).map((k) => parse(stage[k]));
  const stops: [number, number[]][] = [[0, s[0]], [0.34, s[1]], [0.7, s[2]], [1, s[3]]];
  const i = y <= 0.34 ? 0 : y <= 0.7 ? 1 : 2;
  const [[a, ca], [b, cb]] = [stops[i], stops[i + 1]];
  const glow = [...parse(stage.glow)];
  glow[3] *= Math.max(0, 1 - (1.08 - y) / 0.52 / 0.72);
  return over(glow, mix(ca, cb, (y - a) / (b - a)));
}
const minOver = (ink: string, stage: Stage) => Math.min(...Array.from({ length: 101 }, (_, i) => ratio(parse(ink), skyAt(stage, i / 100))));
const NIGHT: Stage = { s1: '#060A1E', s2: '#0C1435', s3: '#151E48', s4: '#212A5A', glow: 'rgba(132, 120, 220, .20)' };

describe('fx colours are AA on the sky as drawn', () => {
  it('ink: each stage’s ink on its whole morning sky (the values ink.css writes)', () => {
    const css = readFileSync(new URL('./ink.css', import.meta.url), 'utf8');
    const INK = { dawn: '#4A2448', 'first-light': '#26306A', day: '#133A6B', night: '#3B2559' } as const;
    for (const [stage, ink] of Object.entries(INK)) {
      expect(css).toContain(`[data-sky='${stage}']`);
      expect(css).toContain(ink);
      expect(minOver(ink, MORNING[stage as keyof typeof MORNING]), stage).toBeGreaterThanOrEqual(4.5);
    }
  });
  it('grad: both ends and the middle of the light and dark gradients on the hero’s sky', () => {
    const css = readFileSync(new URL('./grad.css', import.meta.url), 'utf8');
    const light = ['#A8411A', '#7A2E6E'], dark = ['#FFB48A', '#C9B6FF'];
    for (const c of [...light, ...dark]) expect(css).toContain(c);
    const middle = (a: string, b: string) => `#${mix(parse(a), parse(b), 0.5).slice(0, 3).map((v: number) => Math.round(v).toString(16).padStart(2, '0')).join('')}`;
    for (const c of [...light, middle(light[0], light[1])]) expect(minOver(c, MORNING.dawn), c).toBeGreaterThanOrEqual(4.5);
    for (const c of [...dark, middle(dark[0], dark[1])]) expect(minOver(c, NIGHT), c).toBeGreaterThanOrEqual(4.5);
  });
  it('fill: B2’s dim and full text, both AA on every morning sky and the night', () => {
    for (const stage of Object.values(MORNING)) for (const k of ['text-3', 'text'] as const) expect(minOver(LIGHT[k], stage)).toBeGreaterThanOrEqual(4.5);
    for (const k of ['text-3', 'text'] as const) expect(minOver(DARK[k], NIGHT)).toBeGreaterThanOrEqual(4.5);
  });
});
