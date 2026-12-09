/*
 * The B2 design system's behaviour on the public site (design/web-v4/b2/components.js at ce865c5e): the language picker — a
 * button that opens a listbox, anchored under it from 600 px up and in a bottom sheet below that (B2's rule: the width, not the
 * pointer) — and the tooltip of an icon button. No React, no dependency; the markup is site-pages.mjs's (langSwitch).
 *
 * Keys as in B2: on the closed button ↑ ↓ (and Enter or Space, a click) open it; open, ↑ ↓ Home End PageUp PageDown move,
 * Enter or Space choose, Escape closes (focus back on the button), a letter jumps to the language it starts. In the popover
 * Tab closes it and goes on. The bottom sheet is a modal dialog (review 2026-12-09): the page behind it is inert and
 * aria-hidden (out of the screen reader's reach and of the keyboard) and Tab and Shift+Tab go between the list and its close
 * button. Choosing another
 * language goes to that page and makes it the app's language too (the `lang` preference, as the site's language links do);
 * choosing the current one closes the list.
 */
type Picker = { root: HTMLElement; trigger: HTMLButtonElement; list: HTMLElement };
type Open = Picker & { active: HTMLElement | null; closer: HTMLButtonElement | null; inert: Element[]; width: number };

export type PickerDeps = { go?: (href: string) => void; win?: Window };

const COMPACT = 600;

export function startLanguagePickers(doc: Document = document, deps: PickerDeps = {}): () => void {
  const win = deps.win ?? window;
  const go = deps.go ?? ((href: string) => win.location.assign(href));
  const pickers: Picker[] = [];
  for (const root of doc.querySelectorAll<HTMLElement>('[data-lang-picker]')) {
    const trigger = root.querySelector<HTMLButtonElement>('button.pick');
    const list = root.querySelector<HTMLElement>('[role="listbox"]');
    if (trigger && list) pickers.push({ root, trigger, list });
  }
  if (!pickers.length) return () => {};
  const off = new AbortController();
  const signal = off.signal;
  let open: Open | null = null;
  let typed = { s: '', t: 0 };

  const popRoot = () => doc.getElementById('pop-root') ?? doc.body.appendChild(Object.assign(doc.createElement('div'), { id: 'pop-root' }));
  const options = (p: Picker) => Array.from(p.list.querySelectorAll<HTMLElement>('[role="option"]'));

  function setActive(opt: HTMLElement | null) {
    if (!open || !opt) return;
    for (const o of options(open)) o.classList.toggle('active', o === opt);
    open.active = opt;
    open.list.setAttribute('aria-activedescendant', opt.id);
    opt.scrollIntoView?.({ block: 'nearest' });
  }

  function place(pop: HTMLElement, trigger: HTMLElement) {
    const tr = trigger.getBoundingClientRect();
    pop.style.minWidth = `${Math.max(tr.width, 200)}px`;
    const h = pop.offsetHeight;
    const below = win.innerHeight - tr.bottom;
    const up = below < h + 16 && tr.top > below;
    pop.classList.toggle('up', up);
    pop.style.top = `${up ? tr.top - h - 4 : tr.bottom + 4}px`;
    // The end edge of the button (the bar's tools sit at the end): kept inside the window.
    const left = Math.min(tr.right - pop.offsetWidth, win.innerWidth - pop.offsetWidth - 8);
    pop.style.left = `${Math.max(8, left)}px`;
  }

  function show(p: Picker) {
    close(false);
    const r = popRoot();
    const title = p.trigger.dataset.title ?? '';
    let closer: HTMLButtonElement | null = null;
    const inert: Element[] = [];
    if (win.innerWidth < COMPACT) {
      r.innerHTML = '<div class="sheet-layer"><div class="scrim" data-pick-close></div><div class="bsheet" role="dialog" aria-modal="true" aria-labelledby="bs-title"><div class="bs-grip" aria-hidden="true"></div>' +
        '<div class="bs-h"><h2 id="bs-title"></h2><button type="button" class="icon-btn" data-pick-close><svg class="ic" width="20" height="20" viewBox="0 0 24 24" aria-hidden="true" focusable="false"><path d="M6 6l12 12M18 6L6 18"/></svg></button></div><div class="bs-b"></div></div></div>';
      r.querySelector('h2')!.textContent = title;
      closer = r.querySelector<HTMLButtonElement>('.bs-h button')!;
      closer.setAttribute('aria-label', p.trigger.dataset.close ?? '');
      closer.addEventListener('keydown', (e) => {
        if (e.key === 'Tab') { e.preventDefault(); p.list.focus(); } // the sheet keeps focus: list ⇄ close
        else if (e.key === 'Escape') { e.preventDefault(); close(true); }
      });
      r.querySelector('.bs-b')!.appendChild(p.list);
      // The page behind the sheet: out of reach while it is open — inert, and aria-hidden for assistive technology that does
      // not know inert yet (given back as it was on close; a part already inert or hidden is left alone).
      for (const el of Array.from(doc.body.children)) {
        if (el === r || el.hasAttribute('inert') || el.hasAttribute('aria-hidden')) continue;
        el.setAttribute('inert', '');
        el.setAttribute('aria-hidden', 'true');
        inert.push(el);
      }
    } else {
      r.innerHTML = '<div class="pop"></div>';
      r.querySelector('.pop')!.appendChild(p.list);
    }
    p.list.hidden = false;
    if (!closer) place(r.querySelector<HTMLElement>('.pop')!, p.trigger);
    p.trigger.setAttribute('aria-expanded', 'true');
    open = { ...p, active: null, closer, inert, width: win.innerWidth };
    setActive(options(p).find((o) => o.getAttribute('aria-selected') === 'true') ?? options(p)[0] ?? null);
    p.list.focus();
  }

  function close(focus: boolean) {
    if (!open) return;
    const { root, trigger, list, inert } = open;
    open = null;
    for (const el of inert) { el.removeAttribute('inert'); el.removeAttribute('aria-hidden'); }
    list.hidden = true;
    list.removeAttribute('aria-activedescendant');
    root.appendChild(list);
    popRoot().innerHTML = '';
    trigger.setAttribute('aria-expanded', 'false');
    if (focus) trigger.focus();
  }

  function choose(opt: HTMLElement | null) {
    if (!open || !opt) return;
    if (opt.getAttribute('aria-selected') === 'true') { close(true); return; }
    const href = opt.dataset.href;
    const lang = opt.dataset.lang;
    close(false);
    if (lang) {
      try { win.localStorage.setItem('larmu.lang', lang); } catch { /* a display preference is best effort */ }
    }
    if (href) go(href);
  }

  function move(by: number | 'home' | 'end') {
    if (!open) return;
    const all = options(open);
    let i = open.active ? all.indexOf(open.active) : -1;
    i = by === 'home' ? 0 : by === 'end' ? all.length - 1 : Math.min(all.length - 1, Math.max(0, i + by));
    setActive(all[i] ?? null);
  }

  function typeahead(ch: string) {
    if (!open) return;
    const now = Date.now();
    typed = { s: now - typed.t > 700 ? ch : typed.s + ch, t: now };
    const all = options(open);
    const from = open.active ? all.indexOf(open.active) + (typed.s.length === 1 ? 1 : 0) : 0;
    const order = [...all.slice(from), ...all.slice(0, from)];
    const hit = order.find((o) => (o.textContent ?? '').trim().toLowerCase().startsWith(typed.s.toLowerCase()));
    if (hit) setActive(hit);
  }

  for (const p of pickers) {
    p.trigger.addEventListener('click', (e) => {
      e.preventDefault();
      if (open?.trigger === p.trigger) close(true); else show(p);
    }, { signal });
    p.trigger.addEventListener('keydown', (e) => {
      if ((e.key === 'ArrowDown' || e.key === 'ArrowUp') && !open) { e.preventDefault(); show(p); }
    }, { signal });
    p.list.addEventListener('keydown', (e) => {
      if (!open) return;
      const k = e.key;
      if (k === 'ArrowDown') move(1);
      else if (k === 'ArrowUp') move(-1);
      else if (k === 'Home') move('home');
      else if (k === 'End') move('end');
      else if (k === 'PageDown') move(8);
      else if (k === 'PageUp') move(-8);
      else if (k === 'Enter' || k === ' ') choose(open.active);
      else if (k === 'Escape') close(true);
      else if (k === 'Tab' && open.closer) open.closer.focus(); // the sheet keeps focus: list ⇄ close
      else if (k === 'Tab') { close(true); return; } // the popover: focus is on the button again; Tab goes on from there
      else if (k.length === 1 && !e.ctrlKey && !e.metaKey && !e.altKey) typeahead(k);
      else return;
      e.preventDefault();
      e.stopPropagation();
    }, { signal });
    p.list.addEventListener('click', (e) => {
      const opt = (e.target as Element).closest<HTMLElement>('[role="option"]');
      if (opt) choose(opt);
    }, { signal });
  }
  doc.addEventListener('click', (e) => {
    if (!open) return;
    const t = e.target as Element;
    if (t.closest('[data-pick-close]')) { close(true); return; }
    if (!t.closest('#pop-root') && !open.root.contains(t)) close(false);
  }, { signal });
  // A new width may change popover for sheet: closed, focus back on the language button (it was in the list or the sheet).
  // A new height alone (a phone's address bar coming and going) keeps it open.
  win.addEventListener('resize', () => {
    if (open && win.innerWidth !== open.width) close(true);
  }, { signal });
  return () => { close(false); off.abort(); };
}

