import { expect, test, type Page } from '@playwright/test';
import { mkdirSync, readFileSync } from 'node:fs';
import { dictionaries } from '../scripts/gen-strings.mjs';
import { SITE_PAGES } from '../scripts/site-pages.mjs';

const json = (path: string) => JSON.parse(readFileSync(new URL(path, import.meta.url), 'utf8'));
const strings = json('../../ui-contract/i18n/strings.json');
const languages: { id: string; status: string }[] = json('../../ui-contract/i18n/languages.json');

/*
 * Language sheets and cut checks for the web (docs/i18n-plan.md 2.7, S2): the public site, sign-in and the app's main pages
 * against the mock API, at 1280 px with 100 % and 200 % text (root font size) and at 390 px. For every language checked no
 * contract text is cut — an element showing one whose content is wider than its box while it hides the rest (overflow hidden
 * or clip, or an ellipsis). Data such as alarm names may be cut by design and is not judged.
 * `LARMU_SHEETS=1` also writes test-results/i18n-sheets/<lang>/<page>-<view>.png for review; `LARMU_SHEET_LANGS` picks the
 * languages (default: the shipped ones; the dev server also has the drafts and en-XA). Besides a box that hides its own
 * overflow, an ancestor that clips without scrolling counts too (review 2026-12-02); in Japanese and Chinese at 100 % text a
 * contract text whose last line is one character alone fails as well.
 */
type Lang = string;
const SHIPPED: Lang[] = languages.filter((l) => l.status === 'shipped').map((l) => l.id);
const LANGS: Lang[] = process.env.LARMU_SHEET_LANGS?.split(',').map((s) => s.trim()).filter(Boolean) ?? SHIPPED;
/** Where the PNGs go: a directory given in LARMU_SHEETS (`1`: test-results/i18n-sheets, which Playwright clears each run). */
const SHEETS = !process.env.LARMU_SHEETS ? null
  : process.env.LARMU_SHEETS === '1' ? new URL('../test-results/i18n-sheets/', import.meta.url).pathname : `${process.env.LARMU_SHEETS.replace(/\/$/, '')}/`;
const VIEWS = [
  { name: '1280-100', width: 1280, height: 800, text: 1 },
  { name: '1280-200', width: 1280, height: 800, text: 2 },
  { name: '390-100', width: 390, height: 844, text: 1 },
];

/** Every contract text in [lang] as the web shows it (its dictionary, en where missing), `{name}` as any text. */
function contract(lang: Lang): RegExp[] {
  const all = strings as Record<string, { ko: string; en: string }>;
  const dict: Record<string, string> = lang === 'ko' || lang === 'en'
    ? Object.fromEntries(Object.entries(all).map(([k, v]) => [k, v[lang]]))
    : dictionaries({ drafts: true })[lang];
  return Object.values(dict)
    .filter((t) => /\p{L}/u.test(t.replace(/\{\w+\}/g, '')))
    .map((t) => new RegExp(`^${t.split(/\{\w+\}/).map((p) => p.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('.+?')}$`, 's'));
}

