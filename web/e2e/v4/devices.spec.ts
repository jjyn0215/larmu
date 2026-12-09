import { devices, expect, test, type Page } from '@playwright/test';
import { problems } from '../layoutChecks';

/*
 * Web v4 V6 (docs/web-v4-plan.md 4.2, the v4 devices): the rings, this browser and the other devices at every width — fits,
 * 44 to press, named — the three steps of turning ringing on and signing another device out as B2 dialogs, and phone
 * browsers with no ringing setting at all (plan 5.2).
 */
const open = async (page: Page, width: number, height = 900) => {
  await page.context().grantPermissions(['notifications']);
  await page.setViewportSize({ width, height });
  await page.goto('/devices?mock=1&ui=v4');
  await page.getByRole('heading', { level: 1, name: '기기' }).waitFor();
  await page.waitForTimeout(300);
};

for (const width of [1440, 1024, 900, 600, 390, 360]) {
  test(`${width}px: the rings, this browser and the other devices fit, pressable and named`, async ({ page }) => {
    await open(page, width);
    await expect(page.getByRole('img', { name: '알람 받는 기기 2/3' })).toBeVisible();
    await expect(page.getByRole('img', { name: '웹 로그인 2/1' })).toBeVisible();
    const here = page.getByRole('region', { name: '이 브라우저' });
    await expect(here.getByRole('switch', { name: '이 브라우저에서 울리기' })).toBeVisible();
    await expect(page.getByRole('list', { name: '다른 기기' }).getByRole('listitem')).toHaveCount(4);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    expect(await problems(page)).toEqual([]);
  });
}

for (const width of [1440, 390]) {
  test(`${width}px: turning ringing on goes through three steps in a B2 dialog; signing out asks first`, async ({ page }) => {
    await open(page, width);
    await page.getByRole('region', { name: '이 브라우저' }).getByRole('switch', { name: '이 브라우저에서 울리기' }).click();
    const first = page.getByRole('alertdialog', { name: '보조 알람이에요' });
    await expect(first).toBeVisible();
    await expect(first).toContainText('1/3');
    expect(await problems(page, '.dlg')).toEqual([]);
    await first.getByRole('button', { name: '다음' }).click();
    const perm = page.getByRole('alertdialog', { name: '알림 허용' });
    await expect(perm).toContainText('2/3');
    await perm.getByRole('button', { name: '알림 허용하기' }).click();
    const sound = page.getByRole('alertdialog', { name: '소리 시험' });
    await expect(sound).toContainText('3/3');
    expect(await problems(page, '.dlg')).toEqual([]);
    await sound.getByRole('button', { name: '취소' }).click();
    await expect(sound).toHaveCount(0);
    await expect(page.getByRole('switch', { name: '이 브라우저에서 울리기' })).toHaveAttribute('aria-checked', 'false');
    await page.getByRole('button', { name: '회사 PC에서 로그아웃' }).click();
    const ask = page.getByRole('alertdialog', { name: '회사 PC에서 로그아웃할까요?' });
    await expect(ask).toBeVisible();
    expect(await problems(page, '.dlg')).toEqual([]);
    await ask.getByRole('button', { name: '취소' }).click();
    await expect(ask).toHaveCount(0);
    await expect(page.getByRole('button', { name: '회사 PC에서 로그아웃' })).toBeFocused();
  });
}

test('a phone browser: no ringing setting and no line about it; its devices still managed', async ({ browser }) => {
  const { defaultBrowserType: _engine, ...descriptor } = devices['Pixel 7'];
  const context = await browser.newContext({ ...descriptor, locale: 'ko-KR' });
  const page = await context.newPage();
  await page.goto('/devices?mock=1&ui=v4');
  await page.getByRole('heading', { level: 1, name: '기기' }).waitFor();
  const here = page.getByRole('region', { name: '이 브라우저' });
  await expect(here).toBeVisible();
  await expect(here.getByRole('switch')).toHaveCount(0);
  await expect(here.getByText('이 브라우저에서 울리기')).toHaveCount(0);
  await expect(page.getByText('휴대폰이나 태블릿 브라우저에서는 울리지 않아요')).toHaveCount(0);
  await expect(page.getByRole('switch', { name: 'Galaxy S24 알람 받기' })).toBeVisible();
  expect(await problems(page)).toEqual([]);
  await context.close();
});
