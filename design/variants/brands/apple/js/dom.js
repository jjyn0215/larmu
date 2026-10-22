/* DOM 헬퍼 · 아이콘 · 공통 컨트롤.
   모든 문자열은 텍스트 노드(textContent)로만 넣는다. innerHTML은 쓰지 않는다. */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const SVGNS = 'http://www.w3.org/2000/svg';

  function append(el, kids) {
    for (const c of kids) {
      if (c == null || c === false || c === true) continue;
      if (Array.isArray(c)) append(el, c);
      else if (c instanceof Node) el.appendChild(c);
      else el.appendChild(document.createTextNode(String(c)));
    }
  }

  /** h('button.btn.primary', {onclick}, '저장') — 태그 뒤 .class 표기 지원 */
  function h(sel, props, ...kids) {
    const parts = sel.split('.');
    const el = document.createElement(parts[0] || 'div');
    if (parts.length > 1) el.className = parts.slice(1).join(' ');
    if (props) {
      for (const [k, v] of Object.entries(props)) {
        if (v == null || v === false) continue;
        if (k === 'class') el.className = (el.className ? el.className + ' ' : '') + v;
        else if (k === 'style' && typeof v === 'object') {
          for (const [sk, sv] of Object.entries(v)) {
            if (sk.startsWith('--')) el.style.setProperty(sk, sv); else el.style[sk] = sv;
          }
        } else if (k === 'dataset') Object.assign(el.dataset, v);
        else if (k === 'text') el.textContent = v;
        else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2), v);
        else if (k === 'value') el.value = v;
        else if (v === true) el.setAttribute(k, '');
        else el.setAttribute(k, String(v));
      }
    }
    append(el, kids);
    return el;
  }

  /* 직접 그린 24×24 선 아이콘(경로 데이터만, 외부 심볼 미사용) */
  const P = {
    plus: ['M12 5v14', 'M5 12h14'],
    chevR: ['M9.5 5.5 16 12l-6.5 6.5'],
    chevL: ['M14.5 5.5 8 12l6.5 6.5'],
    chevD: ['M6 9.5l6 6 6-6'],
    updown: ['M8 9.5l4-4 4 4', 'M8 14.5l4 4 4-4'],
    xmark: ['M6.5 6.5l11 11', 'M17.5 6.5l-11 11'],
    check: ['M5 12.5l4.5 4.5L19 7.5'],
    minus: ['M6.5 12h11'],
    person: ['M12 11.6a3.8 3.8 0 1 0 0-7.6 3.8 3.8 0 0 0 0 7.6z', 'M4.8 20.2c.9-3.9 3.6-5.8 7.2-5.8s6.3 1.9 7.2 5.8'],
    people: ['M9 11.4a3.3 3.3 0 1 0 0-6.6 3.3 3.3 0 0 0 0 6.6z', 'M2.8 19.4c.7-3.4 3-5.2 6.2-5.2s5.5 1.8 6.2 5.2', 'M16.2 11.2a2.7 2.7 0 1 0 0-5.4', 'M17 14.3c2.3.3 3.8 1.9 4.3 4.6'],
    personPlus: ['M10 11.6a3.8 3.8 0 1 0 0-7.6 3.8 3.8 0 0 0 0 7.6z', 'M2.8 20.2c.9-3.9 3.6-5.8 7.2-5.8 1.6 0 3 .4 4.1 1.1', 'M18.5 13.5v7', 'M15 17h7'],
    sunrise: ['M3.5 18.5h17', 'M7 18.5a5 5 0 0 1 10 0', 'M12 4.5v3.2', 'M4.9 9.6l2.1 1.9', 'M19.1 9.6 17 11.5', 'M8.5 21.5h7'],
    history: ['M4.6 12.4a7.6 7.6 0 1 0 2.3-5.6', 'M4.2 4.6v3.9h3.9', 'M12 8.2v4.3l2.9 1.8'],
    alarm: ['M12 20.5a7.3 7.3 0 1 0 0-14.6 7.3 7.3 0 0 0 0 14.6z', 'M12 9.6v3.7l2.4 1.5', 'M5.2 3.8 2.8 6.1', 'M18.8 3.8l2.4 2.3'],
    bell: ['M6.5 16.5V11a5.5 5.5 0 0 1 11 0v5.5l1.5 1.8H5z', 'M10 20.5h4'],
    bellSlash: ['M3.5 3.5l17 17', 'M8 6.6A5.5 5.5 0 0 1 17.5 11v4.2', 'M6.5 10.6v5.9L5 18.3h11', 'M10 20.5h4'],
    lock: ['M6.8 10.8h10.4a1.8 1.8 0 0 1 1.8 1.8v6.1a1.8 1.8 0 0 1-1.8 1.8H6.8A1.8 1.8 0 0 1 5 18.7v-6.1a1.8 1.8 0 0 1 1.8-1.8z', 'M8.3 10.8V8a3.7 3.7 0 0 1 7.4 0v2.8'],
    eyeSlash: ['M3.5 3.5l17 17', 'M10.2 5.7A9.9 9.9 0 0 1 12 5.5c4.6 0 7.8 3.6 9 6.5-.5 1.2-1.3 2.5-2.4 3.6', 'M6.4 7.4C4.7 8.6 3.6 10.3 3 12c1.2 2.9 4.4 6.5 9 6.5 1.6 0 3-.4 4.2-1.1', 'M9.9 9.9a3 3 0 0 0 4.2 4.2'],
    shield: ['M12 3.2l7 2.9v5.5c0 4.5-3 7.9-7 9.3-4-1.4-7-4.8-7-9.3V6.1z', 'M9 12l2.2 2.2L15.2 10'],
    toggle: ['M8 7h8a5 5 0 0 1 0 10H8A5 5 0 0 1 8 7z', 'M16 14.6a2.6 2.6 0 1 0 0-5.2 2.6 2.6 0 0 0 0 5.2z'],
    link: ['M10 14a4 4 0 0 0 5.7 0l3.1-3.1a4 4 0 0 0-5.7-5.7l-1.2 1.2', 'M14 10a4 4 0 0 0-5.7 0l-3.1 3.1a4 4 0 0 0 5.7 5.7l1.2-1.2'],
    copy: ['M10 8.5h8a1.5 1.5 0 0 1 1.5 1.5v8a1.5 1.5 0 0 1-1.5 1.5h-8A1.5 1.5 0 0 1 8.5 18v-8A1.5 1.5 0 0 1 10 8.5z', 'M15.5 8.5V6A1.5 1.5 0 0 0 14 4.5H6A1.5 1.5 0 0 0 4.5 6v8A1.5 1.5 0 0 0 6 15.5h2.5'],
    battery: ['M4.6 8h12.8A1.6 1.6 0 0 1 19 9.6v4.8a1.6 1.6 0 0 1-1.6 1.6H4.6A1.6 1.6 0 0 1 3 14.4V9.6A1.6 1.6 0 0 1 4.6 8z', 'M21 10.8v2.4', 'M6 11h5v2H6z'],
    speaker: ['M4 9.6h3.3L12 6v12l-4.7-3.6H4z', 'M15.4 9.2a4 4 0 0 1 0 5.6', 'M17.9 6.7a7.5 7.5 0 0 1 0 10.6'],
    wifiSlash: ['M3.5 3.5l17 17', 'M2.5 9a14 14 0 0 1 4.3-2.7', 'M10.5 5.6A14 14 0 0 1 21.5 9', 'M5.6 12.4a9.5 9.5 0 0 1 3.3-2', 'M14.8 10.3a9.5 9.5 0 0 1 3.6 2.1', 'M12 19h.01', 'M9 15.6a4.4 4.4 0 0 1 6 0'],
    phone: ['M8.6 3h6.8A1.6 1.6 0 0 1 17 4.6v14.8a1.6 1.6 0 0 1-1.6 1.6H8.6A1.6 1.6 0 0 1 7 19.4V4.6A1.6 1.6 0 0 1 8.6 3z', 'M11 18h2'],
    tablet: ['M5.6 3h12.8A1.6 1.6 0 0 1 20 4.6v14.8a1.6 1.6 0 0 1-1.6 1.6H5.6A1.6 1.6 0 0 1 4 19.4V4.6A1.6 1.6 0 0 1 5.6 3z', 'M11 18h2'],
    monitor: ['M4.6 4.5h14.8a1.6 1.6 0 0 1 1.6 1.6v8.8a1.6 1.6 0 0 1-1.6 1.6H4.6A1.6 1.6 0 0 1 3 14.9V6.1a1.6 1.6 0 0 1 1.6-1.6z', 'M8.5 20h7', 'M12 16.5V20'],
    info: ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18z', 'M12 11v5.2', 'M12 7.7v.2'],
    warn: ['M10.4 4.6a1.8 1.8 0 0 1 3.2 0l7.1 12.9a1.8 1.8 0 0 1-1.6 2.7H4.9a1.8 1.8 0 0 1-1.6-2.7z', 'M12 9.6v4', 'M12 16.8v.2'],
    zzz: ['M4.5 6.5h5l-5 6h5', 'M12.5 11h4l-4 5h4', 'M17.5 4h3.2l-3.2 3.8h3.2'],
    applied: ['M5 4.5v6a3.5 3.5 0 0 0 3.5 3.5H19', 'M15 10l4 4-4 4'],
    question: ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18z', 'M9.6 9.6a2.5 2.5 0 1 1 3.4 2.3c-.6.3-1 .8-1 1.5v.6', 'M12 16.9v.2'],
    trash: ['M4.5 7h15', 'M9.5 7V4.8h5V7', 'M6.5 7l.9 12.2a1.5 1.5 0 0 0 1.5 1.3h6.2a1.5 1.5 0 0 0 1.5-1.3L17.5 7'],
    globe: ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18z', 'M3 12h18', 'M12 3c2.4 2.5 3.5 5.5 3.5 9s-1.1 6.5-3.5 9c-2.4-2.5-3.5-5.5-3.5-9s1.1-6.5 3.5-9z'],
    moon: ['M19.5 14.8A7.8 7.8 0 1 1 9.2 4.5a6.2 6.2 0 0 0 10.3 10.3z'],
    calendar: ['M5.5 5h13A2 2 0 0 1 20.5 7v11.5a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z', 'M3.5 10h17', 'M8 3v4', 'M16 3v4'],
    download: ['M12 4v11', 'M7.5 10.5 12 15l4.5-4.5', 'M5 20h14'],
    hand: ['M8 12.5V6.2a1.4 1.4 0 0 1 2.8 0V11', 'M10.8 10.6V4.9a1.4 1.4 0 0 1 2.8 0v5.7', 'M13.6 10.6V5.9a1.4 1.4 0 0 1 2.8 0v6', 'M16.4 11.5V8.9a1.4 1.4 0 0 1 2.8 0v5.3c0 3.8-2.8 6.8-6.6 6.8h-.8c-2.3 0-3.8-1-5.1-2.9l-2.4-3.6a1.4 1.4 0 0 1 2.3-1.6L8 14.7'],
    sparkle: ['M12 3.5l1.9 5.1 5.1 1.9-5.1 1.9L12 17.5l-1.9-5.1L5 10.5l5.1-1.9z', 'M18.5 16.5l.8 2.2 2.2.8-2.2.8-.8 2.2-.8-2.2-2.2-.8 2.2-.8z'],
    edit: ['M15.2 5.2l3.6 3.6', 'M4.5 19.5l1-4.4L15.6 5a1.6 1.6 0 0 1 2.3 0l1.1 1.1a1.6 1.6 0 0 1 0 2.3L8.9 18.5z']
  };

  function icon(name, size = 22, cls = '') {
    const svg = document.createElementNS(SVGNS, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('width', size);
    svg.setAttribute('height', size);
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '1.9');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    svg.setAttribute('aria-hidden', 'true');
    svg.setAttribute('focusable', 'false');
    svg.setAttribute('class', 'ic ' + cls);
    for (const d of (P[name] || P.info)) {
      const p = document.createElementNS(SVGNS, 'path');
      p.setAttribute('d', d);
      svg.appendChild(p);
    }
    return svg;
  }

  /** iOS식 스위치. 상태는 즉시 바꾸고 화면 재구성은 전환이 끝난 뒤(refreshSoon) */
  function toggle(on, opts = {}) {
    const btn = h('button.switch', {
      type: 'button', role: 'switch', 'aria-checked': String(!!on),
      'aria-label': opts.label, 'aria-describedby': opts.describedby,
      disabled: opts.disabled, 'data-k': opts.k
    }, h('span.switch-track', { 'aria-hidden': 'true' }, h('span.switch-knob')));
    btn.addEventListener('click', () => {
      if (btn.disabled || btn.dataset.busy) return;
      const next = btn.getAttribute('aria-checked') !== 'true';
      if (opts.confirmOn && next) { opts.confirmOn(); return; } // 켜기 전에 동의 시트
      btn.dataset.busy = '1';
      btn.setAttribute('aria-checked', String(next));
      opts.onChange && opts.onChange(next);
      setTimeout(() => { delete btn.dataset.busy; }, 260);
    });
    return btn;
  }

  /** iOS식 세그먼트(라디오 그룹). 선택 표시가 스프링으로 미끄러진다 */
  function segmented(options, value, onChange, label, k) {
    const wrap = h('div.seg', { role: 'radiogroup', 'aria-label': label, 'data-k': k, style: { '--n': options.length } });
    const thumb = h('span.seg-thumb', { 'aria-hidden': 'true' });
    wrap.appendChild(thumb);
    const idx = Math.max(0, options.findIndex(o => o.value === value));
    thumb.style.transform = `translateX(${idx * 100}%)`;
    options.forEach((o, i) => {
      const b = h('button.seg-btn', {
        type: 'button', role: 'radio', 'aria-checked': String(i === idx), tabindex: i === idx ? '0' : '-1',
        'data-k': k ? `${k}-${i}` : null, disabled: o.disabled
      }, o.label);
      b.addEventListener('click', () => select(i));
      b.addEventListener('keydown', e => {
        const d = e.key === 'ArrowRight' ? 1 : e.key === 'ArrowLeft' ? -1 : 0;
        if (!d) return;
        e.preventDefault();
        let j = i;
        do { j = (j + d + options.length) % options.length; } while (options[j].disabled && j !== i);
        select(j, true);
      });
      wrap.appendChild(b);
    });
    function select(i, focus) {
      const btns = wrap.querySelectorAll('.seg-btn');
      const cur = [...btns].findIndex(b => b.getAttribute('aria-checked') === 'true');
      if (i === cur) return;
      btns.forEach((b, j) => { b.setAttribute('aria-checked', String(j === i)); b.tabIndex = j === i ? 0 : -1; });
      if (focus) btns[i].focus();
      LA.motion.slideThumb(thumb, cur, i);
      onChange(options[i].value);
    }
    return wrap;
  }

  /** 체크 표시 선택 목록(Freeform “Who Can Access” 패턴) */
  function checklist(options, value, onChange, label, k) {
    return h('div.list', { role: 'radiogroup', 'aria-label': label },
      options.map((o, i) => h('button.row.row-btn.check-row', {
        type: 'button', role: 'radio', 'aria-checked': String(o.value === value), disabled: o.disabled,
        'data-k': `${k}-${i}`, onclick: () => { if (o.value !== value) onChange(o.value); }
      },
      h('span.row-main', null, h('span.row-title', null, o.label), o.sub ? h('span.row-sub', null, o.sub) : null),
      h('span.check-mark', { 'aria-hidden': 'true' }, o.value === value ? icon('check', 22) : null)))
    );
  }

  /** 둥근 유리 버튼(내비게이션 바·시트 머리) — 48px */
  function circleBtn(name, label, onClick, cls = '', disabled = false) {
    return h('button.circle-btn' + (cls ? '.' + cls.split(' ').join('.') : ''), {
      type: 'button', 'aria-label': label, title: label, onclick: onClick, disabled
    }, icon(name, 22));
  }
  /** 알약형 텍스트 버튼 */
  function capsule(label, onClick, cls = '', extra = {}) {
    return h('button.capsule' + (cls ? '.' + cls.split(' ').join('.') : ''), Object.assign({ type: 'button', onclick: onClick }, extra), label);
  }

  function pad(n) { return String(n).padStart(2, '0'); }

  LA.dom = { h, icon, toggle, segmented, checklist, circleBtn, capsule, pad };
})(window.LA);
