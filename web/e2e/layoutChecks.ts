import type { Page } from '@playwright/test';

/**
 * What on the page breaks the layout rules (W6, web v4 U5): wider than the window, not 44 px to press (inline text links
 * excepted), covered by something else, or without a name. Two measures for each control (its label for a checkbox or
 * radio):
 * - size, exactly: its press area — its box joined with its ::before and ::after boxes (B2's 36 px controls reach out with an
 *   invisible one, ds/ds.css) — must be 44 px wide and tall. Geometry, no rounding: a 43 px area fails.
 * - pressed, for real: scrolled into the middle of the window and pressed at the centre of that area and 20 px from it each
 *   way (2 px inside the 44, so sub-pixel snapping, a clipped edge pixel or a neighbour's 1 px border never decide); every
 *   point must land on the control. Something over a part of it fails it, whatever its size. A control whose centre lands on one of its own ancestors is
 *   clipped out of sight (a folded strip) and not measured.
 * With a layer open (a popover, a sheet), `within` names it: only its controls are measured (the page under a sheet is
 * inert, and while the page scrolls for the probe a popover has not caught up with its button yet). An open modal <dialog>
 * is measured alone the same way (the page behind it cannot be pressed).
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
    /** The press area: the box joined with an absolutely placed ::before or ::after (placed against the padding box). */
    const area = (el: Element) => {
      const r = el.getBoundingClientRect();
      let { left, top, right, bottom } = r;
      const cs = getComputedStyle(el);
      for (const which of ['::before', '::after'] as const) {
        const p = getComputedStyle(el, which);
        if (p.content === 'none' || p.content === 'normal' || p.position !== 'absolute' || cs.position === 'static') continue;
        const px = (v: string) => (v.endsWith('px') ? parseFloat(v) : NaN);
        const pad = { left: r.left + parseFloat(cs.borderLeftWidth), top: r.top + parseFloat(cs.borderTopWidth), right: r.right - parseFloat(cs.borderRightWidth), bottom: r.bottom - parseFloat(cs.borderBottomWidth) };
        const box = { left: pad.left + px(p.left), top: pad.top + px(p.top), right: pad.right - px(p.right), bottom: pad.bottom - px(p.bottom) };
        if (Object.values(box).some(Number.isNaN)) continue;
        left = Math.min(left, box.left); top = Math.min(top, box.top); right = Math.max(right, box.right); bottom = Math.max(bottom, box.bottom);
      }
      return { left, top, right, bottom, width: right - left, height: bottom - top };
    };
    /** Pressed at the area's centre and 20 px from it each way: 'ok', 'hidden' (clipped by an ancestor) or 'covered'. */
    const press = (target: Element): 'ok' | 'hidden' | 'covered' => {
      target.scrollIntoView({ block: 'center', inline: 'center', behavior: 'instant' });
      const a = area(target);
      const cx = a.left + a.width / 2;
      const cy = a.top + a.height / 2;
      const on = (x: number, y: number) => { const at = document.elementFromPoint(x, y); return at ? (target === at || target.contains(at) ? 'on' : at.contains(target) ? 'under' : 'off') : 'off'; };
      const centre = on(cx, cy);
      if (centre === 'under') return 'hidden';
      const reach = (half: number) => Math.min(20, Math.max(0, half - 2));
      const pts: [number, number][] = [[cx, cy - reach(a.height / 2)], [cx, cy + reach(a.height / 2)], [cx - reach(a.width / 2), cy], [cx + reach(a.width / 2), cy]];
      return centre === 'on' && pts.every(([x, y]) => on(x, y) === 'on') ? 'ok' : 'covered';
    };
    if (document.documentElement.scrollWidth > vw + 1) out.push(`page scrolls sideways: ${document.documentElement.scrollWidth} > ${vw}`);
    for (const el of document.querySelectorAll('body *')) {
      if (!shown(el) || el.closest('.skip-link, .skip')) continue;
      const r = el.getBoundingClientRect();
      if ((r.right > vw + 1 || r.left < -1) && !scrolls(el)) out.push(`wider than the window: ${label(el)} [${Math.round(r.left)}, ${Math.round(r.right)}]`);
    }
    const controls = 'button, a[href], input:not([type=hidden]), select, textarea, [role=button], [role=switch], [role=tab], [role=menuitem], [role=radio], [role=checkbox], [role=option]';
    const measured: Element[] = [];
    const scope = within ? document.querySelector(within) ?? document.createElement('div') : document.querySelector('dialog:modal') ?? document;
    for (const el of scope.querySelectorAll(controls)) {
      if (!shown(el) || el.closest('.skip-link, .skip') || el.closest('[inert]')) continue;
      // WCAG 2.5.8: a link inside a sentence or block of text (a paragraph, a list item, a table cell of the policies) may stay
      // the size of its text.
      const inline = el.tagName === 'A' && getComputedStyle(el).display === 'inline' && el.parentElement?.closest('p, li, td, th') !== null;
      if (!inline) measured.push(el);
      const named = el.getAttribute('aria-label') || el.getAttribute('aria-labelledby') || el.getAttribute('title') || (el.textContent ?? '').trim()
        || (el as HTMLInputElement).labels?.length || el.querySelector('img[alt]:not([alt=""])');
      if (!named) out.push(`no name: ${label(el)}`);
    }
    // Pressed after the walk (scrolling to each moves the page), then the page goes back where it was.
    const x = window.scrollX, y = window.scrollY;
    for (const el of measured) {
      const target = el.closest('label') ?? el; // a checkbox or radio is touched through its label
      const result = press(target);
      if (result === 'hidden') continue;
      const a = area(target);
      const r = target.getBoundingClientRect();
      // computed sizes come in 1/64 px: a sixteenth of slack, never a whole pixel
      if (a.width < 44 - 1 / 16 || a.height < 44 - 1 / 16) out.push(`smaller than 44px: ${label(el)} ${Math.round(r.width)}×${Math.round(r.height)} (press area ${+a.width.toFixed(2)}×${+a.height.toFixed(2)})`);
      else if (result === 'covered') out.push(`covered: ${label(el)} ${Math.round(r.width)}×${Math.round(r.height)}`);
    }
    window.scrollTo({ left: x, top: y, behavior: 'instant' });
    return out;
  }, within);
}
