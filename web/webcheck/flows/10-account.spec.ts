import { axe, expect, loginBudget, pageProblems, person, Phone, saveState, sid, signIn, test } from './support';

/*
 * F01–F05: sign-up, sign-out, sign in again, Google cancelled, the one-web-session limit (another browser's sign-in signs
 * this one out), and the session ended elsewhere (the phone signs the web out). People are browser contexts.
 */
test.describe.configure({ mode: 'default' });

test('F01 가입: Google → 이름 확인 → 계정 만들기 → 일정', async ({ browser, ev }) => {
  const p = await person(browser, ev, sid('alice'), '앨리스');
  await p.page.goto('/login');
  await expect(p.page.getByRole('heading', { level: 1 })).toHaveText('Larmu 로그인');
  await ev.shot(p.page, 'login');
  ev.note(`login axe: ${(await axe(p.page, ev, 'login')).map((v) => v.id).join(',')}`);
  await loginBudget(2);
  await p.page.getByRole('button', { name: /Google/ }).click();
  const name = p.page.getByRole('textbox');
  await expect(name).toBeVisible({ timeout: 20_000 });
  await ev.shot(p.page, 'signup');
  ev.note(`signup prefilled name: "${await name.inputValue()}"`);
  ev.note(`signup axe: ${(await axe(p.page, ev, 'signup')).map((v) => v.id).join(',')}`);
  await name.fill('앨리스');
  await p.page.getByRole('button', { name: '계정 만들기' }).click();
  await expect(p.page.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible({ timeout: 20_000 });
  await saveState(p);
  await expect(p.page).toHaveURL(/\/schedules/);
  await expect(p.page.locator('#main h1')).toBeVisible();
  await ev.shot(p.page, 'first-schedules');
  ev.note(`problems: ${JSON.stringify(await pageProblems(p.page))}`);
  await p.context.close();
});

test('F02 로그아웃 → 랜딩, F03 다시 로그인(가입 단계 없음)', async ({ browser, ev }) => {
  const p = await person(browser, ev, sid('alice'), '앨리스');
  await signIn(p, ev);
  await p.page.getByRole('button', { name: '로그아웃' }).first().click();
  await p.page.waitForURL((u) => u.pathname === '/' || u.pathname === '/login', { timeout: 15_000 });
  ev.note(`after sign-out: ${p.page.url()}`);
  await ev.shot(p.page, 'after-signout');
  // The session cookie is gone: the app asks to sign in again.
  await p.page.goto('/schedules');
  await expect(p.page.getByRole('button', { name: /Google/ })).toBeVisible({ timeout: 15_000 });
  await p.page.getByRole('button', { name: /Google/ }).click();
  await expect(p.page.getByRole('navigation', { name: '관리 메뉴' })).toBeVisible({ timeout: 20_000 });
  await expect(p.page.getByRole('textbox', { name: /이름/ })).toHaveCount(0);
  await expect(p.page).toHaveURL(/\/schedules/);
  await ev.shot(p.page, 'signed-in-again');
  await p.context.close();
});

test('F04 Google 창을 닫음(취소), 네트워크 실패: 로그인 화면에 남고 이유가 보임', async ({ browser, ev }) => {
  const p = await person(browser, ev, sid('alice'), '앨리스');
  await p.page.goto('/login');
  await p.page.evaluate(() => localStorage.setItem('webcheck:google', 'cancel'));
  await p.page.getByRole('button', { name: /Google/ }).click();
  await p.page.waitForTimeout(2500);
  await expect(p.page.getByRole('button', { name: /Google/ })).toBeVisible();
  ev.note(`cancel notice: "${await p.page.locator('.notice-line').allInnerTexts()}"`);
  await ev.shot(p.page, 'cancelled');
  await p.page.evaluate(() => localStorage.setItem('webcheck:google', 'fail'));
  await p.page.getByRole('button', { name: /Google/ }).click();
  await p.page.waitForTimeout(2500);
  ev.note(`network notice: "${await p.page.locator('.notice-line').allInnerTexts()}"`);
  await ev.shot(p.page, 'network');
  await p.context.close();
});

test('F05 웹 로그인 한도: 다른 브라우저에서 로그인하면 이전 브라우저는 로그아웃(이유 안내)', async ({ browser, ev }) => {
  const a = await person(browser, ev, sid('alice'), '앨리스');
  await signIn(a, ev);
  const b = await person(browser, ev, sid('alice'), '앨리스', { fresh: true });
  await signIn(b, ev, { fresh: true });
  await ev.shot(b.page, 'second-browser');
  // The first browser learns it from its event stream or its next request (no reload: a reload loses the reason).
  await a.page.waitForTimeout(5000);
  await ev.shot(a.page, 'first-browser-idle');
  ev.note(`first browser idle 5 s: dialogs=${await a.page.getByRole('dialog').or(a.page.getByRole('alertdialog')).allInnerTexts()}`);
  await a.page.getByRole('link', { name: '그룹' }).click();
  await a.page.waitForTimeout(3000);
  await ev.shot(a.page, 'first-browser-after');
  ev.note(`first browser: url=${a.page.url()} dialogs=${await a.page.locator('[role=dialog], [role=alertdialog]').allInnerTexts()} alerts=${await a.page.getByRole('alert').allInnerTexts()}`);
  await a.context.close();
  await b.context.close();
});

test('F06 다른 기기(휴대폰)에서 웹 세션을 로그아웃: 웹은 이유를 보여 주고 랜딩으로', async ({ browser, ev }) => {
  const phone = await Phone.enrolled(sid('alice'), '앨리스');
  const a = await person(browser, ev, sid('alice'), '앨리스');
  await signIn(a, ev);
  const devices = await phone.get('devices');
  ev.note(`devices seen by the phone: ${JSON.stringify(devices.body).slice(0, 400)}`);
  const web = (devices.body?.devices ?? devices.body ?? []).find((d: { platform: string }) => d.platform === 'WEB');
  if (!web) { ev.note('no WEB device row in GET /devices'); return; }
  const r = await phone.send('DELETE', `devices/${web.deviceId}`);
  ev.note(`phone removes the web row: ${r.status}`);
  await a.page.waitForTimeout(4000);
  await ev.shot(a.page, 'after-remote-signout-wait');
  ev.note(`dialog without any action: ${(await a.page.getByRole('dialog').or(a.page.getByRole('alertdialog')).allInnerTexts()).join(' / ').replace(/\s+/g, ' ')}`);
  await a.page.getByRole('link', { name: '그룹' }).first().click({ timeout: 3000 }).catch(() => {});
  await a.page.waitForTimeout(3000);
  await ev.shot(a.page, 'after-remote-signout-click');
  ev.note(`web after remote sign-out: url=${a.page.url()} dialogs=${(await a.page.getByRole('dialog').or(a.page.getByRole('alertdialog')).allInnerTexts()).join(' / ').replace(/\s+/g, ' ')}`);
  await a.context.close();
});
