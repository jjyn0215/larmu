import { expect, test, type BrowserContext, type Page } from '@playwright/test';
import { problems } from '../layoutChecks';

/*
 * Web v4 V6 (docs/web-v4-plan.md 4.2, the v4 ring screen): at every width the sky, the time, 끄기 and N분 뒤 다시 fit and press
 * at 44 px; 다른 기기 opens 내 기기 모두; with motion reduced the sky, the sun and 끄기 are still. The mock API's ring plan holds
 * one round of the first alarm (“출근 준비”) at `ringAt`.
 */
const USER = '00000000-0000-4000-8000-00000000a11c';

async function ringing(context: BrowserContext) {
  await context.grantPermissions(['notifications']);
  await context.addInitScript((user) => { if (!localStorage.getItem(`larmu.ring.on.${user}`)) localStorage.setItem(`larmu.ring.on.${user}`, '1'); }, USER);
}
const open = async (page: Page, width: number, height = 900) => {
  await ringing(page.context());
  await page.setViewportSize({ width, height });
  await page.goto(`/schedules?mock=e2e&ringAt=${Date.now() - 20_000}&ui=v4`);
  const screen = page.getByRole('alertdialog', { name: '출근 준비' });
  await expect(screen).toBeVisible({ timeout: 15_000 });
  return screen;
};

for (const [width, height] of [[1440, 900], [1024, 768], [768, 1024], [390, 844], [360, 640], [640, 360]] as const) {
  test(`${width}×${height}: the ring screen fits, every control pressable and named; 다른 기기 opens 내 기기 모두`, async ({ page }) => {
    const screen = await open(page, width, height);
    await expect(screen.getByRole('heading', { level: 1, name: '출근 준비' })).toBeFocused();
    await expect(screen.getByRole('button', { name: '끄기', exact: true })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    expect(await problems(page, '.ring4')).toEqual([]);
    const other = screen.getByRole('button', { name: '다른 기기' });
    await other.click();
    await expect(other).toHaveAttribute('aria-expanded', 'true');
    await screen.getByRole('radio', { name: '내 기기 모두' }).click();
    await expect(screen.locator('.ring-foot')).toContainText('내 기기 모두');
    expect(await problems(page, '.ring4')).toEqual([]);
    // The sky covers the window at any scroll; the screen's own scroll reaches its last line.
    const last = screen.locator('.ring-backup');
    await last.scrollIntoViewIfNeeded();
    await expect(last).toBeInViewport();
  });
}

test('motion: the sky brightens, the sun rises and 끄기 breathes; with motion reduced all three are still', async ({ page }) => {
  const screen = await open(page, 1440);
  const anim = () => screen.evaluate((dlg) => {
    const root = dlg.closest('.ring4')!;
    const of = (sel: string) => { const s = getComputedStyle(root.querySelector(sel)!); return `${s.animationName} ${s.animationDuration}`; };
    return { dawn: of('.ring-dawn'), sun: of('.ring-sun'), stop: of('.ring-stop') };
  });
  expect(await anim()).toEqual({ dawn: 'ring4Dawn 24s', sun: 'ring4Sun 14s', stop: 'ring4Breathe 2.4s' });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  expect(await anim()).toEqual({ dawn: 'ring4Dawn 0.001s', sun: 'ring4Sun 0.001s', stop: 'ring4Breathe 0s' });
  // At its end at once: the dawn at its most, the sun risen.
  await page.waitForTimeout(100);
  const settled = await screen.evaluate((dlg) => {
    const root = dlg.closest('.ring4')!;
    return { dawn: getComputedStyle(root.querySelector('.ring-dawn')!).opacity, sun: getComputedStyle(root.querySelector('.ring-sun')!).opacity };
  });
  expect(settled).toEqual({ dawn: '0.35', sun: '1' });
});

test('keyboard: Tab stays in the ring screen, Esc does nothing, the scope radios move with the arrows; 끄기 closes it', async ({ page }) => {
  const screen = await open(page, 1440);
  for (let i = 0; i < 12; i++) {
    await page.keyboard.press('Tab');
    expect(await page.evaluate(() => !!document.activeElement?.closest('.ring4'))).toBe(true);
  }
  await page.keyboard.press('Escape');
  await expect(screen).toBeVisible();
  await screen.getByRole('button', { name: '다른 기기' }).click();
  await screen.getByRole('radio', { name: '이 브라우저만' }).focus();
  await page.keyboard.press('ArrowDown');
  await expect(screen.getByRole('radio', { name: '내 기기 모두' })).toBeFocused();
  await expect(screen.getByRole('radio', { name: '내 기기 모두' })).toHaveAttribute('aria-checked', 'true');
  await page.keyboard.press('ArrowUp');
  await expect(screen.getByRole('radio', { name: '이 브라우저만' })).toHaveAttribute('aria-checked', 'true');
  await screen.getByRole('button', { name: '끄기', exact: true }).click({ force: true }); // v4's breathes: never “stable” to Playwright
  await expect(screen).toBeHidden();
  await expect(page.getByText(/이 브라우저에서 해제했어요/)).toBeVisible();
});
