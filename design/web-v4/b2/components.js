/* B2 components: custom listbox select, searchable combobox, sound list with preview, menu, date picker, time spinbuttons,
   slider, tabs, tooltip, dialog. One popover manager: anchored popover from 600px up, bottom sheet under 600px
   (the same compact boundary as the layout). Values go through UI.binds[name] = { get(), set(v) } or a function.
   The bottom sheet is a modal dialog (web v4 plan U4, the landing's review 2026-12-09): the page behind it is inert and
   aria-hidden, Tab and Shift+Tab stay inside it, Escape, the scrim and its close button close it and focus goes back to the
   button that opened it. The popover is not modal: Tab closes it and goes on. */
(function () {
  const { icon, esc, t } = Proto;
  const UI = { binds: {} };
  const compact = () => innerWidth < 600;
  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => [...r.querySelectorAll(s)];
  const bindSet = (name, v) => { const b = UI.binds[name]; if (typeof b === 'function') b(v); else if (b && b.set) b.set(v); };
  const lbOf = (c) => (c.matches('.listbox') ? c : $('.listbox', c));
  const bindGet = (name) => { const b = UI.binds[name]; return b && b.get ? b.get() : undefined; };

  UI.ZONES = [
    ['서울', '서울', 'UTC+9', 'seoul korea'], ['도쿄', '도쿄', 'UTC+9', 'tokyo japan'], ['상하이', '상하이', 'UTC+8', 'shanghai china'],
    ['싱가포르', '싱가포르', 'UTC+8', 'singapore'], ['방콕', '방콕', 'UTC+7', 'bangkok'], ['뉴델리', '뉴델리', 'UTC+5:30', 'new delhi india'],
    ['두바이', '두바이', 'UTC+4', 'dubai'], ['모스크바', '모스크바', 'UTC+3', 'moscow'], ['베를린', '베를린', 'UTC+1', 'berlin germany'],
    ['파리', '파리', 'UTC+1', 'paris france'], ['런던', '런던', 'UTC+0', 'london uk'], ['상파울루', '상파울루', 'UTC−3', 'sao paulo brazil'],
    ['뉴욕', '뉴욕', 'UTC−5', 'new york usa'], ['시카고', '시카고', 'UTC−6', 'chicago'], ['로스앤젤레스', '로스앤젤레스', 'UTC−8', 'los angeles'],
    ['호놀룰루', '호놀룰루', 'UTC−10', 'honolulu hawaii'], ['시드니', '시드니', 'UTC+11', 'sydney australia'], ['오클랜드', '오클랜드', 'UTC+13', 'auckland'],
  ];

  /* ---------------- render helpers (return HTML) ---------------- */
  const lab = (o) => (o.labelledBy ? `aria-labelledby="${o.labelledBy} ${o.id}"` : `aria-label="${esc(o.label)}"`);
  const optRow = (id, o, i, sel) => `<li class="opt" role="option" id="${id}-o${i}" data-v="${esc(o[0])}" data-k="${esc((o[1] + ' ' + (o[2] || '') + ' ' + (o[3] || '')).toLowerCase())}" aria-selected="${sel}"><span>${esc(o[1])}</span>${o[2] ? `<small>${esc(o[2])}</small>` : ''}${icon('check', 16, 'ok-ic')}</li>`;

  UI.select = (o) => {
    const cur = o.options.find((x) => String(x[0]) === String(o.value)) || o.options[0];
    return `<button type="button" class="pick ${o.size || ''} ${o.cls || ''}" id="${o.id}" data-ui="select" data-bind="${o.bind}" data-title="${esc(o.label)}" aria-haspopup="listbox" aria-expanded="false" aria-controls="${o.id}-lb" ${lab(o)} ${o.invalid ? 'aria-invalid="true"' : ''} ${o.disabled ? 'disabled' : ''}>${o.icon ? icon(o.icon, 18, 'ic') : ''}<span class="pv">${esc(cur[1])}${cur[2] && o.showSub ? ` <small>${esc(cur[2])}</small>` : ''}</span>${icon('down', 16, 'chev')}</button>
      <div class="ui-src" hidden><ul class="listbox" id="${o.id}-lb" role="listbox" tabindex="-1" aria-label="${esc(o.label)}">${o.options.map((x, i) => optRow(o.id, x, i, String(x[0]) === String(o.value))).join('')}</ul></div>`;
  };
  UI.combo = (o) => {
    const cur = o.options.find((x) => String(x[0]) === String(o.value)) || o.options[0];
    return `<button type="button" class="pick ${o.size || ''}" id="${o.id}" data-ui="combo" data-bind="${o.bind}" data-title="${esc(o.label)}" aria-haspopup="listbox" aria-expanded="false" ${lab(o)} ${o.disabled ? 'disabled' : ''}>${icon(o.icon || 'globe', 18, 'ic')}<span class="pv">${esc(cur[1])} <small>${esc(cur[2] || '')}</small></span>${icon('down', 16, 'chev')}</button>
      <div class="ui-src" hidden><div class="combo"><div class="pop-search">${icon('search', 16)}<input type="text" role="combobox" aria-expanded="true" aria-autocomplete="list" aria-controls="${o.id}-lb" aria-label="${esc(o.label)} ${t('search')}" placeholder="${t('search')}" autocomplete="off"></div>
        <ul class="listbox" id="${o.id}-lb" role="listbox" aria-label="${esc(o.label)}">${o.options.map((x, i) => optRow(o.id, x, i, String(x[0]) === String(o.value))).join('')}</ul><p class="opt-empty" hidden>—</p></div></div>`;
  };
  UI.sound = (o) => `<button type="button" class="pick ${o.size || ''}" id="${o.id}" data-ui="sound" data-bind="${o.bind}" data-title="${esc(o.label)}" aria-haspopup="dialog" aria-expanded="false" ${lab(o)}>${icon('volume', 18, 'ic')}<span class="pv">${esc(o.value)}</span>${icon('down', 16, 'chev')}</button>
    <div class="ui-src" hidden><div class="snd" role="radiogroup" aria-label="${esc(o.label)}">${o.options.map((s, i) => `<div class="snd-row"><label><input type="radio" class="radio" name="${o.id}-r" value="${esc(s)}" ${s === o.value ? 'checked' : ''}>${esc(s)}</label>
      <button type="button" class="icon-btn" data-ui-play="${i}" aria-pressed="false" aria-label="${esc(s)} ${t('play')}">${icon('play', 18, 'play-ic')}<span class="eq" aria-hidden="true"><i></i><i></i><i></i></span></button></div>`).join('')}</div>
      <div class="pop-foot"><button type="button" class="btn primary sm" data-ui-done>${t('done')}</button></div></div>`;
  UI.menu = (o) => `<button type="button" class="icon-btn" id="${o.id}" data-ui="menu" data-title="${esc(o.label)}" aria-haspopup="menu" aria-expanded="false" aria-controls="${o.id}-m" aria-label="${esc(o.label)}" data-tip="${esc(o.label)}">${icon('more', 20)}</button>
    <div class="ui-src" hidden><ul class="menu" id="${o.id}-m" role="menu" aria-label="${esc(o.label)}">${o.items.map((it) => it.sep ? '<li class="menu-sep" role="separator"></li>' : `<li role="none"><button type="button" role="menuitem" tabindex="-1" class="mi ${it.danger ? 'danger' : ''}" ${it.go ? `data-go="${it.go}"` : ''} ${it.act ? `data-act="${it.act}"` : ''} ${it.ui ? `data-ui-act="${it.ui}"` : ''} ${it.id ? `data-id="${it.id}"` : ''}>${icon(it.icon, 18)}<span>${esc(it.label)}</span></button></li>`).join('')}</ul></div>`;
  UI.date = (o) => `<button type="button" class="pick ${o.size || ''}" id="${o.id}" data-ui="date" data-bind="${o.bind}" data-title="${esc(o.label)}" aria-haspopup="dialog" aria-expanded="false" ${lab(o)}>${icon('week', 18, 'ic')}<span class="pv">${esc(UI.fmtDate(o.value))}</span>${icon('down', 16, 'chev')}</button><div class="ui-src" hidden><div class="cal" role="dialog" aria-label="${esc(o.label)}"></div></div>`;
  UI.fmtDate = (d) => new Intl.DateTimeFormat(Proto.S.lang, { month: 'long', day: 'numeric', weekday: 'short' }).format(new Date(d.y, d.m - 1, d.d));
  UI.time = (o) => { // o: { id, time 'HH:MM', h12, bind, sm }
    const [h, m] = o.time.split(':').map(Number);
    const hv = o.h12 ? (h % 12 || 12) : h; const ap = h < 12 ? 'am' : 'pm';
    const sb = (part, label, now, min, max, text) => `<div class="tc"><button type="button" class="step" tabindex="-1" data-ui-step="${part}:1" aria-hidden="true">${icon('plus', 16)}</button>
      <span class="spinv num" id="${o.id}-${part}" role="spinbutton" tabindex="0" data-ui="spin" data-part="${part}" data-bind="${o.bind}" aria-label="${label}" aria-valuenow="${now}" aria-valuemin="${min}" aria-valuemax="${max}" aria-valuetext="${text}">${String(now).padStart(2, '0')}</span>
      <button type="button" class="step" tabindex="-1" data-ui-step="${part}:-1" aria-hidden="true">${icon('minus', 16)}</button></div>`;
    return `<div class="tp ${o.sm ? 'sm' : ''}" role="group" aria-label="${t('f.time')}">${sb('h', t('hour'), hv, o.h12 ? 1 : 0, o.h12 ? 12 : 23, hv + t('hourU'))}<span class="tcolon" aria-hidden="true">:</span>${sb('m', t('minute'), m, 0, 59, m + t('minuteU'))}
      ${o.h12 ? `<div class="seg ampm" role="radiogroup" aria-label="${t('am')} / ${t('pm')}"><button type="button" role="radio" aria-checked="${ap === 'am'}" data-ui-ap="am" data-bind="${o.bind}">${t('am')}</button><button type="button" role="radio" aria-checked="${ap === 'pm'}" data-ui-ap="pm" data-bind="${o.bind}">${t('pm')}</button></div>` : ''}</div>`;
  };
  UI.slider = (o) => { const pct = ((o.value - o.min) / (o.max - o.min)) * 100;
    return `<div class="sl"><div class="sl-top"><label class="field-l" for="${o.id}">${esc(o.label)}</label><output id="${o.id}-o" for="${o.id}">${esc(o.fmt(o.value))}</output></div>
      <input type="range" class="slider" id="${o.id}" min="${o.min}" max="${o.max}" step="${o.step || 1}" value="${o.value}" style="--val:${pct}%" data-ui="slider" data-bind="${o.bind}" aria-valuetext="${esc(o.fmt(o.value))}" ${o.disabled ? 'disabled' : ''}>
      <div class="sl-scale" aria-hidden="true"><span>${esc(o.fmt(o.min))}</span><span>${esc(o.fmt(o.max))}</span></div></div>`; };
  UI.check = (o) => `<label class="chk"><input type="checkbox" class="check" ${o.checked ? 'checked' : ''} ${o.disabled ? 'disabled' : ''} ${o.attrs || ''}>${o.before || ''}<span>${o.label}</span></label>`;

  /* ---------------- popover manager ---------------- */
  let pop = null; // { trigger, content, home, kind, active }
  const root = () => $('#pop-root') || document.body.appendChild(Object.assign(document.createElement('div'), { id: 'pop-root' }));

  function open(trigger) {
    close(false);
    const kind = trigger.dataset.ui;
    const src = trigger.nextElementSibling;
    if (!src || !src.classList.contains('ui-src')) return;
    const content = src.firstElementChild;
    pop = { trigger, content, src, kind };
    const r = root();
    if (compact()) {
      r.innerHTML = `<div class="sheet-layer"><div class="scrim" data-ui-close></div><div class="bsheet" role="dialog" aria-modal="true" aria-labelledby="bs-title"><div class="bs-grip" aria-hidden="true"></div>
        <div class="bs-h"><h2 id="bs-title">${esc(trigger.dataset.title || '')}</h2><button type="button" class="icon-btn" data-ui-close aria-label="${t('close')}">${icon('x', 20)}</button></div><div class="bs-b"></div></div></div>`;
      $('.bs-b', r).appendChild(content);
      const foot = src.querySelector('.pop-foot'); if (foot) $('.bsheet', r).appendChild(foot);
      // the page behind: out of reach while the sheet is open (given back as it was; a part already inert or hidden stays)
      pop.inert = [...document.body.children].filter((el) => el !== r && !el.hasAttribute('inert') && !el.hasAttribute('aria-hidden'));
      pop.inert.forEach((el) => { el.inert = true; el.setAttribute('aria-hidden', 'true'); });
      pop.sheet = true;
    } else {
      r.innerHTML = '<div class="pop"></div>';
      const p = $('.pop', r); p.appendChild(content);
      const foot = src.querySelector('.pop-foot'); if (foot) p.appendChild(foot);
      place(p, trigger);
    }
    trigger.setAttribute('aria-expanded', 'true');
    pop.foot = src.querySelector('.pop-foot') || $('.pop-foot', r);
    if (kind === 'select' || kind === 'combo') {
      const lb = lbOf(content); const sel = $('[aria-selected="true"]', lb) || $('.opt', lb);
      setActive(sel);
      if (kind === 'combo') { const inp = $('input', content); inp.value = ''; filter(''); inp.focus(); inp.oninput = () => filter(inp.value); }
      else lb.focus();
    } else if (kind === 'menu') { const first = $('.mi', content); first && first.focus(); }
    else if (kind === 'sound') { const c = $('input:checked', content) || $('input', content); c && c.focus(); }
    else if (kind === 'date') { pop.view = { ...bindGet(trigger.dataset.bind) }; pop.view.d = pop.view.d || 1; drawCal(true); }
  }
  function place(p, trigger) {
    const tr = trigger.getBoundingClientRect();
    p.style.minWidth = Math.max(tr.width, 200) + 'px';
    const h = p.offsetHeight; const below = innerHeight - tr.bottom; const up = below < h + 16 && tr.top > below;
    p.classList.toggle('up', up);
    p.style.top = (up ? tr.top - h - 4 : tr.bottom + 4) + 'px';
    const left = Math.min(tr.left, innerWidth - p.offsetWidth - 8);
    p.style.left = Math.max(8, left) + 'px';
  }
  function close(focus = true) {
    if (!pop) return;
    const { trigger, content, src, kind } = pop;
    (pop.inert || []).forEach((el) => { el.inert = false; el.removeAttribute('aria-hidden'); });
    stopPreview();
    const r = root(); const shell = r.firstElementChild; const ghost = shell && window.Morph && !Morph.reduced() ? shell.cloneNode(true) : null;
    src.insertBefore(content, src.firstChild);
    const foot = pop.foot; if (foot && foot.parentNode !== src) src.appendChild(foot);
    r.innerHTML = '';
    if (ghost) { ghost.removeAttribute('id'); ghost.querySelectorAll('[id]').forEach((x) => x.removeAttribute('id')); ghost.inert = true; r.appendChild(ghost); ghost.getBoundingClientRect(); ghost.classList.add('leaving'); setTimeout(() => ghost.remove(), Morph.durOf(ghost, '--dur-slow') + 40); }
    trigger.setAttribute('aria-expanded', 'false');
    pop = null;
    if (kind === 'sound') { const id = trigger.id; Proto.render(); const n = document.getElementById(id); if (focus && n) n.focus(); return; }
    if (focus && trigger.isConnected) trigger.focus();
  }
  UI.close = close;
  UI.preview = (btn) => preview(btn);
  function setActive(opt) {
    if (!pop || !opt) return;
    $$('.opt.active', pop.content).forEach((o) => o.classList.remove('active'));
    opt.classList.add('active'); pop.active = opt;
    const owner = pop.kind === 'combo' ? $('input', pop.content) : lbOf(pop.content);
    owner.setAttribute('aria-activedescendant', opt.id);
    opt.scrollIntoView({ block: 'nearest' });
  }
  function filter(q) {
    const words = q.trim().toLowerCase();
    let first = null; let n = 0;
    $$('.opt', pop.content).forEach((o) => { const ok = !words || o.dataset.k.includes(words); o.hidden = !ok; if (ok) { n++; if (!first) first = o; } });
    $('.opt-empty', pop.content).hidden = n > 0;
    if (!pop.active || pop.active.hidden) setActive(first);
  }
  function moveActive(d) {
    const opts = $$('.opt', pop.content).filter((o) => !o.hidden && o.getAttribute('aria-disabled') !== 'true');
    if (!opts.length) return;
    let i = opts.indexOf(pop.active);
    i = d === 'home' ? 0 : d === 'end' ? opts.length - 1 : Math.min(opts.length - 1, Math.max(0, i + d));
    setActive(opts[i]);
  }
  function pick(opt) {
    if (!opt) return;
    const { trigger } = pop; const id = trigger.id; const bind = trigger.dataset.bind;
    close(false);
    bindSet(bind, opt.dataset.v);
    Proto.render();
    const n = document.getElementById(id); if (n) n.focus();
  }
  let ta = { s: '', t: 0 };
  function typeahead(ch) {
    const now = Date.now(); ta.s = now - ta.t > 700 ? ch : ta.s + ch; ta.t = now;
    const opts = $$('.opt', pop.content).filter((o) => !o.hidden);
    const start = ta.s.length === 1 ? opts.indexOf(pop.active) + 1 : opts.indexOf(pop.active);
    const ord = [...opts.slice(start), ...opts.slice(0, start)];
    const hit = ord.find((o) => o.textContent.trim().toLowerCase().startsWith(ta.s.toLowerCase()));
    if (hit) setActive(hit);
  }

  /* date picker */
  function drawCal(focusSel) {
    const v = pop.view; const sel = bindGet(pop.trigger.dataset.bind) || {};
    const first = new Date(v.y, v.m - 1, 1); const startDow = (first.getDay() + 6) % 7; const days = new Date(v.y, v.m, 0).getDate();
    const today = { y: 2026, m: 12, d: 9 };
    const title = new Intl.DateTimeFormat(Proto.S.lang, { year: 'numeric', month: 'long' }).format(first);
    const cells = [];
    for (let i = 0; i < startDow; i++) cells.push('<span></span>');
    for (let d = 1; d <= days; d++) {
      const past = v.y < today.y || (v.y === today.y && (v.m < today.m || (v.m === today.m && d < today.d)));
      const isSel = sel.y === v.y && sel.m === v.m && sel.d === d; const isToday = today.y === v.y && today.m === v.m && today.d === d;
      cells.push(`<button type="button" class="num ${isToday ? 'today' : ''}" data-ui-day="${d}" tabindex="${d === v.d ? 0 : -1}" aria-selected="${isSel}" ${past ? 'disabled' : ''} aria-label="${esc(new Intl.DateTimeFormat(Proto.S.lang, { month: 'long', day: 'numeric', weekday: 'long' }).format(new Date(v.y, v.m - 1, d)))}">${d}</button>`);
    }
    pop.content.innerHTML = `<div class="cal-h"><button type="button" class="icon-btn" data-ui-mon="-1" aria-label="${t('prevMonth')}">${icon('left', 18)}</button><h3 aria-live="polite">${esc(title)}</h3><button type="button" class="icon-btn" data-ui-mon="1" aria-label="${t('nextMonth')}">${icon('right', 18)}</button></div>
      <div class="cal-g" role="grid">${t('days').map((d) => `<span class="cal-d" role="columnheader">${d}</span>`).join('')}${cells.join('')}</div>`;
    if (focusSel) { const b = $(`[data-ui-day="${v.d}"]`, pop.content); if (b) b.focus(); }
  }
  function calMove(delta) {
    const v = pop.view; const d = new Date(v.y, v.m - 1, v.d + delta);
    pop.view = { y: d.getFullYear(), m: d.getMonth() + 1, d: d.getDate() }; drawCal(true);
  }

  /* sound preview (Web Audio, short chime) */
  let audio = null; let playing = null;
  function stopPreview() { if (playing) { playing.setAttribute('aria-pressed', 'false'); playing = null; } }
  function preview(btn) {
    if (playing === btn) { stopPreview(); return; }
    stopPreview(); playing = btn; btn.setAttribute('aria-pressed', 'true');
    try {
      audio = audio || new (window.AudioContext || window.webkitAudioContext)();
      const base = [660, 880, 523, 440][Number(btn.dataset.uiPlay || 0) % 4];
      [0, .25, .5].forEach((at, i) => { const o = audio.createOscillator(); const g = audio.createGain(); o.frequency.value = base * [1, 1.25, 1.5][i];
        g.gain.setValueAtTime(.0001, audio.currentTime + at); g.gain.exponentialRampToValueAtTime(.15, audio.currentTime + at + .02); g.gain.exponentialRampToValueAtTime(.0001, audio.currentTime + at + .45);
        o.connect(g).connect(audio.destination); o.start(audio.currentTime + at); o.stop(audio.currentTime + at + .5); });
    } catch (e) { /* no audio in this browser */ }
    setTimeout(() => { if (playing === btn) stopPreview(); }, 1400);
  }

  /* time spinbuttons */
  function stepTime(bind, part, delta) {
    const b = UI.binds[bind]; let [h, m] = b.get().split(':').map(Number);
    if (part === 'h') h = (h + delta + 24) % 24; else m = (m + delta + 60) % 60;
    b.set(String(h).padStart(2, '0') + ':' + String(m).padStart(2, '0'));
  }
  function setAp(bind, ap) { const b = UI.binds[bind]; let [h, m] = b.get().split(':').map(Number); if (ap === 'am' && h >= 12) h -= 12; if (ap === 'pm' && h < 12) h += 12; b.set(String(h).padStart(2, '0') + ':' + String(m).padStart(2, '0')); }
  const refocus = (id) => { Proto.render(); const n = document.getElementById(id); if (n) n.focus(); };
  let digits = { id: '', s: '', t: 0 };

  /* ---------------- tooltip ---------------- */
  let tipFor = null;
  function showTip(el) {
    let r = $('#tip-root'); if (!r) { r = document.createElement('div'); r.id = 'tip-root'; document.body.appendChild(r); }
    r.innerHTML = `<div class="tip" role="tooltip">${esc(el.dataset.tip)}</div>`; tipFor = el;
    const tip = $('.tip', r); const b = el.getBoundingClientRect();
    let top = b.top - tip.offsetHeight - 8; if (top < 4) top = b.bottom + 8;
    tip.style.top = top + 'px'; tip.style.left = Math.max(4, Math.min(innerWidth - tip.offsetWidth - 4, b.left + b.width / 2 - tip.offsetWidth / 2)) + 'px';
  }
  function hideTip() { const r = $('#tip-root'); const tip = r && $('.tip', r); tipFor = null; if (!tip) return; tip.classList.add('leaving'); tip.removeAttribute('id'); setTimeout(() => tip.remove(), 160); }
  document.addEventListener('mouseover', (e) => { const el = e.target.closest('[data-tip]'); if (el && el !== tipFor) showTip(el); else if (!el && tipFor) hideTip(); });
  document.addEventListener('focusin', (e) => { const el = e.target.closest('[data-tip]'); if (el && e.target.matches(':focus-visible')) showTip(el); else hideTip(); });

  /* ---------------- dialog ---------------- */
  let dlg = null;
  UI.dialog = (o) => { // { title, body, actions: [{ label, cls, run }] }
    const r = $('#dlg-root') || document.body.appendChild(Object.assign(document.createElement('div'), { id: 'dlg-root' }));
    dlg = { o, back: document.activeElement };
    r.innerHTML = `<div class="dlg-layer"><div class="scrim" data-dlg-close></div><div class="dlg" role="dialog" aria-modal="true" aria-labelledby="dlg-t" aria-describedby="dlg-b"><h2 id="dlg-t">${esc(o.title)}</h2><p id="dlg-b">${esc(o.body)}</p>
      <div class="dlg-a">${o.actions.map((a, i) => `<button type="button" class="btn ${a.cls || ''}" data-dlg="${i}">${esc(a.label)}</button>`).join('')}</div></div></div>`;
    $('[data-dlg]', r).focus();
  };
  function closeDlg(run) {
    const r = $('#dlg-root'); const d = dlg; const layer = $('.dlg-layer', r); dlg = null;
    if (layer && !(window.Morph && Morph.reduced())) { layer.inert = true; layer.classList.add('leaving'); setTimeout(() => { if (!dlg) r.innerHTML = ''; }, 300); } else r.innerHTML = '';
    if (run) run(); else if (d.back && d.back.isConnected) d.back.focus();
  }

  /* ---------------- events ---------------- */
  document.addEventListener('click', (e) => {
    const tgt = e.target;
    if (dlg) {
      const b = tgt.closest('[data-dlg]'); if (b) { e.stopPropagation(); closeDlg(dlg.o.actions[Number(b.dataset.dlg)].run); return; }
      if (tgt.closest('[data-dlg-close]')) { e.stopPropagation(); closeDlg(); return; }
      if (!tgt.closest('.dlg')) { e.stopPropagation(); return; }
    }
    const trig = tgt.closest('[data-ui="select"],[data-ui="combo"],[data-ui="sound"],[data-ui="menu"],[data-ui="date"]');
    if (trig) { e.stopPropagation(); if (pop && pop.trigger === trig) close(true); else open(trig); return; }
    const step = tgt.closest('[data-ui-step]');
    if (step) { e.stopPropagation(); const sp = step.parentNode.querySelector('[role="spinbutton"]'); const [part, d] = step.dataset.uiStep.split(':'); stepTime(sp.dataset.bind, part, Number(d) * (part === 'm' ? 5 : 1)); refocus(sp.id); return; }
    const ap = tgt.closest('[data-ui-ap]');
    if (ap) { e.stopPropagation(); setAp(ap.dataset.bind, ap.dataset.uiAp); refocus(ap.closest('.tp').querySelector('[data-part="h"]').id); return; }
    if (!pop) return;
    if (tgt.closest('[data-ui-close]')) { e.stopPropagation(); close(true); return; }
    if (!tgt.closest('#pop-root')) { close(false); return; }
    e.stopPropagation();
    const opt = tgt.closest('.opt'); if (opt && opt.getAttribute('aria-disabled') !== 'true') { pick(opt); return; }
    const play = tgt.closest('[data-ui-play]'); if (play) { preview(play); return; }
    if (tgt.closest('[data-ui-done]')) { close(true); return; }
    const mon = tgt.closest('[data-ui-mon]'); if (mon) { const v = pop.view; const d = new Date(v.y, v.m - 1 + Number(mon.dataset.uiMon), 1); pop.view = { y: d.getFullYear(), m: d.getMonth() + 1, d: 1 }; drawCal(false); return; }
    const day = tgt.closest('[data-ui-day]'); if (day && !day.disabled) { const v = pop.view; const id = pop.trigger.id; const bind = pop.trigger.dataset.bind; close(false); bindSet(bind, { y: v.y, m: v.m, d: Number(day.dataset.uiDay) }); refocus(id); return; }
    const mi = tgt.closest('.mi'); if (mi) {
      const go = mi.dataset.go; const act = mi.dataset.act; const uiAct = mi.dataset.uiAct; const id = mi.dataset.id;
      close(false);
      if (go) location.hash = go;
      else if (uiAct) bindSet(uiAct, id);
      else if (act) { const tmp = document.createElement('button'); tmp.dataset.act = act; if (id) tmp.dataset.id = id; tmp.hidden = true; document.getElementById('app').appendChild(tmp); tmp.click(); tmp.remove(); }
    }
  }, true);
  document.addEventListener('change', (e) => {
    if (pop && pop.kind === 'sound' && e.target.matches('.snd input')) { bindSet(pop.trigger.dataset.bind, e.target.value); pop.trigger.querySelector('.pv').textContent = e.target.value; }
    if (e.target.matches('[data-ui="slider"]')) bindSet(e.target.dataset.bind, Number(e.target.value));
  }, true);
  document.addEventListener('input', (e) => {
    const s = e.target; if (!s.matches('[data-ui="slider"]')) return;
    const pct = ((s.value - s.min) / (s.max - s.min)) * 100; s.style.setProperty('--val', pct + '%');
    const fmt = UI.binds[s.dataset.bind + ':fmt'] || ((v) => v); const out = document.getElementById(s.id + '-o'); out.textContent = fmt(Number(s.value)); s.setAttribute('aria-valuetext', fmt(Number(s.value)));
  });
  /* Tab in the sheet: round its stops (close, the list or the focused menu item, search, radios, buttons, the foot) */
  function trapSheet(e) {
    const s = $('.bsheet'); if (!s) return;
    const f = $$('button:not([disabled]):not([tabindex="-1"]), input:not([type="radio"]):not([disabled]), input[type="radio"]:checked, [tabindex="0"]', s);
    const own = pop.kind === 'select' ? lbOf(pop.content) : pop.kind === 'menu' ? (s.contains(document.activeElement) && document.activeElement.matches('.mi') ? document.activeElement : $('.mi', s)) : null;
    if (own && !f.includes(own)) { const i = f.findIndex((x) => own.compareDocumentPosition(x) & Node.DOCUMENT_POSITION_FOLLOWING); f.splice(i < 0 ? f.length : i, 0, own); }
    if (!f.length) return;
    e.preventDefault();
    const i = f.indexOf(document.activeElement);
    f[e.shiftKey ? (i <= 0 ? f.length - 1 : i - 1) : (i < 0 || i === f.length - 1 ? 0 : i + 1)].focus();
  }
  document.addEventListener('keydown', (e) => {
    const k = e.key; const tgt = e.target;
    if (dlg) {
      if (k === 'Escape') { e.preventDefault(); e.stopPropagation(); closeDlg(); return; }
      if (k === 'Tab') { const f = $$('.dlg button'); const i = f.indexOf(document.activeElement); if (e.shiftKey && i <= 0) { e.preventDefault(); f[f.length - 1].focus(); } else if (!e.shiftKey && i === f.length - 1) { e.preventDefault(); f[0].focus(); } }
      e.stopPropagation(); return;
    }
    if (k === 'Escape' && tipFor) hideTip();
    if (pop) {
      const kind = pop.kind;
      if (k === 'Escape') { e.preventDefault(); e.stopPropagation(); close(true); return; }
      if (k === 'Tab' && pop.sheet) { trapSheet(e); e.stopPropagation(); return; }
      if (kind === 'select' || kind === 'combo') {
        if (k === 'ArrowDown') { e.preventDefault(); moveActive(1); } else if (k === 'ArrowUp') { e.preventDefault(); moveActive(-1); }
        else if (k === 'Home' && kind === 'select') { e.preventDefault(); moveActive('home'); } else if (k === 'End' && kind === 'select') { e.preventDefault(); moveActive('end'); }
        else if (k === 'PageDown') { e.preventDefault(); moveActive(8); } else if (k === 'PageUp') { e.preventDefault(); moveActive(-8); }
        else if (k === 'Enter' || (k === ' ' && kind === 'select')) { e.preventDefault(); pick(pop.active); }
        else if (k === 'Tab') { close(true); return; }
        else if (kind === 'select' && k.length === 1 && !e.ctrlKey && !e.metaKey && !e.altKey) { e.preventDefault(); typeahead(k); }
        e.stopPropagation(); return;
      }
      if (kind === 'menu') {
        const items = $$('.mi', pop.content); const i = items.indexOf(document.activeElement);
        if (k === 'ArrowDown') { e.preventDefault(); items[(i + 1) % items.length].focus(); } else if (k === 'ArrowUp') { e.preventDefault(); items[(i - 1 + items.length) % items.length].focus(); }
        else if (k === 'Home') { e.preventDefault(); items[0].focus(); } else if (k === 'End') { e.preventDefault(); items[items.length - 1].focus(); }
        else if (k === 'Tab') { close(true); return; }
        else if (k.length === 1 && !e.ctrlKey && !e.metaKey) { const hit = items.find((x, j) => j !== i && x.textContent.trim().toLowerCase().startsWith(k.toLowerCase())); if (hit) hit.focus(); }
        e.stopPropagation(); return;
      }
      if (kind === 'date' && tgt.matches('[data-ui-day]')) {
        const map = { ArrowLeft: -1, ArrowRight: 1, ArrowUp: -7, ArrowDown: 7 };
        if (map[k]) { e.preventDefault(); calMove(map[k]); }
        else if (k === 'PageUp' || k === 'PageDown') { e.preventDefault(); const v = pop.view; const d = new Date(v.y, v.m - 1 + (k === 'PageDown' ? 1 : -1), Math.min(v.d, 28)); pop.view = { y: d.getFullYear(), m: d.getMonth() + 1, d: d.getDate() }; drawCal(true); }
        else if (k === 'Home' || k === 'End') { e.preventDefault(); const dow = (new Date(pop.view.y, pop.view.m - 1, pop.view.d).getDay() + 6) % 7; calMove(k === 'Home' ? -dow : 6 - dow); }
        e.stopPropagation();
      }
      if ((kind === 'sound' || kind === 'date') && k === 'Tab') { // keep focus inside
        const host = compact() ? $('.bsheet') : $('.pop'); const f = $$('button:not([disabled]):not([tabindex="-1"]), input:checked, [tabindex="0"]', host);
        const i = f.indexOf(document.activeElement);
        if (e.shiftKey && i <= 0) { e.preventDefault(); f[f.length - 1].focus(); } else if (!e.shiftKey && i === f.length - 1) { e.preventDefault(); f[0].focus(); }
        e.stopPropagation();
      }
      return;
    }
    // closed triggers
    if (tgt.matches('[data-ui="select"],[data-ui="combo"],[data-ui="menu"],[data-ui="date"],[data-ui="sound"]') && (k === 'ArrowDown' || k === 'ArrowUp')) { e.preventDefault(); e.stopPropagation(); open(tgt); return; }
    if (tgt.matches('[role="spinbutton"]')) {
      const part = tgt.dataset.part; const bind = tgt.dataset.bind;
      const steps = { ArrowUp: 1, ArrowDown: -1, PageUp: part === 'h' ? 3 : 10, PageDown: part === 'h' ? -3 : -10 };
      if (steps[k] !== undefined) { e.preventDefault(); e.stopPropagation(); stepTime(bind, part, steps[k]); refocus(tgt.id); return; }
      if (/^[0-9]$/.test(k)) {
        e.preventDefault(); e.stopPropagation(); const now = Date.now();
        digits = digits.id === tgt.id && now - digits.t < 1200 ? { id: tgt.id, s: (digits.s + k).slice(-2), t: now } : { id: tgt.id, s: k, t: now };
        const b = UI.binds[bind]; let [h, m] = b.get().split(':').map(Number); const n = Number(digits.s);
        if (part === 'h' && n <= 23) h = n; if (part === 'm' && n <= 59) m = n;
        b.set(String(h).padStart(2, '0') + ':' + String(m).padStart(2, '0')); refocus(tgt.id); return;
      }
    }
    if (tgt.matches('[role="tab"]') && (k === 'ArrowRight' || k === 'ArrowLeft' || k === 'Home' || k === 'End')) {
      const tabs = $$('[role="tab"]', tgt.closest('[role="tablist"]')); const i = tabs.indexOf(tgt);
      const n = k === 'Home' ? 0 : k === 'End' ? tabs.length - 1 : (i + (k === 'ArrowRight' ? 1 : -1) + tabs.length) % tabs.length;
      e.preventDefault(); e.stopPropagation(); const id = tabs[n].id; tabs[n].click(); setTimeout(() => { const x = document.getElementById(id); if (x) x.focus(); }, 0);
    }
  }, true);
  addEventListener('resize', () => { if (pop) close(false); hideTip(); });
  addEventListener('hashchange', () => { if (pop) close(false); if (dlg) closeDlg(); hideTip(); });

  /* the static specimens on system.html call this to show an open popover in place */
  UI.afterRender = () => { if (pop && !pop.trigger.isConnected) { (pop.inert || []).forEach((el) => { el.inert = false; el.removeAttribute('aria-hidden'); }); root().innerHTML = ''; pop = null; } if (tipFor && !tipFor.isConnected) hideTip(); if (window.Morph) Morph.indicators(); };
  UI.staticOpen = (container) => { container.querySelectorAll('.ui-src[data-static]').forEach((s) => { s.hidden = false; }); };
  window.UI = UI;
})();
