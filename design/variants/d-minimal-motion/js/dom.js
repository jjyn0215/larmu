/* DOM 헬퍼. 모든 문자열 자식은 텍스트 노드로 넣는다(사용자 입력 XSS 방지).
   innerHTML은 아래 고정 SVG 경로 상수에만 쓴다. */
(function () {
  function h(tag, attrs) {
    const el = document.createElement(tag);
    if (attrs) {
      for (const k in attrs) {
        const v = attrs[k];
        if (v === null || v === undefined || v === false) continue;
        if (k === 'class') el.className = v;
        else if (k === 'text') el.textContent = v;
        else if (k === 'style') el.setAttribute('style', v);
        else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2), v);
        else if (k === 'value') el.value = v;
        else if (k === 'checked' || k === 'disabled' || k === 'selected') el[k] = !!v;
        else el.setAttribute(k, v === true ? '' : String(v));
      }
    }
    for (let i = 2; i < arguments.length; i++) append(el, arguments[i]);
    return el;
  }
  function append(el, c) {
    if (c === null || c === undefined || c === false) return;
    if (Array.isArray(c)) { c.forEach((x) => append(el, x)); return; }
    if (c instanceof Node) { el.appendChild(c); return; }
    el.appendChild(document.createTextNode(String(c)));
  }

  /* 아이콘은 최소한만 — 1.6px 라인, 24 그리드 */
  const P = {
    plus: '<path d="M12 5v14M5 12h14"/>',
    back: '<path d="M15 5l-7 7 7 7"/>',
    chev: '<path d="M9 5l7 7-7 7"/>',
    close: '<path d="M6 6l12 12M18 6L6 18"/>',
    check: '<path d="M5 12.5l4.5 4.5L19 7.5"/>',
    up: '<path d="M6 15l6-6 6 6"/>',
    down: '<path d="M6 9l6 6 6-6"/>',
    person: '<circle cx="12" cy="8.5" r="3.5"/><path d="M5 20c.8-3.6 3.6-5.5 7-5.5s6.2 1.9 7 5.5"/>',
    dot: '<circle cx="12" cy="12" r="4" fill="currentColor" stroke="none"/>',
    link: '<path d="M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1"/><path d="M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1"/>',
    copy: '<rect x="8" y="8" width="11" height="11" rx="2"/><path d="M5 15V6a1 1 0 0 1 1-1h9"/>',
    google: '<circle cx="12" cy="12" r="8"/><path d="M12 12h7"/>'
  };
  function icon(name, cls) {
    const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    s.setAttribute('viewBox', '0 0 24 24');
    s.setAttribute('aria-hidden', 'true');
    s.setAttribute('focusable', 'false');
    s.setAttribute('class', 'ic' + (cls ? ' ' + cls : ''));
    s.innerHTML = P[name] || '';
    return s;
  }

  /* 공통 위젯 */
  function sw(on, label, onchange, opts) {
    opts = opts || {};
    const b = h('button', {
      type: 'button', class: 'sw' + (on ? ' on' : ''), role: 'switch', 'aria-checked': on ? 'true' : 'false',
      'aria-label': label, disabled: opts.disabled, 'data-k': opts.key || ('sw:' + label),
      onclick: (e) => { e.stopPropagation(); onchange(!on); }
    }, h('span', { class: 'sw-glow' }), h('span', { class: 'sw-track' }, h('span', { class: 'sw-fill' }), h('span', { class: 'sw-thumb' })));
    return b;
  }
  function seg(options, value, onchange, label, opts) {
    opts = opts || {};
    const key = opts.key || label;
    const g = h('div', { class: 'seg' + (opts.small ? ' seg-s' : ''), role: 'radiogroup', 'aria-label': label, 'data-seg': key },
      h('span', { class: 'seg-ind', 'aria-hidden': 'true' }));
    options.forEach((o) => {
      const sel = o.value === value;
      g.appendChild(h('button', {
        type: 'button', role: 'radio', 'aria-checked': sel ? 'true' : 'false', class: 'seg-b' + (sel ? ' sel' : ''),
        disabled: o.disabled, tabindex: sel ? '0' : '-1', 'data-k': key + ':' + o.value,
        onclick: () => { if (!sel) onchange(o.value); },
        onkeydown: (e) => {
          if (['ArrowRight', 'ArrowLeft'].indexOf(e.key) < 0) return;
          e.preventDefault();
          const en = options.filter((x) => !x.disabled);
          let i = en.findIndex((x) => x.value === value);
          i = (i + (e.key === 'ArrowRight' ? 1 : -1) + en.length) % en.length;
          window.focusNext = key + ':' + en[i].value;
          onchange(en[i].value);
        }
      }, o.label));
    });
    return g;
  }
  function label(text, extra) { return h('p', { class: 'lbl' + (extra ? ' ' + extra : '') }, text); }

  /* 오도미터 숫자: 자리마다 칸(.dg)을 만들어 바뀐 자리만 굴릴 수 있게 한다(motion.js).
     화면 낭독용 전체 문자열은 .sr 하나로, 칸들은 aria-hidden. opts.sr === false면 부모가 이미 숨김 */
  function odo(text, key, opts) {
    opts = opts || {};
    text = String(text);
    const v = h('span', { class: 'odo-v', 'aria-hidden': opts.sr === false ? null : 'true' });
    /* 칸은 글자마다 하나(.dg 숫자 / .dg-s 그 밖). 띄어쓰기에서만 줄이 바뀌도록 단어는 .odo-w로 묶는다 */
    let word = null;
    Array.from(text).forEach((ch) => {
      if (ch === ' ') { word = null; v.appendChild(h('span', { class: 'dg-s' }, ' ')); return; }
      if (!word) { word = h('span', { class: 'odo-w' }); v.appendChild(word); }
      word.appendChild(/\d/.test(ch) ? h('span', { class: 'dg' }, h('span', { class: 'dg-in' }, ch)) : h('span', { class: 'dg-s' }, ch));
    });
    return h('span', { class: 'odo', 'data-odo': key, 'data-val': text }, opts.sr === false ? null : h('span', { class: 'sr' }, text), v);
  }

  window.D = { h, icon, sw, seg, label, odo };
})();
