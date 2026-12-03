import { readFileSync } from 'node:fs';
import { group, invite, join } from './seed';
import { axe, expect, person, Phone, sid, signIn, test } from './support';

/* F50–F53: export (recent sign-in, the file), deletion with an owned group (successor), the signed-out end, signing in while deleting. */
test.describe.configure({ mode: 'default' });
const DOOMED = sid('doomed'), HEIR = sid('heir');

test('F50 내보내기: 최근 로그인 확인 → JSON 파일', async ({ browser, ev }) => {
  const p = await person(browser, ev, DOOMED, '떠날사람');
  await signIn(p, ev);
  await p.page.goto('/account');
  await p.page.waitForTimeout(1500);
  await ev.shot(p.page, 'account', { fullPage: true });
  ev.note(`account axe: ${(await axe(p.page, ev, 'account')).map((v) => `${v.id}(${v.impact})`).join(',')}`);
  const download = p.page.waitForEvent('download', { timeout: 60_000 }).catch(() => null);
  await p.page.getByRole('button', { name: 'JSON으로 내보내기' }).click();
  await p.page.waitForTimeout(800);
  await ev.shot(p.page, 'export-clicked');
  const reauth = p.page.getByRole('alertdialog');
  if (await reauth.count()) {
    ev.note(`reauth dialog: ${(await reauth.innerText()).replace(/\s+/g, ' ')}`);
    await ev.shot(p.page, 'reauth');
    await reauth.getByRole('button', { name: /이 계정으로 확인|Google/ }).first().click();
  }
  const file = await download;
  if (file) {
    const path = `${ev.dir}/export.json`;
    await file.saveAs(path);
    const body = readFileSync(path, 'utf8');
    ev.note(`export file ${file.suggestedFilename()} ${body.length} bytes, keys=${Object.keys(JSON.parse(body)).join(',')}`);
  } else ev.note('no download within 60 s');
  await p.page.waitForTimeout(1000);
  ev.note(`export state: ${(await p.page.locator('.export-state').allInnerTexts()).join(' ')}`);
  await ev.shot(p.page, 'exported');
  await p.context.close();
});

test('F51 계정 삭제: 소유 그룹의 승계자 고르기 → 재인증 → 삭제 진행 → 로그아웃 → 다시 로그인 거부', async ({ browser, ev }) => {
  const me = await Phone.enrolled(DOOMED, '떠날사람');
  const heir = await Phone.enrolled(HEIR, '물려받을사람');
  const g = await group(me, '떠나는 그룹', 1);
  await join(heir, await invite(me, g));
  const p = await person(browser, ev, DOOMED, '떠날사람');
  await signIn(p, ev);
  await p.page.goto('/account');
  await p.page.getByRole('button', { name: /계정 삭제/ }).first().click();
  await p.page.waitForTimeout(1500);
  await ev.shot(p.page, 'delete-open', { fullPage: true });
  ev.note(`delete panel: ${(await p.page.locator('.danger-zone').innerText()).replace(/\s+/g, ' ').slice(0, 700)}`);
  const picker = p.page.locator('.danger-zone select');
  if (await picker.count()) ev.note(`successor options: ${await picker.first().locator('option').allInnerTexts()}`);
  await p.page.getByRole('button', { name: 'Google로 다시 확인하고 삭제' }).click();
  await p.page.waitForTimeout(1000);
  const reauth = p.page.getByRole('alertdialog');
  if (await reauth.count()) { await ev.shot(p.page, 'delete-reauth'); await reauth.getByRole('button', { name: /이 계정으로 확인|Google/ }).first().click(); }
  await p.page.waitForTimeout(4000);
  await ev.shot(p.page, 'delete-started', { fullPage: true });
  ev.note(`after delete: url=${p.page.url()} text=${(await p.page.locator('body').innerText()).replace(/\s+/g, ' ').slice(0, 500)}`);
  const out = p.page.getByRole('button', { name: /확인하고 로그아웃|로그아웃/ });
  if (await out.count()) { await out.first().click(); await p.page.waitForTimeout(2000); }
  await ev.shot(p.page, 'signed-out');
  ev.note(`signed out at ${p.page.url()}`);
  ev.note(`heir's view of the group: ${JSON.stringify((await heir.get(`groups/${g}`)).body).slice(0, 400)}`);
  await p.page.goto('/login');
  await p.page.getByRole('button', { name: /Google/ }).click();
  await p.page.waitForTimeout(3000);
  await ev.shot(p.page, 'login-while-deleting');
  ev.note(`login while deleting: ${(await p.page.locator('body').innerText()).replace(/\s+/g, ' ').slice(0, 300)}`);
  await expect(p.page.getByRole('navigation', { name: /관리 메뉴/ })).toHaveCount(0);
  await p.context.close();
});
