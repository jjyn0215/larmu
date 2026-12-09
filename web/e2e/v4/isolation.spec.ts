import { expect, test, type Page } from '@playwright/test';

/*
 * Web v4 V2 (docs/web-v4-plan.md U1, the old stylesheets in `@layer legacy`, v4/v4.css): with the old stylesheets on the page
 * a v4 element computes exactly as without them (the catalogue twice), and an old page shown in the v4 frame computes its
 * text, colours, borders and spacing as in the old frame (B2 does not reach it).
 */
const PROPS = ['display', 'position', 'color', 'background-color', 'background-image', 'border-top-color', 'border-top-width', 'border-top-left-radius', 'outline-style',
  'box-shadow', 'font-family', 'font-size', 'font-weight', 'line-height', 'letter-spacing', 'padding-top', 'padding-left', 'margin-top', 'row-gap', 'min-height',
  'width', 'height', 'box-sizing', 'list-style-type', 'text-decoration-line', 'cursor', 'opacity', 'z-index'];
/** After the web font and the indicators have settled (they are placed from the items' measured widths). */
const settled = async (page: Page) => { await page.evaluate(() => document.fonts.ready); await page.waitForTimeout(400); };
const dump = (page: Page, root: string, props: string[]) => page.evaluate(([root, props]) => {
  const base = document.querySelector(root)!;
  const path = (el: Element) => { const p: string[] = []; for (let e: Element | null = el; e && e !== base; e = e.parentElement) p.unshift(`${e.tagName}:${Array.prototype.indexOf.call(e.parentElement!.children, e)}`); return p.join('>'); };
  return [base, ...base.querySelectorAll('*')].filter((el) => !el.closest('svg') || el.tagName === 'svg').map((el) => {
    const cs = getComputedStyle(el);
    return [path(el), ...(props as string[]).map((p) => cs.getPropertyValue(p))].join('|');
  });
}, [root, props] as const);

for (const width of [1440, 390]) {
  test(`${width}px: the catalogue computes the same with the old stylesheets on the page`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await page.goto('/v4-catalog.html?frame=1&scheme=light');
    await page.getByRole('heading', { level: 1 }).waitFor();
    await settled(page);
    const clean = await dump(page, 'main', PROPS);
    await page.goto('/v4-catalog.html?frame=1&scheme=light&legacy=1');
    await page.getByRole('heading', { level: 1 }).waitFor();
    expect(await page.evaluate(() => getComputedStyle(document.documentElement).getPropertyValue('--w-text').trim())).not.toBe(''); // they are there
    await settled(page);
    const mixed = await dump(page, 'main', PROPS);
    expect(mixed.length).toBe(clean.length);
    expect(differences(clean, mixed, PROPS)).toEqual([]);
  });
}

/** Row by row, the properties that differ: `path prop: clean → mixed`. */
function differences(a: string[], b: string[], props: string[]): string[] {
  const out: string[] = [];
  a.forEach((row, i) => {
    if (row === b[i]) return;
    const [path, ...x] = row.split('|');
    const y = b[i].split('|').slice(1);
    props.forEach((p, j) => { if (x[j] !== y[j]) out.push(`${path} ${p}: ${x[j]} → ${y[j]}`); });
  });
  return out.slice(0, 8);
}

test('an old page in the v4 frame computes its text, colours, borders and spacing as in the old frame', async ({ page }) => {
  const TEXT = ['color', 'background-color', 'border-top-color', 'border-top-width', 'border-top-left-radius', 'font-size', 'font-weight', 'letter-spacing', 'padding-top', 'padding-left', 'list-style-type', 'cursor'];
  await page.setViewportSize({ width: 1440, height: 900 });
  // Every page of the nav is v4 from V6: the dev-only catalogue of the old components is the old page left in the frame.
  await page.goto('/_catalog?mock=1&ui=v3');
  await page.getByRole('heading', { level: 1, name: /catalogue/ }).waitFor();
  await page.waitForTimeout(500);
  const old = await dump(page, '.page-in', TEXT);
  await page.goto('/_catalog?mock=1&ui=v4');
  await page.getByRole('heading', { level: 1, name: /catalogue/ }).waitFor();
  await page.waitForTimeout(500);
  const inV4 = await dump(page, '.page-in', TEXT);
  expect(inV4.length).toBe(old.length);
  expect(differences(old, inV4, TEXT)).toEqual([]);
});