const PAGES: { name: string; url(lang: Lang): string | null; ready(page: Page): Promise<unknown> }[] = [
  { name: 'landing', url: (l) => SITE_PAGES.find((p: { page: string; lang: string }) => p.page === 'landing' && p.lang === l)?.path ?? null, ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'support', url: (l) => SITE_PAGES.find((p: { page: string; lang: string }) => p.page === 'support' && p.lang === l)?.path ?? null, ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'sign-in', url: () => '/schedules?mock=out', ready: (p) => p.locator('main button').first().waitFor() },
  { name: 'schedules', url: () => '/schedules?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'week', url: () => '/schedules?mock=1&view=calendar', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'groups', url: () => '/groups?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'devices', url: () => '/devices?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
  { name: 'account', url: () => '/account?mock=1', ready: (p) => p.getByRole('heading', { level: 1 }).waitFor() },
];

/** Languages written without spaces, where a wrapped line can end with one character alone (i18n S2 review, orphans). */
const NO_SPACES = (lang: Lang) => lang === 'ja' || lang.startsWith('zh');

/**
 * Elements whose text a box hides: [text, how]. Its own box (overflow hidden or clip, an ellipsis, a fixed height that clamps
 * it) or an ancestor that clips without scrolling — inside something that scrolls, being out of view is only scrolling.
 * With [orphans] also a text whose last line is one character alone (標準のタイムゾー/ン): its last two letters on two lines.
 */
const cut = (page: Page, orphans: boolean) => page.evaluate((orphans) => {
  const out: [string, string][] = [];
  if (orphans) {
    const letter = /[\p{L}\p{N}]/u;
    const rect = (node: Text, i: number) => { const r = document.createRange(); r.setStart(node, i); r.setEnd(node, i + 1); return r.getBoundingClientRect(); };
    const walk = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    for (let n = walk.nextNode() as Text | null; n; n = walk.nextNode() as Text | null) {
      const el = n.parentElement;
      if (!el || (!el.offsetParent && getComputedStyle(el).position !== 'fixed')) continue;
      const s = n.data;
      let last = s.length - 1;
      while (last >= 0 && !letter.test(s[last])) last--;
      let prev = last - 1;
      while (prev >= 0 && !letter.test(s[prev])) prev--;
      if (prev < 0) continue;
      const a = rect(n, prev), b = rect(n, last);
      if (a.width && b.width && b.top >= a.bottom - 1) out.push([s.trim(), `${el.tagName.toLowerCase()} ends with “${s[last]}” alone on its last line`]);
    }
  }
  const hides = (v: string) => v === 'hidden' || v === 'clip';
  const scrolls = (v: string) => v === 'auto' || v === 'scroll';
  const clippedBy = (el: HTMLElement): string | null => {
    const r = el.getBoundingClientRect();
    for (let a = el.parentElement; a && a !== document.body && a !== document.documentElement; a = a.parentElement) {
      const s = getComputedStyle(a);
      if (scrolls(s.overflowX) || scrolls(s.overflowY)) return null;
      if (!hides(s.overflowX) && !hides(s.overflowY)) continue;
      const ar = a.getBoundingClientRect();
      if (ar.width <= 2 || ar.height <= 2) return null; // a screen-reader-only box
      const x = hides(s.overflowX) && (r.left < ar.left - 1 || r.right > ar.right + 1);
      const y = hides(s.overflowY) && (r.top < ar.top - 1 || r.bottom > ar.bottom + 1);
      if (x || y) return `${a.tagName.toLowerCase()}${a.className ? '.' + String(a.className).split(' ')[0] : ''} clips it`;
    }
    return null;
  };
  for (const el of Array.from(document.querySelectorAll<HTMLElement>('body *'))) {
    if (!el.offsetParent && getComputedStyle(el).position !== 'fixed') continue;
    const text = (el.innerText ?? '').trim();
    // Screen-reader-only text (a 1 px box by design) is not shown, so it cannot look cut.
    if (!text || el.children.length > 3 || el.clientWidth <= 2 || el.clientHeight <= 2) continue;
    const s = getComputedStyle(el);
    if ((hides(s.overflowX) || s.textOverflow === 'ellipsis') && el.scrollWidth > el.clientWidth + 1) out.push([text, `${el.tagName.toLowerCase()} ${el.scrollWidth} > ${el.clientWidth}`]);
    if (hides(s.overflowY) && el.scrollHeight > el.clientHeight + 1) out.push([text, `${el.tagName.toLowerCase()} height ${el.scrollHeight} > ${el.clientHeight}`]);
    if (el.children.length === 0) { const by = clippedBy(el); if (by) out.push([text, by]); }
  }
  return out;
}, orphans);

for (const lang of LANGS) {
  test(`${lang}: no contract text is cut on the main pages (100 % and 200 % text)`, async ({ page }) => {
    test.setTimeout(480_000);
    const texts = contract(lang);
    await page.addInitScript((l) => { localStorage.setItem('larmu.lang', l); }, lang);
    const problems: string[] = [];
    for (const p of PAGES) {
      const url = p.url(lang);
      if (!url) continue;
      for (const v of VIEWS) {
        await page.setViewportSize({ width: v.width, height: v.height });
        await page.goto(url);
        await p.ready(page);
        if (v.text !== 1) await page.evaluate((scale) => { document.documentElement.style.fontSize = `${scale * 100}%`; }, v.text);
        await page.waitForTimeout(150);
        if (SHEETS) {
          mkdirSync(`${SHEETS}${lang}`, { recursive: true });
          await page.screenshot({ path: `${SHEETS}${lang}/${p.name}-${v.name}.png`, fullPage: true });
        }
        // One character alone on a line: judged at 100 % text, where a phrase fits a line (at 200 % a column may hold less).
        for (const [text, how] of await cut(page, NO_SPACES(lang) && v.text === 1)) {
          if (texts.some((re) => re.test(text))) problems.push(`${p.name} ${v.name}: “${text}” (${how})`);
        }
      }
    }
    expect(problems, problems.join('\n')).toEqual([]);
  });
}
