import { expect, test } from '@playwright/test';

/*
 * The side peek's time in a real browser (user decision 2026-10-29): every minute 00–59 like the phone, and the native select's
 * type-ahead goes to the minute as it is typed (jsdom does not do type-ahead, so this is checked here).
 */
test('the minute select offers 00–59 and typing “3”,“7” lands on 37', async ({ page }) => {
  await page.goto('/schedules?mock=1');
  await page.getByRole('heading', { level: 1 }).waitFor();
  await page.getByRole('button', { name: '새 개인 일정' }).first().click();
  const peek = page.getByRole('region', { name: '일정 사이드 피크' });
  const minute = peek.getByRole('combobox', { name: '분' });
  await expect(minute.locator('option')).toHaveCount(60);
  await minute.focus();
  await page.keyboard.type('37');
  await expect(minute).toHaveValue('37');
  await page.keyboard.press('ArrowDown');
  await expect(minute).toHaveValue('38'); // one minute, not five
});

/*
 * Web v2 step 3 (design/web-v2 일정 목록·주간 보기·일정 피크) at the five design widths: the table's time, next ring and apply
 * state stay on one line from 900px and the panel never scrolls sideways; a narrow panel lists the schedules; the week shows seven
 * columns where they hold the names and a list of days below that; the peek sits beside the page where 400px leaves the table
 * readable (the page body from 980px), else it is a drawer, and a sheet on phones — the repeat days on one line in each.
 */
for (const width of [1440, 1200, 1024, 900]) {
  test(`${width}px: the schedule table — time, next ring and apply state on one line, nothing sideways`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/schedules?mock=1');
    const table = page.locator('table.sched-tbl');
    await expect(table.locator('tbody tr').first()).toBeVisible();
    await expect(table.getByText('적용됨').first()).toBeVisible(); // the apply states have been read
    // The next ring and apply state (3rd and 4th cells: time, name, next, apply, on, open): the lines their boxes sit on.
    const wrapped = await table.evaluate((t) => [...t.querySelectorAll('tbody tr')].flatMap((tr) => [tr.children[2]!, tr.children[3]!]).map((td) => {
      const range = document.createRange();
      range.selectNodeContents(td);
      const tops = [...range.getClientRects()].filter((r) => r.width > 0).map((r) => r.top).sort((a, b) => a - b);
      const lines = tops.filter((top, i) => i === 0 || top - tops[i - 1]! > parseFloat(getComputedStyle(td).fontSize) * 0.6).length;
      return { text: (td.textContent ?? '').trim(), lines };
    }).filter((c) => c.lines > 1));
    expect(wrapped).toEqual([]);
    const wrap = await table.evaluate((t) => { const w = t.parentElement!; return w.scrollWidth - w.clientWidth; });
    expect(wrap).toBeLessThanOrEqual(1);
    await expect(page.locator('ul.sched-list')).toHaveCount(0);
  });
}

test('390px: a list of schedules, each row a 64px button with its switch; a new one opens as a sheet, the days on one line', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/schedules?mock=1');
  const list = page.getByRole('list', { name: '일정' });
  await expect(list.getByRole('listitem').first()).toBeVisible();
  await expect(page.locator('table.sched-tbl')).toHaveCount(0);
  for (const box of await list.locator('.si-open').evaluateAll((els) => els.map((e) => e.getBoundingClientRect().height))) expect(box).toBeGreaterThanOrEqual(64);
  await expect(list.getByRole('switch').first()).toBeVisible();

  await page.getByRole('button', { name: '새 개인 일정' }).first().click();
  const peek = page.locator('.peek');
  await expect(peek).toHaveAttribute('data-mode', 'sheet');
  const tops = await peek.getByRole('group', { name: '반복 요일' }).getByRole('button')
    .evaluateAll((els) => els.map((e) => Math.round(e.getBoundingClientRect().top)));
  expect(tops).toHaveLength(7);
  expect(new Set(tops).size).toBe(1);
});

const WEEK: { width: number; columns: boolean }[] = [
  { width: 1440, columns: true }, { width: 1200, columns: true }, { width: 1024, columns: true }, { width: 900, columns: false }, { width: 390, columns: false },
];
for (const { width, columns } of WEEK) {
  test(`${width}px: the week is ${columns ? 'seven columns' : 'a list of days'}; an empty day says so where it is a list`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/schedules?mock=1&view=calendar');
    const week = page.getByRole('list', { name: '이번 주 일정' });
    await expect(week.locator('.ev').first()).toBeVisible();
    const tops = await week.locator('> li').evaluateAll((els) => els.map((e) => Math.round(e.getBoundingClientRect().top)));
    expect(tops).toHaveLength(7);
    expect(new Set(tops).size).toBe(columns ? 1 : 7);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    if (!columns) {
      const empty = week.locator('.ev-none');
      if (await empty.count()) await expect(empty.first()).toBeVisible();
    }
  });
}

