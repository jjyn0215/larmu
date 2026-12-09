import { writeFileSync, mkdirSync } from 'node:fs';
import { person, RUN, sid, signIn, test } from './support';

/* Not a check: the pages' accessibility trees (names and roles) as the flows' map. */
test('explore: aria trees of every page', async ({ browser, ev }) => {
  const dir = `${RUN}/explore`; mkdirSync(dir, { recursive: true });
  const dump = async (page: import('@playwright/test').Page, name: string) => {
    writeFileSync(`${dir}/${name}.yml`, await page.locator('body').ariaSnapshot());
    await ev.shot(page, name, { fullPage: true });
  };
  const p = await person(browser, ev, sid('explorer'), '탐험가');
  await p.page.goto('/login');
  await p.page.getByRole('button', { name: /Google/ }).waitFor();
  await dump(p.page, 'login');
  await signIn(p, ev);
  for (const path of ['/schedules', '/schedules?view=calendar', '/groups', '/devices', '/account']) {
    await p.page.goto(path);
    await p.page.locator('#main h1').waitFor();
    await p.page.waitForTimeout(1500);
    await dump(p.page, path.replace(/[/?=]/g, '_'));
  }
  await p.page.goto('/schedules');
  await p.page.getByRole('button', { name: '새 개인 일정' }).first().click();
  await p.page.waitForTimeout(1000);
  await dump(p.page, 'peek-new');
});
