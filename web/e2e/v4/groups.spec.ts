import { expect, test, type Page } from '@playwright/test';
import { problems } from '../layoutChecks';

/*
 * Web v4 V5 (docs/web-v4-plan.md 4.2, the v4 groups and invite pages): the list and one group at every width — fits, 44 to
 * press, named — each tab, the role picker as a popover or a bottom sheet, leaving from the group's menu, a new invite link,
 * Back from a group to the list; the invite page signed in.
 */
const G1 = '00000000-0000-4000-8000-000000000001';
const open = async (page: Page, width: number, path = '/groups', height = 900) => {
  await page.setViewportSize({ width, height });
  await page.goto(`${path}${path.includes('?') ? '&' : '?'}mock=1&ui=v4`);
  await page.getByRole('heading', { level: 1 }).waitFor();
  await page.waitForTimeout(300);
};

for (const width of [1440, 1024, 900, 600, 390, 360]) {
  test(`${width}px: the list and each tab of a group fit, pressable and named`, async ({ page }) => {
    await open(page, width);
    await expect(page.getByRole('list', { name: '그룹' })).toBeVisible();
    expect(await problems(page)).toEqual([]);
    await page.getByRole('list', { name: '그룹' }).getByRole('button').first().click();
    await expect(page.getByRole('heading', { level: 1, name: '우리 가족' })).toBeVisible();
    for (const tab of ['현황', '멤버와 권한', '초대 링크', '알람']) {
      await page.getByRole('tab', { name: tab }).click();
      await expect(page.getByRole('tab', { name: tab })).toHaveAttribute('aria-selected', 'true');
      await page.waitForTimeout(250);
      expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
      expect(await problems(page), tab).toEqual([]);
    }
  });
}

test('a group opened from the list: Back goes to the list; the tab in the address', async ({ page }) => {
  await open(page, 1440);
  await page.getByRole('list', { name: '그룹' }).getByRole('button', { name: /우리 가족/ }).click();
  await expect(page).toHaveURL(new RegExp(`g=${G1}`));
  await page.getByRole('tab', { name: '알람' }).click();
  await expect(page).toHaveURL(/tab=alarms/);
  await page.goBack();
  await expect(page.getByRole('list', { name: '그룹' })).toBeVisible();
});

for (const width of [1440, 390]) {
  test(`${width}px: the owner changes a role from its picker (${width < 600 ? 'a bottom sheet' : 'a popover'}); leaving starts from the group's menu`, async ({ page }) => {
    await open(page, width, `/groups?g=${G1}&tab=members`);
    const list = page.getByRole('list', { name: '멤버와 권한' });
    await list.getByRole('button', { name: /^민아 역할/ }).click();
    if (width < 600) await expect(page.getByRole('dialog', { name: /민아 역할/ })).toBeVisible();
    await page.getByRole('option', { name: '관리자' }).click();
    await expect(page.getByText('민아님을 관리자(으)로 바꿨어요')).toBeVisible();
    await page.getByRole('button', { name: '우리 가족 더 보기' }).click();
    await page.getByRole('menuitem', { name: '그룹 나가기' }).click();
    const ask = page.getByRole('alertdialog', { name: '소유자로 나가기' });
    await expect(ask).toBeVisible();
    expect(await problems(page, '.dlg')).toEqual([]);
    await ask.getByRole('button', { name: '취소' }).click();
    await expect(ask).toHaveCount(0);
  });
}

test('a new invite link is shown once with its copy button', async ({ page, context }) => {
  await context.grantPermissions(['clipboard-read', 'clipboard-write']);
  await open(page, 1440, `/groups?g=${G1}&tab=invites`);
  await page.getByRole('button', { name: '초대 링크 만들기' }).click();
  await expect(page.getByLabel('초대 링크 주소')).toContainText('https://larmu.app/invite#');
  await page.getByRole('button', { name: '링크 복사' }).click();
  await expect(page.getByText('링크를 복사했어요')).toBeVisible();
});

for (const width of [1440, 390]) {
  test(`${width}px: the invite page signed in — the group, join opens it`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/invite?mock=1&ui=v4#e2e-token-0123456789');
    const card = page.locator('.inv-card');
    await expect(card.getByRole('heading', { level: 2 })).toBeVisible();
    expect(new URL(page.url()).hash).toBe('');
    expect(await problems(page)).toEqual([]);
    await card.getByRole('button', { name: '가입하기' }).click();
    await expect(page).toHaveURL(/\/groups\?g=/);
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  });
}

// V5 review.
test('[P2-2] keyboard: Enter on a group puts focus on its heading; the back button and the browser’s Back put it on that row; tabs point only at the panel shown', async ({ page }) => {
  await open(page, 1440);
  const row = page.getByRole('list', { name: '그룹' }).getByRole('button', { name: /새벽 스터디/ });
  await row.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { level: 1, name: '새벽 스터디' })).toBeFocused();
  const dangling = await page.evaluate(() => [...document.querySelectorAll('[role="tab"][aria-controls]')]
    .filter((x) => !document.getElementById(x.getAttribute('aria-controls')!)).map((x) => x.textContent));
  expect(dangling).toEqual([]);
  expect(await page.locator('[role="tab"][aria-controls]').count()).toBe(1);
  await page.getByRole('button', { name: '그룹' }).focus();
  await page.keyboard.press('Enter');
  await expect(row).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { level: 1, name: '새벽 스터디' })).toBeFocused();
  await page.goBack();
  await expect(row).toBeFocused();
});

test('[P2-1] from a group I manage on its invite links to a group I do not: its status shows and the address drops the tab', async ({ page }) => {
  await open(page, 1440, `/groups?g=${G1}&tab=invites`);
  await expect(page.getByRole('button', { name: '초대 링크 만들기' })).toBeVisible();
  await page.getByRole('button', { name: '그룹' }).click();
  await page.getByRole('list', { name: '그룹' }).getByRole('button', { name: /새벽 스터디/ }).click();
  await expect(page.getByRole('tab', { name: '현황' })).toHaveAttribute('aria-selected', 'true');
  await expect(page).not.toHaveURL(/tab=invites/);
  await expect(page.getByRole('tabpanel')).not.toContainText('불러오는 중');
});
