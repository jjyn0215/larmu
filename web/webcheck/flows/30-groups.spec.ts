import { writeFileSync } from 'node:fs';
import { group, groupAlarm, rule } from './seed';
import { axe, expect, pageProblems, person, Phone, RUN, sid, signIn, test } from './support';

/*
 * F20–F27: groups (made through the API: the web makes none), invite links (create, copy, revoke), accepting signed out and
 * signed in, declining, roles, handing over ownership, participation, sharing, remote consent revoke, leaving/archive.
 */
test.describe.configure({ mode: 'serial' });

const OWNER = sid('gowner'), BOB = sid('gbob'), CAROL = sid('gcarol');
const state: { groupId?: string; alarmId?: string; link?: string; link2?: string; revoked?: string } = {};

test('F20 그룹 없음 빈 상태, 그룹은 웹에서 만들 수 있는가', async ({ browser, ev }) => {
  const p = await person(browser, ev, OWNER, '오너');
  await signIn(p, ev);
  await p.page.goto('/groups');
  await p.page.waitForTimeout(1500);
  await ev.shot(p.page, 'no-groups');
  ev.note(`no-groups text: ${(await p.page.locator('#main').innerText()).replace(/\s+/g, ' ')}`);
  ev.note(`create-group buttons: ${await p.page.getByRole('button', { name: /그룹 만들기|새 그룹/ }).count()}`);
  await p.context.close();
  const phone = await Phone.enrolled(OWNER, '오너');
  state.groupId = await group(phone, '산악회', 4);
  state.alarmId = await groupAlarm(phone, state.groupId, '등산 출발', rule('05:30', 0b0100000));
  writeFileSync(`${RUN}/seed-groups.json`, JSON.stringify(state));
});

test('F21 초대 링크 만들기, 복사, 회수(소유자 웹)', async ({ browser, ev }) => {
  const p = await person(browser, ev, OWNER, '오너', { permissions: ['clipboard-read', 'clipboard-write'] });
  await signIn(p, ev);
  await p.page.goto('/groups');
  await p.page.getByRole('tab', { name: '멤버와 권한' }).click();
  await ev.shot(p.page, 'members-tab');
  const link = p.page.getByRole('textbox', { name: '초대 링크 주소' });
  // 1st link: copied, then revoked (it is the only one, so the revoke button is its own).
  await p.page.getByRole('button', { name: '초대 링크 만들기' }).click();
  await expect(link).toBeVisible();
  state.revoked = await link.inputValue();
  ev.note(`link 1: ${state.revoked.replace(/#.*/, '#<token>')}`);
  await p.page.getByRole('button', { name: '링크 복사' }).click();
  await p.page.waitForTimeout(500);
  const clip = await p.page.evaluate(() => navigator.clipboard.readText()).catch((e) => `clipboard error ${e}`);
  ev.note(`clipboard equals link: ${clip === state.revoked} toasts=${await p.page.getByRole('status').allInnerTexts()}`);
  await ev.shot(p.page, 'link-made');
  await p.page.getByRole('button', { name: /초대 링크 회수/ }).click();
  await p.page.waitForTimeout(1500);
  ev.note(`after revoke: ${(await p.page.locator('.invites').innerText()).replace(/\s+/g, ' ').slice(-200)} toasts=${await p.page.getByRole('status').allInnerTexts()}`);
  await ev.shot(p.page, 'revoked', { fullPage: true });
  // 2nd and 3rd: for bob and carol.
  for (const who of ['link', 'link2'] as const) {
    await p.page.getByRole('button', { name: '초대 링크 만들기' }).click();
    await p.page.waitForTimeout(800);
    state[who] = await link.inputValue();
  }
  ev.note(`links differ: ${new Set([state.revoked, state.link, state.link2]).size === 3}`);
  await ev.shot(p.page, 'three-links', { fullPage: true });
  ev.note(`members axe: ${(await axe(p.page, ev, 'members')).map((v) => `${v.id}(${v.impact})`).join(',')}`);
  writeFileSync(`${RUN}/seed-groups.json`, JSON.stringify(state));
  await p.context.close();
});

