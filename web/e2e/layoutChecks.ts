import type { Page } from '@playwright/test';

/**
 * What on the page breaks the layout rules (W6, web v4 U5): wider than the window, too small to touch (44 px, inline text links
 * excepted), or without a name. A control smaller than 44 px passes when its press area is 44 px: B2's small controls (36 px
 * to see) reach out with an invisible hit area (ds/ds.css), so the check presses where a finger would — 21.5 px from the
 * control's centre in each short direction (21 px: a hair inside, so two press areas that just meet do not round onto the
 * neighbour) — and asks the browser what is there. With a layer open (a popover, a sheet), `within` names it: only its
 * controls are measured (the page under a sheet is inert, and while the page scrolls for the probe a popover has not caught
 * up with its button yet).
 */
export function problems(page: Page, within?: string) {
  return page.evaluate((within) => {
    const vw = window.innerWidth;
    const out: string[] = [];
    const label = (el: Element) => `${el.tagName.toLowerCase()}${el.id ? '#' + el.id : ''}.${[...el.classList].join('.')} “${(el.textContent ?? '').trim().slice(0, 30)}”`;
    const shown = (el: Element) => {
      const r = el.getBoundingClientRect();
      const s = getComputedStyle(el);
      return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none' && !el.closest('[hidden], [aria-hidden="true"]');
    };
    const scrolls = (el: Element) => {
      for (let a = el.parentElement; a; a = a.parentElement) if (/(auto|scroll|hidden|clip)/.test(getComputedStyle(a).overflowX) && a !== document.documentElement && a !== document.body) return true;
      return false;
    };
    /** The press area reaches 44 px: points 21.5 px from the centre, in each direction the control is short, land on it. */
    const pressable = (el: Element) => {
      el.scrollIntoView({ block: 'center', inline: 'center' });
      const r = el.getBoundingClientRect();
      const cx = r.left + r.width / 2;
      const cy = r.top + r.height / 2;
      const pts: [number, number][] = [];
      if (r.height < 44 - 0.5) pts.push([cx, cy - 21], [cx, cy + 21]);
      if (r.width < 44 - 0.5) pts.push([cx - 21, cy], [cx + 21, cy]);
      return pts.every(([x, y]) => { const at = document.elementFromPoint(x, y); return !!at && (at === el || el.contains(at)); });
    };
    if (document.documentElement.scrollWidth > vw + 1) out.push(`page scrolls sideways: ${document.documentElement.scrollWidth} > ${vw}`);
    for (const el of document.querySelectorAll('body *')) {
      if (!shown(el) || el.closest('.skip-link')) continue;
      const r = el.getBoundingClientRect();
      if ((r.right > vw + 1 || r.left < -1) && !scrolls(el)) out.push(`wider than the window: ${label(el)} [${Math.round(r.left)}, ${Math.round(r.right)}]`);
    }
    const controls = 'button, a[href], input:not([type=hidden]), select, textarea, [role=button], [role=switch], [role=tab], [role=menuitem], [role=radio], [role=checkbox], [role=option]';
    const small: Element[] = [];
    for (const el of (within ? document.querySelector(within) ?? document.createElement('div') : document).querySelectorAll(controls)) {
      if (!shown(el) || el.closest('.skip-link') || el.closest('[inert]')) continue;
      const r = el.getBoundingClientRect();
      // WCAG 2.5.8: a link inside a sentence or block of text (a paragraph, a list item, a table cell of the policies) may stay
      // the size of its text.
      const inline = el.tagName === 'A' && getComputedStyle(el).display === 'inline' && el.parentElement?.closest('p, li, td, th') !== null;
      const box = el.closest('label') ?? el; // a checkbox or radio is touched through its label
      const b = box.getBoundingClientRect();
      if (!inline && (Math.max(r.height, b.height) < 44 - 0.5 || Math.max(r.width, b.width) < 44 - 0.5)) small.push(el);
      const named = el.getAttribute('aria-label') || el.getAttribute('aria-labelledby') || el.getAttribute('title') || (el.textContent ?? '').trim()
        || (el as HTMLInputElement).labels?.length || el.querySelector('img[alt]:not([alt=""])');
      if (!named) out.push(`no name: ${label(el)}`);
    }
    // Probed after the walk (scrolling to each moves the page): the press area, not the drawn box.
    const x = window.scrollX, y = window.scrollY;
    for (const el of small) {
      if (pressable(el)) continue;
      const r = el.getBoundingClientRect();
      out.push(`smaller than 44px: ${label(el)} ${Math.round(r.width)}×${Math.round(r.height)}`);
    }
    window.scrollTo(x, y);
    return out;
  }, within);
}
