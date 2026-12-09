import { expect, test } from '@playwright/test';

/*
 * Web v4 V2 (ds/Overlay.tsx popRoot): a picker inside a modal dialog opens inside the dialog's layer — not under the page the
 * dialog made inert — takes focus, gives it back to its button; Escape closes the picker first, then the dialog, focus back on
 * what opened it. A popover from 600 px, a modal sheet under it.
 */
for (const width of [1440, 390]) {
  test(`${width}px: select and calendar in a dialog`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/v4-catalog.html?frame=1&scheme=light');
    await page.getByRole('heading', { level: 1 }).waitFor();
    const opener = page.getByRole('button', { name: 'Dialog with pickers' });
    await opener.scrollIntoViewIfNeeded();
    await opener.click();
    const dialog = page.getByRole('dialog', { name: 'Move the alarm' });
    await expect(dialog).toBeVisible();
    const select = dialog.getByRole('button', { name: /^Group in dialog / });
    await select.click();
    const list = page.getByRole('listbox', { name: 'Group in dialog' });
    await expect(list).toBeFocused();
    expect(await list.evaluate((el) => !el.closest('[inert]') && !!el.closest('.dlg-layer'))).toBe(true); // inside the dialog's layer, not inert
    if (width < 600) {
      const sheet = page.getByRole('dialog', { name: 'Group in dialog' });
      await expect(sheet).toHaveAttribute('aria-modal', 'true');
      for (let i = 0; i < 3; i++) { await page.keyboard.press('Tab'); expect(await sheet.evaluate((el) => el.contains(document.activeElement))).toBe(true); }
      expect(await page.locator('.dlg').evaluate((el) => !!el.closest('[inert]'))).toBe(true); // the dialog waits under the sheet
    }
    await page.keyboard.press('ArrowDown');
    await page.keyboard.press('Enter');
    await expect(list).toHaveCount(0);
    await expect(select).toBeFocused();
    await expect(dialog).toBeVisible();
    // the calendar: Escape closes it alone
    const date = dialog.getByRole('button', { name: /^Date in dialog / });
    await date.click();
    await expect(page.getByRole('grid')).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(page.getByRole('grid')).toHaveCount(0);
    await expect(date).toBeFocused();
    await expect(dialog).toBeVisible();
    expect(await page.locator('.dlg').evaluate((el) => !el.closest('[inert]'))).toBe(true);
    // then the dialog
    await page.keyboard.press('Escape');
    await expect(dialog).toHaveCount(0);
    await expect(opener).toBeFocused();
  });
}