test('F22 초대 수락: 로그아웃 상태로 링크 열기 → 가입(새 계정) → 가입하기 → 그룹 열기', async ({ browser, ev }) => {
  const p = await person(browser, ev, BOB, '밥');
  const url = new URL(state.link!);
  await p.page.goto(`/invite${url.hash}`);
  await p.page.waitForTimeout(2000);
  await ev.shot(p.page, 'invite-signed-out');
  ev.note(`invite signed out: ${(await p.page.locator('body').innerText()).replace(/\s+/g, ' ').slice(0, 400)} url=${p.page.url()}`);
  await p.page.getByRole('button', { name: /Google/ }).click();
  const name = p.page.getByRole('textbox');
  await expect(name).toBeVisible({ timeout: 20_000 });
  await ev.shot(p.page, 'invite-signup');
  await name.fill('밥');
  await p.page.getByRole('button', { name: '계정 만들기' }).click();
  await p.page.waitForTimeout(3000);
  await ev.shot(p.page, 'invite-after-signup');
  ev.note(`after sign-up: url=${p.page.url()} text=${(await p.page.locator('#main').innerText().catch(() => '')).replace(/\s+/g, ' ').slice(0, 400)}`);
  const join = p.page.getByRole('button', { name: '가입하기' });
  if (await join.isVisible()) {
    await join.click();
    await p.page.waitForTimeout(2500);
  }
  await ev.shot(p.page, 'joined');
  ev.note(`joined: url=${p.page.url()} toasts=${await p.page.getByRole('status').allInnerTexts()}`);
  await p.context.close();
});

test('F23 초대: 로그인 상태에서 열기 → 거절, 회수된 링크, 다 쓴 링크, 잘못된 링크', async ({ browser, ev }) => {
  const p = await person(browser, ev, CAROL, '캐럴');
  await signIn(p, ev);
  await p.page.goto(`/invite${new URL(state.link2!).hash}`);
  await p.page.waitForTimeout(2000);
  await ev.shot(p.page, 'invite-signed-in');
  ev.note(`invite (signed in): ${(await p.page.locator('#main').innerText()).replace(/\s+/g, ' ').slice(0, 400)}`);
  ev.note(`invite axe: ${(await axe(p.page, ev, 'invite')).map((v) => `${v.id}(${v.impact})`).join(',')}`);
  if (!(await p.page.getByRole('button', { name: '거절' }).count())) { ev.note('no decline button: the link cannot be used'); await p.context.close(); return; }
  await p.page.getByRole('button', { name: '거절' }).click();
  await p.page.waitForTimeout(1500);
  ev.note(`declined: url=${p.page.url()} toasts=${await p.page.getByRole('status').allInnerTexts()}`);
  // The same link again (declining does not use it): join this time.
  await p.page.goto(`/invite${new URL(state.link2!).hash}`);
  await p.page.getByRole('button', { name: '가입하기' }).click();
  await p.page.waitForTimeout(2000);
  ev.note(`carol joined: url=${p.page.url()}`);
  // Used up (bob's, max 1), revoked and malformed links.
  await p.page.goto(`/invite${new URL(state.link!).hash}`);
  await p.page.waitForTimeout(2000);
  ev.note(`used-up link: ${(await p.page.locator('#main').innerText()).replace(/\s+/g, ' ').slice(0, 300)}`);
  await ev.shot(p.page, 'used-up');
  await p.page.goto(`/invite${new URL(state.revoked!).hash}`);
  await p.page.waitForTimeout(2000);
  ev.note(`revoked link: ${(await p.page.locator('#main').innerText()).replace(/\s+/g, ' ').slice(0, 300)}`);
  await ev.shot(p.page, 'revoked-link');
  await p.page.goto('/invite#not-a-token');
  await p.page.waitForTimeout(1500);
  ev.note(`bad link: ${(await p.page.locator('#main').innerText()).replace(/\s+/g, ' ').slice(0, 300)}`);
  await ev.shot(p.page, 'bad-link');
  await p.context.close();
});

test('F24 역할 바꾸기(멤버→관리자), 소유권 넘기기, 새 소유자 안내', async ({ browser, ev }) => {
  const o = await person(browser, ev, OWNER, '오너');
  await signIn(o, ev);
  await o.page.goto('/groups');
  await o.page.getByRole('tab', { name: '멤버와 권한' }).click();
  await o.page.waitForTimeout(1000);
  await ev.shot(o.page, 'members', { fullPage: true });
  await o.page.getByRole('button', { name: /밥 역할: 멤버/ }).click();
  await ev.shot(o.page, 'role-menu');
  await o.page.getByRole('menuitemradio', { name: /관리자/ }).click();
  await o.page.waitForTimeout(1500);
  ev.note(`role toast: ${await o.page.getByRole('status').allInnerTexts()}`);
  await ev.shot(o.page, 'role-changed');
  await o.page.getByRole('button', { name: /밥 역할: 관리자/ }).click();
  await o.page.getByRole('menuitemradio', { name: /소유자/ }).click();
  await o.page.waitForTimeout(500);
  await ev.shot(o.page, 'transfer-confirm');
  ev.note(`transfer dialog: ${(await o.page.getByRole('alertdialog').allInnerTexts()).join(' ').replace(/\s+/g, ' ')}`);
  await o.page.getByRole('button', { name: '넘기기' }).click();
  await o.page.waitForTimeout(2000);
  ev.note(`transfer toast: ${await o.page.getByRole('status').allInnerTexts()}`);
  await ev.shot(o.page, 'transferred', { fullPage: true });
  await o.context.close();
  const b = await person(browser, ev, BOB, '밥');
  await signIn(b, ev);
  await b.page.goto('/groups');
  await b.page.waitForTimeout(2500);
  await ev.shot(b.page, 'bob-new-owner');
  ev.note(`bob sees: ${(await b.page.locator('body').innerText()).replace(/\s+/g, ' ').slice(0, 500)}`);
  await b.context.close();
});

