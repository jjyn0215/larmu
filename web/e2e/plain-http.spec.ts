import { chromium, expect, test } from '@playwright/test';

/*
 * The deployment is plain HTTP inside Tailscale until https://larmu.app (I4): not a secure context. A host name mapped to this
 * machine's loopback is such an origin (only `localhost` and loopback addresses count as trustworthy by name), so the dev
 * server is asked for as http://larmu.test (playwright.config.ts lets Vite answer that name).
 */
test('plain HTTP: writes go out (keys without crypto.randomUUID); ringing here is not offered and says why', async () => {
  const browser = await chromium.launch({ channel: 'chrome', headless: true, args: ['--host-resolver-rules=MAP larmu.test 127.0.0.1'] });
  try {
    const page = await (await browser.newContext({ locale: 'ko-KR' })).newPage();
    const errors: string[] = [];
    page.on('pageerror', (e) => errors.push(String(e)));
    await page.goto('http://larmu.test:5199/devices?mock=1');
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
    expect(await page.evaluate(() => [isSecureContext, typeof crypto.randomUUID, 'locks' in navigator, Notification.permission]))
      .toEqual([false, 'undefined', false, 'denied']);
    // The app's own key generator, on this origin (the dev server serves the module).
    const key = await page.evaluate(async () => (await import('/src/api/client.ts' as string)).newIdempotencyKey() as string);
    expect(key).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
    // The one short line (web-simple).
    await expect(page.getByText('이 주소에선 보조 울림을 켤 수 없어요.')).toBeVisible();
    await expect(page.getByText('이 주소는 HTTPS가 아니어서')).toHaveCount(0); // web-simple: the one line, no fine print
    await expect(page.getByRole('switch', { name: /이 브라우저에서 울리기/ })).toHaveCount(0);
    // A write: signing out (POST /sessions/revoke, made with a new Idempotency-Key) goes through; then the landing (web-simple).
    await page.getByRole('button', { name: '지민 계정 메뉴' }).click();
    await page.getByRole('menuitem', { name: '로그아웃' }).click();
    await expect(page).toHaveURL('http://larmu.test:5199/');
    await expect(page.getByRole('heading', { level: 1, name: '그룹 알람 시간을 함께 정하세요' })).toBeVisible();
    expect(errors).toEqual([]);
  } finally {
    await browser.close();
  }
});
