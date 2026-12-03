import { expect, test, type Page } from '@playwright/test';

/*
 * Web v2 step 6 in a real browser (design/web-v2 문제 9·10, 일정 피크 “이탈 확인”): the peek asks before its changes are lost —
 * closing it, a link, the browser's Back — and keeps everything when the person keeps editing; missed alarms in one band;
 * offline and the server's trouble said where they matter; an unusable invite link says what next.
 */
const RING_USER = '00000000-0000-4000-8000-00000000a11c';

async function editPeek(page: Page) {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/schedules?mock=1');
  await page.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }).click();
  const peek = page.getByRole('region', { name: '일정 사이드 피크' });
  await peek.getByRole('textbox', { name: '이름' }).fill('일찍 출근');
  return peek;
}
const asked = (page: Page) => page.getByRole('alertdialog', { name: '저장하지 않은 변경이 있어요' });

test('1440px: a link with unsaved changes asks; “계속 편집” keeps the text and gives focus back to the link', async ({ page }) => {
  const peek = await editPeek(page);
  const link = page.getByRole('navigation', { name: '관리 메뉴' }).getByRole('link', { name: '기기' });
  await link.click();
  await expect(asked(page)).toBeVisible();
  await expect(asked(page).getByRole('button', { name: '계속 편집' })).toBeFocused(); // the safe choice first
  await page.keyboard.press('Escape'); // Esc = keep editing
  await expect(asked(page)).toHaveCount(0);
  await expect(link).toBeFocused();
  expect(new URL(page.url()).pathname).toBe('/schedules');
  await expect(peek.getByRole('textbox', { name: '이름' })).toHaveValue('일찍 출근');
  // Now going: the devices page.
  await link.click();
  await asked(page).getByRole('button', { name: '변경 버리기' }).click();
  await expect(page).toHaveURL(/\/devices/);
  await expect(page.getByRole('heading', { level: 1, name: '기기' })).toBeVisible();
});

test('1440px: the browser’s Back with unsaved changes asks; “변경 버리기” goes back and the peek closes', async ({ page }) => {
  const peek = await editPeek(page);
  await page.goBack();
  await expect(asked(page)).toBeVisible();
  expect(new URL(page.url()).searchParams.get('peek')).not.toBeNull(); // the address came back
  await asked(page).getByRole('button', { name: '계속 편집' }).click();
  await expect(peek.getByRole('textbox', { name: '이름' })).toHaveValue('일찍 출근');
  await page.goBack();
  await asked(page).getByRole('button', { name: '변경 버리기' }).click();
  await expect(peek).toHaveCount(0);
  expect(new URL(page.url()).searchParams.get('peek')).toBeNull();
});

test('1440px: Forward with unsaved changes asks without reordering the history; kept, Forward asks again; gone, Back is one step each (review)', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/schedules?mock=1');
  await page.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }).click();
  const peekUrl = page.url();
  await page.getByRole('navigation', { name: '관리 메뉴' }).getByRole('link', { name: '그룹' }).click(); // nothing changed: no question
  await expect(page.getByRole('heading', { level: 1, name: '그룹' })).toBeVisible();
  await page.evaluate(() => history.back());
  const peek = page.getByRole('region', { name: '일정 사이드 피크' });
  await peek.getByRole('textbox', { name: '이름' }).fill('일찍 출근');
  const length = await page.evaluate(() => history.length);
  await page.evaluate(() => history.forward());
  await expect(asked(page)).toBeVisible();
  await expect.poll(() => page.url()).toBe(peekUrl);
  await asked(page).getByRole('button', { name: '계속 편집' }).click();
  await expect(peek.getByRole('textbox', { name: '이름' })).toHaveValue('일찍 출근');
  expect(await page.evaluate(() => history.length)).toBe(length); // no entry added
  await page.evaluate(() => history.forward()); // the groups entry is still ahead
  await expect(asked(page)).toBeVisible();
  await asked(page).getByRole('button', { name: '변경 버리기' }).click();
  await expect(page.getByRole('heading', { level: 1, name: '그룹' })).toBeVisible();
  await page.evaluate(() => history.back());
  await expect.poll(() => page.url()).toBe(peekUrl); // the peek's entry, once
  await page.evaluate(() => history.back());
  await expect.poll(() => new URL(page.url()).searchParams.get('peek')).toBeNull();
  expect(new URL(page.url()).pathname).toBe('/schedules');
});