test('F25 참여 켜기, 응답 공개, 원격 동의(휴대폰에서 켬) → 웹에서 철회, 참여 끄면 동의도 철회', async ({ browser, ev }) => {
  const c = await person(browser, ev, CAROL, '캐럴');
  await signIn(c, ev);
  await c.page.goto('/groups');
  await c.page.getByRole('tab', { name: '알람' }).click();
  await c.page.waitForTimeout(1000);
  await ev.shot(c.page, 'alarms-tab');
  const join = c.page.getByRole('switch', { name: /등산 출발/ });
  ev.note(`join switch before: ${await join.isChecked()}`);
  await join.click();
  await c.page.waitForTimeout(2000);
  ev.note(`join toast: ${await c.page.getByRole('status').allInnerTexts()}, now=${await join.isChecked()}`);
  const share = c.page.getByRole('switch', { name: /공개/ });
  await share.click();
  await c.page.waitForTimeout(500);
  await ev.shot(c.page, 'share-ask');
  ev.note(`share dialog: ${(await c.page.getByRole('alertdialog').allInnerTexts()).join(' ').replace(/\s+/g, ' ')}`);
  await c.page.getByRole('button', { name: '공개하기' }).click();
  await c.page.waitForTimeout(1500);
  ev.note(`share now=${await share.isChecked()}`);
  // Remote dismiss consent: only the Android app turns it on (two steps there) — the phone does it through the API.
  const phone = await Phone.enrolled(CAROL, '캐럴');
  const cur = await phone.get(`alarms/${state.alarmId}`);
  const part = cur.body?.participation;
  ev.note(`participation via API: ${JSON.stringify(part)}`);
  const put = await phone.send('PUT', `alarms/${state.alarmId}/participation`, {
    optedIn: true, snoozeMinutes: part?.snoozeMinutes ?? 5, dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES',
    allowRemoteDismiss: true, allowRemoteSnooze: false, baseRevision: part?.revision ?? part?.participationRevision ?? 0, consentConfirmed: true,
  });
  ev.note(`phone grants remote dismiss: ${put.status} ${JSON.stringify(put.body).slice(0, 300)}`);
  await c.page.goto('/schedules');
  await c.page.getByRole('button', { name: /등산 출발 사이드 피크로 열기/ }).first().click();
  await c.page.waitForTimeout(1500);
  await ev.shot(c.page, 'peek-consent', { fullPage: true });
  const off = c.page.getByRole('button', { name: /원격 해제 받기 허용 끄기/ });
  ev.note(`revoke button: ${await off.count()}`);
  if (await off.count()) {
    await off.click();
    await c.page.waitForTimeout(2000);
    ev.note(`revoke toast: ${await c.page.getByRole('status').allInnerTexts()}`);
    await ev.shot(c.page, 'revoked');
    const after = await phone.get(`alarms/${state.alarmId}`);
    ev.note(`after revoke (API): ${JSON.stringify(after.body?.participation)}`);
  }
  await c.context.close();
});

test('F26 나가기, 보관: 웹에 수단이 있는지, 보관된 그룹 표시', async ({ browser, ev }) => {
  const c = await person(browser, ev, CAROL, '캐럴');
  await signIn(c, ev);
  await c.page.goto('/groups');
  await c.page.waitForTimeout(1500);
  ev.note(`leave/archive buttons: ${await c.page.getByRole('button', { name: /나가기|보관/ }).count()}`);
  await c.context.close();
  // The owner (bob) archives through the API (the app's way) and leaves; carol looks again.
  const bob = await Phone.enrolled(BOB, '밥');
  const r = await bob.send('DELETE', `groups/${state.groupId}/members/me?archive=true`);
  ev.note(`bob leaves with archive: ${r.status} ${JSON.stringify(r.body).slice(0, 200)}`);
  const c2 = await person(browser, ev, CAROL, '캐럴');
  await signIn(c2, ev);
  await c2.page.goto('/groups');
  await c2.page.waitForTimeout(2000);
  await ev.shot(c2.page, 'archived', { fullPage: true });
  ev.note(`archived view: ${(await c2.page.locator('#main').innerText()).replace(/\s+/g, ' ').slice(0, 500)}`);
  ev.note(`problems: ${JSON.stringify(await pageProblems(c2.page))}`);
  await c2.context.close();
});
