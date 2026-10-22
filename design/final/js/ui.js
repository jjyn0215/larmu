/* 알람 앱 최종 시안 — 공통 컴포넌트(앱·웹 공용). 문자열은 모두 LA.t(사전), 사용자 입력은 textContent.
   Compose 이식 대응: sw=Switch, seg=SingleChoiceSegmentedButtonRow(모양은 알약), statusIcon=Canvas 컴포저블, dial24=Canvas + semantics. */
(function () {
  'use strict';
  const { h, s, icon, t } = LA;
  const UI = (LA.ui = {});

  UI.sw = function (on, label, onchange, opts) {
    return h('button', { class: 'sw', role: 'switch', 'aria-checked': on ? 'true' : 'false', 'aria-label': label, disabled: opts && opts.disabled,
      'data-k': opts && opts.k, onclick: (e) => { e.stopPropagation(); onchange(!on); } });
  };
  UI.radioKeys = function (e, group) {
    const keys = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 };
    if (!(e.key in keys)) return;
    e.preventDefault();
    const items = Array.from(group.querySelectorAll('[role=radio]'));
    const i = items.indexOf(document.activeElement);
    const rtl = getComputedStyle(group).direction === 'rtl' && (e.key === 'ArrowRight' || e.key === 'ArrowLeft') ? -1 : 1;
    items[(i + keys[e.key] * rtl + items.length) % items.length].focus();
  };
  UI.seg = function (label, options, value, onpick, k) {
    const idx = options.findIndex((o) => o.v === value);
    const g = h('div', { class: 'seg', role: 'radiogroup', 'aria-label': label, 'data-seg': k || label, 'data-i': String(idx),
      style: { '--n': String(options.length), '--i': String(Math.max(0, idx)) } },
      h('span', { class: 'seg-thumb', 'aria-hidden': 'true', hidden: idx < 0 }));
    options.forEach((o) => {
      const dis = !!o.disabled;
      g.append(h('button', { role: 'radio', 'aria-checked': value === o.v ? 'true' : 'false', 'aria-disabled': dis ? 'true' : null,
        'data-k': (k || label) + '-' + o.v, tabindex: value === o.v ? '0' : '-1', 'aria-describedby': o.desc || null,
        onclick: () => { if (dis) { if (o.why) LA.mobile.toast(o.why); return; } onpick(o.v); },
        onkeydown: (e) => UI.radioKeys(e, g) }, o.label));
    });
    return g;
  };
  UI.badge = function (text, kind, extra) {
    return h('span', { class: 'badge' + (kind ? ' b-' + kind : '') }, extra || h('span', { class: 'dot', 'aria-hidden': 'true' }), text);
  };
  UI.orb = function (colors, size, text, vt) {
    return h('span', { class: 'orb', 'aria-hidden': 'true', 'data-vt-orb': vt, style: { width: size + 'px', height: size + 'px', '--o1': colors[0], '--o2': colors[1], '--o3': colors[2], 'font-size': Math.round(size * 0.36) + 'px' } }, text || '');
  };
  UI.iconBtn = function (name, label, onclick, k, extra) {
    return h('button', { class: 'icon-btn', 'aria-label': label, onclick, 'data-k': k }, icon(name), extra || null);
  };
  /* Android 작은 상단 앱 바: 시작 쪽 뒤로(←)·제목 시작 정렬·끝 쪽 동작. 가운데 제목은 iOS 관례라 쓰지 않음 */
  UI.subbar = function (title, left, right) {
    return h('header', { class: 'subbar' }, left || null, h('h1', { id: 'scr-title', tabindex: '-1' }, title), h('span', { class: 'sb-acts' }, right || null));
  };
  UI.backBtn = function (k) { return UI.iconBtn('back', t('a11y.back'), () => LA.mobile.back(), k || 'nav-back'); };
  UI.appHead = function (kicker, title, acts) {
    return h('header', { class: 'apphead' },
      h('div', { class: 'ah-t' }, h('p', { class: 'kicker' }, kicker), h('h1', { id: 'scr-title', tabindex: '-1' }, title)),
      h('div', { class: 'acts' }, acts));
  };

  /* 큰 가는 숫자 시각: 24시간이면 07:00, 12시간이면 7:00 + 오전/AM(작게) */
  UI.bigTime = function (hh, mm, attrs) {
    const p = LA.fmt.timeParts(hh, mm);
    const el = h('span', Object.assign({ class: 'tm thin' }, attrs || {}));
    if (p.ap && p.apFirst) el.append(h('span', { class: 'ap' }, p.ap));
    el.append(p.main);
    if (p.ap && !p.apFirst) el.append(h('span', { class: 'ap' }, p.ap));
    return el;
  };

  /* 기기 적용 상태 아이콘 — Linear의 원형 진행 문법을 시안 A의 ‘궤도 링’으로 다시 그림.
     queued 점선 링 · saved 1/4 궤도 + 해 · delivered 1/2 궤도 + 해 · applied 완성된 링 + 체크 · failed ! · off 빈 링 */
  const ST_P = { queued: 0, saved: 0.25, delivered: 0.5, applied: 1, failed: 0, off: 0 };
  UI.statusIcon = function (state, opts) {
    const o = opts || {};
    const z = o.size || 20;
    const p = ST_P[state] == null ? 0 : ST_P[state];
    const svg = s('svg', { viewBox: '0 0 20 20', width: z, height: z, class: 'st st-' + state, 'data-st': state, 'data-stk': o.key || null,
      role: o.label === false ? null : 'img', 'aria-label': o.label === false ? null : (o.label || t('st.' + state)), 'aria-hidden': o.label === false ? 'true' : null, focusable: 'false' });
    svg.append(s('circle', { class: 'st-track', cx: 10, cy: 10, r: 7.5 }));
    if (state === 'failed') {
      svg.append(s('path', { class: 'st-mark', d: 'M10 6.2v4.6' }), s('circle', { class: 'st-dot', cx: 10, cy: 13.6, r: 1.1 }));
    } else if (p > 0) {
      svg.append(s('circle', { class: 'st-arc', cx: 10, cy: 10, r: 7.5, pathLength: 1, 'stroke-dasharray': (p >= 1 ? 1 : p) + ' 1', transform: 'rotate(-90 10 10)' }));
      if (p < 1) {
        const ang = p * Math.PI * 2 - Math.PI / 2;
        svg.append(s('circle', { class: 'st-sun', cx: (10 + 7.5 * Math.cos(ang)).toFixed(2), cy: (10 + 7.5 * Math.sin(ang)).toFixed(2), r: 2 }));
      } else svg.append(s('path', { class: 'st-check', d: 'M6.4 10.3l2.4 2.4 4.8-5', pathLength: 1 }));
    }
    return svg;
  };
  UI.statusLine = function (state, extra, key) {
    return h('span', { class: 'st-line st-l-' + state }, UI.statusIcon(state, { label: false, key }), h('span', null, t('st.' + state) + (extra ? ' · ' + extra : '')));
  };

  /* ---------- 24시간 다이얼(자정 위·정오 아래, 해·달 표식) ---------- */
  const C = 150, R = 134;
  function pt(min, r) { const a = (min / 1440) * Math.PI * 2 - Math.PI / 2; return [C + r * Math.cos(a), C + r * Math.sin(a)]; }
  function arcPath(fromMin, toMin) {
    const d = (toMin - fromMin + 1440) % 1440;
    if (d < 1) return '';
    const [x1, y1] = pt(fromMin, R), [x2, y2] = pt(fromMin + d, R);
    return 'M' + x1.toFixed(2) + ' ' + y1.toFixed(2) + ' A' + R + ' ' + R + ' 0 ' + (d > 720 ? 1 : 0) + ' 1 ' + x2.toFixed(2) + ' ' + y2.toFixed(2);
  }
  /* opts: {nowMin, targetMin, showArc, handle} → {svg, update(targetMin, showArc)} */
  UI.dial24 = function (opts) {
    const gid = 'arcg-' + Math.random().toString(36).slice(2, 7);
    const svg = s('svg', { viewBox: '0 0 300 300', 'aria-hidden': 'true', focusable: 'false' });
    svg.append(s('defs', null, s('linearGradient', { id: gid, x1: '0', y1: '0', x2: '1', y2: '1' },
      s('stop', { offset: '0', 'stop-color': 'var(--arc-a)' }), s('stop', { offset: '1', 'stop-color': 'var(--arc-b)' }))),
    s('circle', { class: 'track', cx: C, cy: C, r: R }));
    for (let i = 0; i < 48; i++) {
      const major = i % 12 === 0, hour = i % 2 === 0;
      const [x1, y1] = pt(i * 30, R - 8), [x2, y2] = pt(i * 30, R - (major ? 18 : hour ? 13 : 11));
      svg.append(s('line', { class: 'tick' + (major ? ' major' : ''), x1, y1, x2, y2 }));
    }
    [[360, LA.h12() ? '6a' : '6'], [1080, LA.h12() ? '6p' : '18']].forEach(([m, tx]) => {
      const [x, y] = pt(m, R - 32);
      svg.append(s('text', { class: 'dlabel', x, y: y + 4, 'text-anchor': 'middle' }, tx));
    });
    const sunG = s('g', { transform: 'translate(' + (C - 9) + ' ' + (C + R - 41) + ') scale(.75)', stroke: 'var(--arc-b)', fill: 'none', 'stroke-width': 1.8, 'stroke-linecap': 'round' });
    ['M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8z', 'M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6l1.4 1.4M17 17l1.4 1.4M5.6 18.4L7 17M17 7l1.4-1.4'].forEach((d) => sunG.append(s('path', { d })));
    const moonG = s('g', { transform: 'translate(' + (C - 9) + ' ' + (C - R + 23) + ') scale(.75)', stroke: 'var(--arc-a)', fill: 'none', 'stroke-width': 1.8, 'stroke-linecap': 'round' });
    moonG.append(s('path', { d: 'M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z' }));
    svg.append(sunG, moonG);
    const arc = s('path', { class: 'arc', stroke: 'url(#' + gid + ')', d: '' });
    const nowDot = s('circle', { class: 'nowdot', r: 4, cx: 0, cy: 0 });
    const target = s('circle', { class: opts.handle ? 'handle' : 'target', r: opts.handle ? 15 : 7, cx: 0, cy: 0 });
    svg.append(arc, nowDot, target);
    function update(targetMin, showArc) {
      arc.setAttribute('d', showArc ? arcPath(opts.nowMin, targetMin) : '');
      const [nx, ny] = pt(opts.nowMin, R); nowDot.setAttribute('cx', nx); nowDot.setAttribute('cy', ny);
      const [tx, ty] = pt(targetMin, R); target.setAttribute('cx', tx); target.setAttribute('cy', ty);
    }
    update(opts.targetMin, opts.showArc);
    return { svg, update };
  };
  UI.nowMinLocal = function () { const z = LA.zoned(LA.TZ, LA.nowMs()); return z.h * 60 + z.mi; };
  /* 글자 크기 150% 이상: 다이얼 가운데에는 시각만 두고 설명은 링 밖으로(Compose: LocalDensity.fontScale 분기) */
  UI.big = () => LA.store.ui.fscale >= 1.5;

  /* ---------- 시트(M3 하단 시트: 화면 아래에 붙고 위 모서리만 둥금, 끌기 손잡이) ---------- */
  UI.sheetWrap = function (title, body, acts, opts) {
    const o = opts || {};
    const handle = h('button', { class: 'handle-btn', 'aria-label': t('a11y.closeSheet'), 'data-k': 'sheet-handle', onclick: () => LA.mobile.closeSheet() }, h('span', { class: 'handle', 'aria-hidden': 'true' }));
    const sheet = h('div', { class: 'sheet' + (o.cls ? ' ' + o.cls : ''), role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'sh-t', 'data-sheet': o.name || null },
      handle, o.step ? h('p', { class: 'sheet-step' }, o.step) : null, h('h2', { id: 'sh-t' }, title), body, acts ? h('div', { class: 'acts' + (o.row ? ' row2' : '') }, acts) : null);
    LA.motion.sheetDrag(handle, sheet);
    return sheet;
  };
  /* M3 대화상자: 위험한 확인(삭제·버리기·나가기)에만. 제목 시작 정렬, 동작은 끝 정렬 텍스트 버튼 */
  UI.dialogWrap = function (title, body, acts, opts) {
    return h('div', { class: 'dialog' + (opts && opts.system ? ' sysdlg' : ''), role: 'alertdialog', 'aria-modal': 'true', 'aria-labelledby': 'dl-t', 'aria-describedby': 'dl-b' },
      opts && opts.icon ? h('span', { class: 'dl-ic', 'aria-hidden': 'true' }, icon(opts.icon, 24)) : null,
      h('h2', { id: 'dl-t' }, title), h('div', { id: 'dl-b', class: 'dl-body' }, body), h('div', { class: 'dl-acts' }, acts));
  };
  UI.listRow = function (ic, t1, t2, end, attrs) {
    return h('div', Object.assign({ class: 'row' }, attrs || {}), ic ? (typeof ic === 'string' ? icon(ic, 22) : ic) : null,
      h('div', { class: 'grow' }, h('div', { class: 't1' }, t1), t2 ? h('div', { class: 't2' }, t2) : null), end || null);
  };
  UI.rowBtn = function (ic, t1, t2, onclick, k, end) {
    return h('button', { class: 'row row-btn', 'data-k': k, onclick }, ic ? icon(ic, 22) : null,
      h('span', { class: 'grow' }, h('span', { class: 't1' }, t1), t2 ? h('span', { class: 't2' }, t2) : null), end || icon('chev', 20));
  };
})();
