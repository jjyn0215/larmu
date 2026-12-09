/* Minimal DOM morph for the live B2 prototype: patches the existing tree to match new HTML so CSS transitions run
   (switch knobs, segment indicators, tab underline, rows), focus and scroll stay, and elements marked data-anim get
   enter/leave animations (row: height collapse, others: opacity/transform from components.css). Keys: data-key or id. */
(function () {
  const keyOf = (n) => (n.nodeType === 1 ? n.getAttribute('data-key') || n.id || null : null);
  const same = (a, b) => a.nodeType === b.nodeType && (a.nodeType !== 1 || (a.tagName === b.tagName && keyOf(a) === keyOf(b)));
  const reduced = () => matchMedia('(prefers-reduced-motion: reduce)').matches || document.documentElement.classList.contains('reduce-motion') || document.documentElement.classList.contains('capture');
  const durOf = (el, name = '--dur') => { const v = getComputedStyle(el).getPropertyValue(name).trim(); return v.endsWith('ms') ? parseFloat(v) : parseFloat(v) * 1000 || 0; };

  function syncAttrs(el, nn) {
    if (el.hasAttribute('data-morph-skip')) return;
    for (const a of [...el.attributes]) if (!nn.hasAttribute(a.name)) el.removeAttribute(a.name);
    for (const a of [...nn.attributes]) if (el.getAttribute(a.name) !== a.value) el.setAttribute(a.name, a.value);
    if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA') {
      if (el.type === 'checkbox' || el.type === 'radio') { el.checked = nn.hasAttribute('checked'); }
      else if (document.activeElement !== el) { const v = nn.getAttribute('value') ?? nn.textContent ?? ''; if (el.value !== v) el.value = v; }
    }
  }
  function patch(el, nn) {
    if (el.nodeType === 3 || el.nodeType === 8) { if (el.nodeValue !== nn.nodeValue) el.nodeValue = nn.nodeValue; return; }
    syncAttrs(el, nn);
    if (el.hasAttribute('data-morph-skip') || el.tagName === 'TEXTAREA') return;
    patchChildren(el, nn);
  }
  function patchChildren(a, b) {
    const olds = [...a.childNodes].filter((n) => !(n.nodeType === 1 && n.classList.contains('leaving')));
    const keyed = new Map(); olds.forEach((n) => { const k = keyOf(n); if (k) keyed.set(k, n); });
    const used = new Set(); let i = 0; let ref = a.firstChild;
    const skipLeaving = () => { while (ref && ref.nodeType === 1 && ref.classList.contains('leaving')) ref = ref.nextSibling; };
    for (const nn of [...b.childNodes]) {
      let match = null; const k = keyOf(nn);
      if (k) { const c = keyed.get(k); if (c && !used.has(c) && same(c, nn)) match = c; }
      else { while (i < olds.length) { const c = olds[i++]; if (!keyOf(c) && !used.has(c) && same(c, nn)) { match = c; break; } } }
      skipLeaving();
      if (match) { used.add(match); if (match !== ref) a.insertBefore(match, ref); else ref = ref.nextSibling; patch(match, nn); }
      else { const node = document.importNode(nn, true); a.insertBefore(node, ref); if (node.nodeType === 1) enterTree(node); }
    }
    for (const c of olds) if (!used.has(c)) leave(c);
  }
  function enterTree(node) { if (node.hasAttribute && node.hasAttribute('data-anim')) enter(node); else if (node.querySelectorAll) node.querySelectorAll(':scope > [data-anim]').forEach(enter); }
  function enter(el) {
    if (reduced() || !Morph.animate) return;
    const kind = el.getAttribute('data-anim');
    if (kind === 'row') {
      const h = el.offsetHeight; el.style.height = '0px'; el.classList.add('enter-from'); el.getBoundingClientRect();
      requestAnimationFrame(() => { el.style.height = h + 'px'; el.classList.remove('enter-from'); setTimeout(() => { el.style.height = ''; }, durOf(el, '--dur-slow') + 30); });
      return;
    }
    el.classList.add('enter-from'); el.getBoundingClientRect();
    requestAnimationFrame(() => requestAnimationFrame(() => el.classList.remove('enter-from')));
  }
  function leave(el) {
    if (el.nodeType !== 1 || !el.hasAttribute('data-anim') || reduced() || !Morph.animate) { el.remove(); return; }
    const kind = el.getAttribute('data-anim');
    if (kind === 'view') { el.remove(); return; }
    if (kind === 'panel' || kind === 'up') { // take it out of the flow where it stands, so the layout settles at once
      const l = el.offsetLeft; const t = el.offsetTop; const w = el.offsetWidth; const h = el.offsetHeight;
      Object.assign(el.style, { position: 'absolute', left: l + 'px', top: t + 'px', width: w + 'px', height: h + 'px', margin: '0', zIndex: '1' });
    }
    if (kind === 'row') { el.style.height = el.offsetHeight + 'px'; el.getBoundingClientRect(); }
    el.classList.add('leaving'); el.setAttribute('aria-hidden', 'true'); el.inert = true;
    if (kind === 'row') requestAnimationFrame(() => { el.style.height = '0px'; });
    setTimeout(() => el.remove(), durOf(el, kind === 'row' || kind === 'panel' || kind === 'sheet' ? '--dur-slow' : '--dur') + 40);
  }
  function morph(target, html) { const tpl = document.createElement('template'); tpl.innerHTML = html; patchChildren(target, tpl.content); }

  /* moving indicators for segments and tab underlines */
  function indicators(root = document) {
    root.querySelectorAll('[data-ind]').forEach((box) => {
      const ind = box.querySelector(':scope > .ind'); const sel = box.querySelector(':scope > [aria-current="page"], :scope > [aria-pressed="true"], :scope > [aria-checked="true"], :scope > [aria-selected="true"]');
      if (!ind) return;
      if (!sel) { ind.style.opacity = '0'; return; }
      ind.style.opacity = '1';
      ind.style.width = sel.offsetWidth + 'px';
      ind.style.transform = `translateX(${sel.offsetLeft}px)`;
    });
  }
  const Morph = { morph, enter, leave, indicators, reduced, durOf, animate: true };
  window.Morph = Morph;
})();