/** B2's tooltip on the icon buttons that carry `data-tip`: on hover and on keyboard focus, gone on Escape. */
export function startTooltips(doc: Document = document, win: Window = window): void {
  let tip: HTMLElement | null = null;
  let owner: HTMLElement | null = null;
  const hide = () => { tip?.remove(); tip = null; owner = null; };
  const show = (el: HTMLElement) => {
    if (owner === el) return;
    hide();
    owner = el;
    tip = Object.assign(doc.createElement('div'), { className: 'tip', id: 'b2-tip', textContent: el.dataset.tip ?? '' });
    tip.setAttribute('role', 'tooltip');
    tip.setAttribute('aria-hidden', 'true'); // the button's own name says the same
    doc.body.appendChild(tip);
    const b = el.getBoundingClientRect();
    let top = b.bottom + 8;
    if (top + tip.offsetHeight > win.innerHeight - 4) top = b.top - tip.offsetHeight - 8;
    tip.style.top = `${top}px`;
    tip.style.left = `${Math.max(4, Math.min(win.innerWidth - tip.offsetWidth - 4, b.left + b.width / 2 - tip.offsetWidth / 2))}px`;
  };
  doc.addEventListener('mouseover', (e) => {
    const el = (e.target as Element).closest<HTMLElement>('[data-tip]');
    if (el) show(el); else if (owner) hide();
  });
  doc.addEventListener('focusin', (e) => {
    const el = (e.target as Element).closest<HTMLElement>('[data-tip]');
    if (el && el.matches(':focus-visible')) show(el); else hide();
  });
  doc.addEventListener('focusout', hide);
  doc.addEventListener('click', hide);
  doc.addEventListener('keydown', (e) => { if (e.key === 'Escape') hide(); });
  win.addEventListener('scroll', hide, { passive: true });
}
