import { expect, person, sid, signIn, test } from './support';

/* Repro: day buttons in the new-schedule peek (pressed state after clicks, with and without waits, keyboard). */
test('P01 새 일정 피크의 반복 요일 버튼', async ({ browser, ev }) => {
  const p = await person(browser, ev, sid('days'), '요일');
  await signIn(p, ev);
  await p.page.goto('/schedules?peek=new');
  const peek = p.page.getByRole('region', { name: '일정 사이드 피크' });
  await expect(peek).toBeVisible();
  const mon = peek.getByRole('button', { name: '월요일' });
  ev.note(`mon before: pressed=${await mon.getAttribute('aria-pressed')} disabled=${await mon.isDisabled()}`);
  await mon.click();
  await p.page.waitForTimeout(500);
  ev.note(`mon after 1 click (untouched form): pressed=${await mon.getAttribute('aria-pressed')} sub=${await peek.locator('.sub').first().innerText()}`);
  await peek.getByRole('textbox', { name: '이름' }).fill('요일 시험');
  await p.page.waitForTimeout(300);
  const tue = peek.getByRole('button', { name: '화요일' });
  await tue.click();
  await p.page.waitForTimeout(500);
  ev.note(`after name + tue: mon=${await mon.getAttribute('aria-pressed')} tue=${await tue.getAttribute('aria-pressed')} sub=${await peek.locator('.sub').first().innerText()}`);
  await peek.getByRole('combobox', { name: '시', exact: true }).selectOption('6');
  await p.page.waitForTimeout(300);
  const wed = peek.getByRole('button', { name: '수요일' });
  await wed.click();
  await p.page.waitForTimeout(500);
  ev.note(`after hour + wed: mon=${await mon.getAttribute('aria-pressed')} tue=${await tue.getAttribute('aria-pressed')} wed=${await wed.getAttribute('aria-pressed')} sub=${await peek.locator('.sub').first().innerText()}`);
  await wed.focus();
  await p.page.keyboard.press('Space');
  await p.page.waitForTimeout(500);
  ev.note(`wed after Space: ${await wed.getAttribute('aria-pressed')}`);
  const box = await mon.boundingBox();
  const hit = await p.page.evaluate(([x, y]) => { const e = document.elementFromPoint(x, y); return e ? `${e.tagName}.${e.className} ${e.getAttribute('aria-label') ?? ''}` : 'none'; }, [box!.x + box!.width / 2, box!.y + box!.height / 2]);
  ev.note(`element at mon's center: ${hit}`);
  await ev.shot(p.page, 'days');
  await p.context.close();
});
