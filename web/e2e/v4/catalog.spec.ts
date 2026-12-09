import { expect, test, type Page } from '@playwright/test';
import { problems } from '../layoutChecks';

/*
 * Web v4 V1 (docs/web-v4-plan.md 2.2, 4.2): the v4 components in a real browser, in their catalogue (dev server only,
 * /v4-catalog.html). Every state fits the window, every control is 44 px to press (U5: 36 px small ones reach out with a hit
 * area) and named, light and dark, at a phone's and a desktop's width; the pickers' Tab rules with the browser's own Tab (the
 * popover lets Tab go on from its button, the sheet keeps it inside); no exit copy is left with motion reduced.
 */
const open = async (page: Page, { width, scheme = 'light', reduce = false }: { width: number; scheme?: 'light' | 'dark'; reduce?: boolean }) => {
  await page.setViewportSize({ width, height: 900 });
  if (reduce) await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.goto(`/v4-catalog.html?frame=1&scheme=${scheme}`);
  await page.getByRole('heading', { level: 1, name: 'Larmu B2 components' }).waitFor();
  await page.evaluate(() => document.fonts.ready);
};

for (const width of [390, 1440]) {
  for (const scheme of ['light', 'dark'] as const) {
    test(`${width}px ${scheme}: every component fits, is 44 px to press and named`, async ({ page }) => {
      await open(page, { width, scheme });
      expect(await problems(page)).toEqual([]);
    });
  }
}

test('popover (1440): its list fits and is pressable; Tab closes it and goes on from its button', async ({ page }) => {
  await open(page, { width: 1440 });
  const group = page.getByRole('button', { name: /^그룹 / });
  await group.click();
  const list = page.getByRole('listbox', { name: '그룹' });
  await expect(list).toBeFocused();
  expect(await problems(page, '.pop')).toEqual([]);
  await page.keyboard.press('Tab');
  await expect(list).toHaveCount(0);
  await expect(group).not.toBeFocused(); // the browser's Tab went on past the button
  await expect(page.locator(':focus')).toHaveCount(1);
});

for (const height of [400, 300]) {
  test(`popover in a window ${height} px tall: the long time-zone list fits it, only the list scrolls, the search field stays`, async ({ page }) => {
    await page.setViewportSize({ width: 1440, height });
    await page.goto('/v4-catalog.html?frame=1&scheme=light');
    await page.getByRole('heading', { level: 1, name: 'Larmu B2 components' }).waitFor();
    const zone = page.getByRole('button', { name: /^시간대 / });
    await zone.evaluate((el) => el.scrollIntoView({ block: 'center', behavior: 'instant' }));
    await zone.click();
    const pop = page.locator('.pop');
    await pop.evaluate((el) => Promise.all(el.getAnimations().map((a) => a.finished))); // its entrance moves it 8 px
    const box = (await pop.boundingBox())!;
    expect(box.y).toBeGreaterThanOrEqual(8);
    expect(box.y + box.height).toBeLessThanOrEqual(height - 8 + 0.5);
    const search = page.getByRole('combobox');
    await expect(search).toBeFocused();
    const s = (await search.boundingBox())!;
    expect(s.y).toBeGreaterThanOrEqual(box.y);
    expect(s.y + s.height).toBeLessThanOrEqual(box.y + box.height);
    const list = pop.getByRole('listbox');
    expect(await list.evaluate((el) => el.scrollHeight > el.clientHeight + 1)).toBe(true);
    for (let i = 0; i < 20; i++) await page.keyboard.press('ArrowDown');
    const last = list.getByRole('option').last();
    await expect(last).toHaveClass(/active/);
    const lb = (await list.boundingBox())!;
    // scrolled into the list's view (smoothly: motion is not reduced here)
    await expect.poll(async () => { const l = (await last.boundingBox())!; return l.y + l.height <= lb.y + lb.height + 1 && l.y >= lb.y - 1; }).toBe(true);
    expect(await problems(page, '.pop')).toEqual([]);
  });
}

test('sheet (390): a modal dialog; Tab and Shift+Tab stay inside, Escape gives focus back; the calendar and sound list fit', async ({ page }) => {
  await open(page, { width: 390 });
  const group = page.getByRole('button', { name: /^그룹 / });
  await group.scrollIntoViewIfNeeded();
  await group.click();
  const sheet = page.getByRole('dialog', { name: '그룹' });
  await expect(sheet).toHaveAttribute('aria-modal', 'true');
  await page.waitForTimeout(400); // the sheet's entrance
  for (let i = 0; i < 4; i++) {
    await page.keyboard.press(i % 2 ? 'Shift+Tab' : 'Tab');
    expect(await sheet.evaluate((el) => el.contains(document.activeElement))).toBe(true);
  }
  expect(await problems(page, '.bsheet')).toEqual([]);
  await page.keyboard.press('Escape');
  await expect(sheet).toHaveCount(0);
  await expect(group).toBeFocused();
  for (const name of [/^Date /, /^소리 /]) {
    const b = page.getByRole('button', { name });
    await b.scrollIntoViewIfNeeded();
    await b.click();
    await page.waitForTimeout(400);
    expect(await problems(page, '.bsheet'), String(name)).toEqual([]);
    await page.keyboard.press('Escape');
    await expect(b).toBeFocused();
  }
});

test('motion reduced: layers leave at once, no exit copy stays; the durations are the tokens’ 1 ms', async ({ page }) => {
  await open(page, { width: 390, reduce: true });
  expect(await page.evaluate(() => getComputedStyle(document.documentElement).getPropertyValue('--b2-dur').trim())).toBe('1ms');
  const group = page.getByRole('button', { name: /^그룹 / });
  await group.scrollIntoViewIfNeeded();
  await group.click();
  await page.keyboard.press('Escape');
  await expect(page.locator('.exit-ghost')).toHaveCount(0);
  await expect(page.locator('.sheet-layer')).toHaveCount(0);
});