test('1440px: the peek’s close with unsaved changes asks; discarded, focus goes back to the alarm’s row', async ({ page }) => {
  const peek = await editPeek(page);
  await peek.getByRole('button', { name: /닫기/ }).first().click();
  await asked(page).getByRole('button', { name: '변경 버리기' }).click();
  await expect(peek).toHaveCount(0);
  await expect(page.getByRole('button', { name: '출근 준비 사이드 피크로 열기' })).toBeFocused();
  // Nothing changed: it closes at once.
  await page.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }).click();
  await page.getByRole('region', { name: '일정 사이드 피크' }).getByRole('button', { name: /닫기/ }).first().click();
  await expect(asked(page)).toHaveCount(0);
  await expect(page.getByRole('region', { name: '일정 사이드 피크' })).toHaveCount(0);
});

test('900px (a drawer peek): Esc with unsaved changes asks; Esc again keeps editing with focus back in the peek', async ({ page }) => {
  await page.setViewportSize({ width: 900, height: 1000 });
  await page.goto('/schedules?mock=1');
  await page.getByRole('button', { name: '출근 준비 사이드 피크로 열기' }).click();
  const peek = page.locator('.peek[data-mode="drawer"]'); // its name follows the title being edited
  await page.waitForTimeout(400);
  const name = peek.getByRole('textbox', { name: '이름' });
  await name.fill('일찍 출근');
  await page.keyboard.press('Escape');
  await expect(asked(page)).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(asked(page)).toHaveCount(0);
  await expect(peek).toBeVisible();
  await expect(name).toBeFocused();
});

test('missed alarms: one band — “보기” lists them with why, “닫기” acknowledges them', async ({ page, context }) => {
  await context.grantPermissions(['notifications']);
  await context.addInitScript((user) => { localStorage.setItem(`larmu.ring.on.${user}`, '1'); }, RING_USER);
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto(`/groups?mock=e2e&ringAt=${Date.now() - 20 * 60_000}`);
  const band = page.locator('.missed-band');
  await expect(band).toContainText('이 브라우저에서 놓친 알람 1개');
  const show = band.getByRole('button', { name: '보기' });
  await expect(band.locator('.missed-list')).toBeHidden();
  await show.click();
  await expect(band.locator('.missed-list')).toBeVisible();
  await expect(band.getByRole('button', { name: '접기' })).toHaveAttribute('aria-expanded', 'true');
  await expect(band).not.toContainText('탭이 멈춰 있었거나'); // web-simple: which and when
  await band.getByRole('button', { name: '닫기' }).click();
  await expect(band).toHaveCount(0);
});

test('offline: the band at the top while it lasts, gone once back online', async ({ page, context }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/groups?mock=1');
  await page.getByRole('heading', { level: 1 }).waitFor();
  await context.setOffline(true);
  await expect(page.getByText('오프라인이에요.')).toBeVisible();
  await context.setOffline(false);
  await expect(page.getByText('오프라인이에요.')).toHaveCount(0);
});

test('the server’s trouble: the list says so in its place, with “다시 시도”', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/devices?mock=down');
  const problem = page.getByRole('alert').filter({ hasText: '서버에 문제가 있어 불러오지 못했어요.' });
  await expect(problem).toBeVisible();
  await expect(problem.getByRole('button', { name: '다시 시도' })).toBeVisible();
});

test('an invite link that expired: why, ask the inviter for a new one, and back to the schedules', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/invite?mock=gone#e2e-token-0123456789');
  const box = page.locator('section', { has: page.getByRole('heading', { name: '이 초대 링크를 쓸 수 없어요' }) });
  await expect(box).toContainText('초대한 사람에게 새 링크를 요청해 주세요.');
  await box.getByRole('button', { name: '일정으로 돌아가기' }).click();
  await expect(page).toHaveURL(/\/schedules/);
});

test('sign out: the landing (a page of its own), not the sign-in page; “로그인” there leads to it', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/schedules?mock=1');
  await page.getByRole('button', { name: '지민 계정 메뉴' }).click();
  await page.getByRole('menuitem', { name: '로그아웃' }).click();
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByRole('heading', { level: 1, name: '그룹 알람 시간을 함께 정하세요' })).toBeVisible();
  await page.getByRole('banner').getByRole('link', { name: '로그인' }).click();
  await expect(page).toHaveURL(/\/login\?lang=ko$/);
  await expect(page.getByRole('button', { name: 'Google로 계속하기' })).toBeVisible();
});

test('the peek’s “켜기” (ringing here off): the devices page with the ringing setup already open', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/schedules?mock=1&peek=a0000000-0000-4000-8000-000000000001');
  await page.getByRole('region', { name: '일정 사이드 피크' }).getByRole('button', { name: '켜기' }).click();
  await expect(page.getByRole('alertdialog', { name: '보조 알람이에요' })).toBeVisible();
  await expect(page).toHaveURL(/\/devices$/);
});