const PEEK: { width: number; mode: 'side' | 'drawer' | 'sheet'; fold?: boolean }[] = [
  { width: 1440, mode: 'side' }, { width: 1200, mode: 'drawer' }, { width: 1200, mode: 'side', fold: true }, { width: 1024, mode: 'drawer' },
  { width: 900, mode: 'drawer' }, { width: 600, mode: 'drawer' }, { width: 599, mode: 'sheet' },
];
for (const { width, mode, fold } of PEEK) {
  test(`${width}px${fold ? ' with the nav folded' : ''}: the peek is a ${mode}, the repeat days on one line, at least 44px each`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/schedules?mock=1');
    await page.getByRole('heading', { level: 1 }).waitFor();
    if (fold) await page.getByRole('navigation', { name: '관리 메뉴' }).getByRole('button', { name: '사이드바 접기' }).click();
    await page.getByRole('button', { name: /사이드 피크로 열기/ }).first().click();
    const peek = page.locator('.peek');
    await expect(peek).toHaveAttribute('data-mode', mode);
    // Beside the page a region; covering it a modal dialog named by the alarm's title.
    await expect(mode === 'side' ? page.getByRole('region', { name: '일정 사이드 피크' }) : page.getByRole('dialog')).toBeVisible();
    // Beside it the schedules stay in use: the table at 1440px, the list where 540–640px is left (design: 본문 540px 이상).
    if (mode === 'side') await expect(page.locator(width >= 1440 ? 'table.sched-tbl' : 'ul.sched-list')).toBeVisible();
    await page.waitForTimeout(400); // the entrance has settled
    const days = await peek.getByRole('group', { name: '반복 요일' }).getByRole('button')
      .evaluateAll((els) => els.map((e) => { const r = e.getBoundingClientRect(); return { top: Math.round(r.top), w: r.width, right: r.right }; }));
    const edge = await peek.evaluate((p) => p.getBoundingClientRect().right);
    expect(days).toHaveLength(7);
    expect(new Set(days.map((d) => d.top)).size).toBe(1);
    for (const d of days) { expect(d.w).toBeGreaterThanOrEqual(44); expect(d.right).toBeLessThanOrEqual(edge); }
  });
}

/*
 * Step 3 review: the peek's focus across a change of mode and a table that becomes a list (only a real browser has inert,
 * ResizeObserver and the frame order), and no modal frame where the peek sits beside the page.
 */
test('1200px folded: a table row opens the peek beside a list, never as a drawer first; Esc gives focus back to that row in the table', async ({ page }) => {
  await page.setViewportSize({ width: 1200, height: 900 });
  await page.addInitScript(() => {
    const seen: string[] = [];
    (window as unknown as { peekSeen: string[] }).peekSeen = seen;
    new MutationObserver(() => {
      const mode = document.querySelector('.peek')?.getAttribute('data-mode');
      if (mode && seen.at(-1) !== mode) seen.push(mode);
      if (document.documentElement.classList.contains('modal-open') && seen.at(-1) !== 'modal-open') seen.push('modal-open');
    }).observe(document, { subtree: true, childList: true, attributes: true, attributeFilter: ['data-mode', 'class'] });
  });
  await page.goto('/schedules?mock=1');
  await page.getByRole('navigation', { name: '관리 메뉴' }).getByRole('button', { name: '사이드바 접기' }).click();
  const row = page.locator('table.sched-tbl').getByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' });
  await row.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('region', { name: '일정 사이드 피크' })).toBeVisible();
  await expect(page.locator('ul.sched-list')).toBeVisible(); // the panel beside the peek is a list now
  await expect(page.getByRole('region', { name: '일정 사이드 피크' }).getByRole('heading', { level: 2 })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(page.locator('.peek')).toHaveCount(0);
  await expect(page.locator('table.sched-tbl').getByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' })).toBeFocused();
  expect(await page.evaluate(() => (window as unknown as { peekSeen: string[] }).peekSeen)).toEqual(['side']);
});

test('1200px: editing the name in the drawer, widened to 1440px (beside) and back — the field keeps focus; Esc returns it to the row', async ({ page }) => {
  await page.setViewportSize({ width: 1200, height: 900 });
  await page.goto('/schedules?mock=1');
  const row = page.locator('table.sched-tbl').getByRole('button', { name: '가족 아침 식사 사이드 피크로 열기' });
  await row.focus();
  await page.keyboard.press('Enter');
  await expect(page.locator('.peek')).toHaveAttribute('data-mode', 'drawer');
  const name = page.locator('.peek').getByLabel('이름');
  await name.focus();
  await page.keyboard.type(' 2');
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect(page.locator('.peek')).toHaveAttribute('data-mode', 'side');
  await expect(name).toBeFocused();
  await page.setViewportSize({ width: 1200, height: 900 });
  await expect(page.locator('.peek')).toHaveAttribute('data-mode', 'drawer');
  await expect(name).toBeFocused();
  await expect(name).toHaveValue('가족 아침 식사 2');
  // The name was changed: Esc asks first (web v2 step 6); discarding closes it and focus returns to the row.
  await page.keyboard.press('Escape');
  const ask = page.getByRole('alertdialog', { name: '저장하지 않은 변경이 있어요' });
  await ask.getByRole('button', { name: '변경 버리기' }).click();
  await expect(page.locator('.peek')).toHaveCount(0);
  await expect(row).toBeFocused();
});
