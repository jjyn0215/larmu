import { group, groupAlarm, invite, join, rule } from './seed';
import { expect, person, Phone, sid, signIn, test } from './support';

/* F27: remote dismiss consent (turned on by the phone) revoked on the web; turning participation off revokes it too. P02: the invite page and a changed #token. */
test('F27 원격 해제 받기: 휴대폰에서 켬 → 웹 피크 고급 설정에서 끄기, 참여 끄기', async ({ browser, ev }) => {
  const owner = await Phone.enrolled(sid('cowner'), '동의오너');
  const member = await Phone.enrolled(sid('cmember'), '동의멤버');
  const g = await group(owner, '동의 시험', 3);
  await join(member, await invite(owner, g));
  const alarmId = await groupAlarm(owner, g, '동의 알람', rule('06:00', 0b0011111));
  // The app's way: join first, then the two-step consent (a second write on the new revision).
  const body = (optedIn: boolean, consent: boolean, rev: unknown) => ({ optedIn, snoozeMinutes: 5, dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES',
    allowRemoteDismiss: consent, allowRemoteSnooze: consent, baseRevision: rev, consentConfirmed: consent });
  const first = await member.send('PUT', `alarms/${alarmId}/participation`, body(true, false, '0'));
  ev.note(`phone: join: ${first.status} ${JSON.stringify(first.body).slice(0, 160)}`);
  const put = await member.send('PUT', `alarms/${alarmId}/participation`, body(true, true, first.body?.revision ?? '1'));
  ev.note(`phone: opted in with remote dismiss+snooze: ${put.status} ${JSON.stringify(put.body).slice(0, 200)}`);
  const p = await person(browser, ev, sid('cmember'), '동의멤버');
  await signIn(p, ev);
  await p.page.goto(`/schedules?peek=${alarmId}`);
  const peek = p.page.getByRole('region', { name: '일정 사이드 피크' });
  await expect(peek).toBeVisible();
  await peek.getByRole('button', { name: '고급 설정' }).or(peek.getByText('고급 설정')).first().click();
  await p.page.waitForTimeout(800);
  await ev.shot(p.page, 'advanced-open', { fullPage: true });
  ev.note(`advanced: ${(await peek.innerText()).replace(/\s+/g, ' ').slice(0, 600)}`);
  const off = p.page.getByRole('button', { name: /원격 해제 받기 허용 끄기/ });
  ev.note(`revoke buttons: ${await p.page.getByRole('button', { name: /허용 끄기/ }).count()}`);
  if (await off.count()) {
    await off.click();
    await p.page.waitForTimeout(2000);
    ev.note(`revoke toast: ${await p.page.getByRole('status').allInnerTexts()}`);
    await ev.shot(p.page, 'revoked', { fullPage: true });
    ev.note(`API after revoke: ${JSON.stringify((await member.get(`alarms/${alarmId}`)).body?.participation)}`);
  }
  // Participation off: the remote snooze consent goes too (PRD 참여).
  await peek.getByRole('switch', { name: /동의 알람 내 참여/ }).click();
  await p.page.waitForTimeout(2000);
  ev.note(`join off toast: ${await p.page.getByRole('status').allInnerTexts()}`);
  ev.note(`API after join off: ${JSON.stringify((await member.get(`alarms/${alarmId}`)).body?.participation)}`);
  await ev.shot(p.page, 'join-off', { fullPage: true });
  await p.context.close();
});

test('P02 초대 페이지: 같은 탭에서 주소의 #토큰만 바뀌면', async ({ browser, ev }) => {
  const owner = await Phone.enrolled(sid('cowner'), '동의오너');
  const g = await group(owner, '해시 시험', 5);
  const token = await invite(owner, g);
  const p = await person(browser, ev, sid('hashguest'), '해시손님');
  await signIn(p, ev);
  await p.page.goto(`/invite#${token}`);
  await p.page.waitForTimeout(2000);
  ev.note(`valid: ${(await p.page.locator('#main').innerText()).replace(/\s+/g, ' ').slice(0, 200)}`);
  await p.page.evaluate(() => { location.hash = '#not-a-token'; });
  await p.page.waitForTimeout(2000);
  ev.note(`after hash change (same document): url=${p.page.url()} text=${(await p.page.locator('#main').innerText()).replace(/\s+/g, ' ').slice(0, 200)}`);
  await ev.shot(p.page, 'hash-changed');
  await p.page.reload();
  await p.page.waitForTimeout(2000);
  ev.note(`after reload: url=${p.page.url()} text=${(await p.page.locator('#main').innerText()).replace(/\s+/g, ' ').slice(0, 200)}`);
  await p.context.close();
});
