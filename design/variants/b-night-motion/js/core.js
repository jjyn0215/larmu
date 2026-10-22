/* 시안 B 공통 도구: DOM 빌더(문자열은 항상 텍스트 노드 → innerHTML 미사용), 아이콘, 시간 표기.
   실제 계획·회차 계산은 shared가 한다. 여기 계산은 화면 시연용 단순 계산(DST·시간대 환산 없음). */
(function () {
  'use strict';
  const B = window.B = {};
  const SVG_NS = 'http://www.w3.org/2000/svg';

  /* h(tag, attrs, ...children)
     attrs: class, text, on:{evt:fn}, style(객체), data-·aria- 등 기타 속성. 불리언 true → 빈 값 속성.
     children: 문자열·숫자 → createTextNode, 배열은 펼침, null/false 무시. */
  function h(tag, attrs, ...kids) {
    const el = document.createElement(tag);
    if (attrs) {
      for (const k of Object.keys(attrs)) {
        const v = attrs[k];
        if (v == null || v === false) continue;
        if (k === 'class') el.className = v;
        else if (k === 'text') el.textContent = String(v);
        else if (k === 'on') for (const e of Object.keys(v)) el.addEventListener(e, v[e]);
        else if (k === 'style') Object.assign(el.style, v);
        else if (k === 'value') el.value = v;
        else if (k === 'checked') el.checked = !!v;
        else if (v === true) el.setAttribute(k, '');
        else el.setAttribute(k, String(v));
      }
    }
    append(el, kids);
    return el;
  }
  function append(el, kids) {
    for (const c of kids) {
      if (c == null || c === false) continue;
      if (Array.isArray(c)) append(el, c);
      else if (c instanceof Node) el.appendChild(c);
      else el.appendChild(document.createTextNode(String(c)));
    }
  }
  B.h = h;

  /* 직접 그린 24px 라인 아이콘(경로 데이터만, 상표 없음). */
  const ICONS = {
    plus: ['M12 5v14M5 12h14'],
    moon: ['M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5z'],
    sun: ['M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8z', 'M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4'],
    sunrise: ['M3 18h18M6.5 18a5.5 5.5 0 0 1 11 0M12 5v4M5.6 9.6l1.4 1.4M18.4 9.6L17 11M8 21.5h8'],
    users: ['M9 11a3.5 3.5 0 1 0 0-7a3.5 3.5 0 1 0 0 7zM2.5 20a6.5 6.5 0 0 1 13 0M16 4.3a3.5 3.5 0 0 1 0 6.4M18 14.5a6.5 6.5 0 0 1 3.5 5.5'],
    clock: ['M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18zM12 7v5l3 2'],
    history: ['M3.5 12a8.5 8.5 0 1 0 2.6-6.1M3 4v4.5h4.5M12 7.5V12l3 2'],
    chevL: ['M15 5l-7 7 7 7'], chevR: ['M9 5l7 7-7 7'], chevU: ['M5 15l7-7 7 7'], chevD: ['M5 9l7 7 7-7'],
    gear: ['M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z', 'M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z'],
    bell: ['M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9M10.3 21a1.9 1.9 0 0 0 3.4 0'],
    snooze: ['M4 5h5l-5 6h5M13 11h7l-7 8h7'],
    check: ['M5 12.5l4.5 4.5L19 7.5'],
    x: ['M6 6l12 12M18 6L6 18'],
    link: ['M10 13a5 5 0 0 0 7.5.5l3-3a5 5 0 0 0-7-7l-1.7 1.7M14 11a5 5 0 0 0-7.5-.5l-3 3a5 5 0 0 0 7 7l1.7-1.7'],
    phone: ['M8 2h8a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2zM11 18h2'],
    globe: ['M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18zM3 12h18M12 3a14 14 0 0 1 0 18M12 3a14 14 0 0 0 0 18'],
    wifiOff: ['M3 3l18 18M8.5 16.5a5 5 0 0 1 7 0M5 12.9a10 10 0 0 1 5.2-2.7M19 12.9a10 10 0 0 0-2.3-1.6M2 8.8a15 15 0 0 1 4.2-2.6M22 8.8A15 15 0 0 0 10.7 5M12 20h.01'],
    lock: ['M6 11h12v10H6zM8 11V7a4 4 0 0 1 8 0v4'],
    shield: ['M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z', 'M9 12l2 2 4-4'],
    info: ['M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18zM12 11v6M12 7.5v.5'],
    alert: ['M12 3.5l9.5 17h-19zM12 10v5M12 18v.5'],
    pencil: ['M4 20h4L19 9l-4-4L4 16zM14 6l4 4'],
    trash: ['M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3'],
    eyeOff: ['M3 3l18 18M10.6 6.1A9.8 9.8 0 0 1 12 6c5 0 9 6 9 6a17 17 0 0 1-2.6 3.2M6.6 6.6A17 17 0 0 0 3 12s4 6 9 6a9 9 0 0 0 4.4-1.1M9.9 9.9a3 3 0 0 0 4.2 4.2'],
    send: ['M4 12l16-8-6 16-2.5-6.5z'],
    monitor: ['M3 4h18v12H3zM8 20h8M12 16v4'],
    volume: ['M4 9v6h4l5 4V5L8 9zM16.5 8.5a5 5 0 0 1 0 7'],
    battery: ['M3 8h15v8H3zM21 11v2M6 11v2'],
    expand: ['M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5'],
    key: ['M8 15a4 4 0 1 0 0-8a4 4 0 1 0 0 8zM11.5 12H21M18 12v3M15 12v2'],
    logout: ['M14 4h5v16h-5M10 8l-4 4 4 4M6 12h10'],
    star: ['M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9z'],
    calendar: ['M4 6h16v14H4zM4 10h16M8 3v4M16 3v4'],
    download: ['M12 4v11M7 10l5 5 5-5M5 20h14']
  };
  B.icon = function (name, size, cls) {
    const s = document.createElementNS(SVG_NS, 'svg');
    s.setAttribute('viewBox', '0 0 24 24');
    s.setAttribute('width', size || 24);
    s.setAttribute('height', size || 24);
    s.setAttribute('aria-hidden', 'true');
    s.setAttribute('focusable', 'false');
    s.setAttribute('class', 'ic ic-' + name + (cls ? ' ' + cls : ''));
    for (const d of ICONS[name] || ICONS.info) {
      const p = document.createElementNS(SVG_NS, 'path');
      p.setAttribute('d', d);
      s.appendChild(p);
    }
    return s;
  };

  /* 자체 로고: 지평선 위로 반쯤 뜬 해 + 별 하나. */
  B.logo = function (size) {
    const s = document.createElementNS(SVG_NS, 'svg');
    s.setAttribute('viewBox', '0 0 32 32');
    s.setAttribute('width', size || 28);
    s.setAttribute('height', size || 28);
    s.setAttribute('aria-hidden', 'true');
    s.setAttribute('class', 'logo-mark');
    const parts = [
      ['rect', { x: 0, y: 0, width: 32, height: 32, rx: 9, class: 'lm-bg' }],
      ['path', { d: 'M10 21a6 6 0 0 1 12 0z', class: 'lm-sun' }],
      ['path', { d: 'M6 21h20', class: 'lm-line' }],
      ['circle', { cx: 23, cy: 9, r: 1.6, class: 'lm-star' }],
      ['circle', { cx: 9, cy: 11, r: 1, class: 'lm-star' }]
    ];
    for (const [t, a] of parts) {
      const e = document.createElementNS(SVG_NS, t);
      for (const k of Object.keys(a)) e.setAttribute(k, a[k]);
      s.appendChild(e);
    }
    return s;
  };

  /* 그룹 별자리 엠블럼: 멤버 수만큼 별을 그룹 id로 결정적으로 배치(장식, 상태 표시 아님). */
  B.constellation = function (seed, n, size) {
    const s = document.createElementNS(SVG_NS, 'svg');
    s.setAttribute('viewBox', '0 0 100 100');
    s.setAttribute('width', size || 64);
    s.setAttribute('height', size || 64);
    s.setAttribute('aria-hidden', 'true');
    s.setAttribute('class', 'constellation');
    let x = 0;
    for (const ch of String(seed)) x = (x * 31 + ch.charCodeAt(0)) >>> 0;
    const rnd = () => { x = (x * 1103515245 + 12345) >>> 0; return (x >>> 8) / 16777216; };
    const pts = [];
    for (let i = 0; i < Math.max(3, Math.min(n, 9)); i++) {
      const a = (i / Math.max(3, n)) * Math.PI * 2 + rnd() * 0.9;
      const r = 18 + rnd() * 26;
      pts.push([50 + Math.cos(a) * r, 50 + Math.sin(a) * r]);
    }
    const line = document.createElementNS(SVG_NS, 'polyline');
    line.setAttribute('points', pts.map(p => p.map(v => v.toFixed(1)).join(',')).join(' '));
    line.setAttribute('class', 'cs-line');
    s.appendChild(line);
    pts.forEach((p, i) => {
      const c = document.createElementNS(SVG_NS, 'circle');
      c.setAttribute('cx', p[0].toFixed(1));
      c.setAttribute('cy', p[1].toFixed(1));
      c.setAttribute('r', i === 0 ? 5 : 3.2);
      c.setAttribute('class', i === 0 ? 'cs-star cs-main' : 'cs-star');
      s.appendChild(c);
    });
    return s;
  };

  /* ── 시간 표기(ko, 24시간 기본) ── */
  const DAY = ['일', '월', '화', '수', '목', '금', '토'];
  const DAY_FULL = ['일요일', '월요일', '화요일', '수요일', '목요일', '금요일', '토요일'];
  B.DAY = DAY; B.DAY_FULL = DAY_FULL;
  const pad = (n) => String(n).padStart(2, '0');
  B.pad = pad;
  B.fmtTime = function (hh, mm) {
    if (B.state && B.state.settings.hourCycle === '12') {
      const ap = hh < 12 ? '오전' : '오후';
      const h12 = hh % 12 === 0 ? 12 : hh % 12;
      return ap + ' ' + h12 + ':' + pad(mm);
    }
    return pad(hh) + ':' + pad(mm);
  };
  B.fmtClock = (d) => B.fmtTime(d.getHours(), d.getMinutes());
  B.daysLabel = function (days) {
    if (!days || !days.length) return '한 번';
    const s = days.slice().sort().join('');
    if (s === '0123456') return '매일';
    if (s === '12345') return '평일';
    if (s === '06') return '주말';
    /* 월요일 시작 기준으로 3일 이상 연속이면 범위로: 월–토 */
    const mon = days.map(d => (d + 6) % 7).sort((a, b) => a - b);
    if (mon.length >= 3 && mon[mon.length - 1] - mon[0] === mon.length - 1) return DAY[(mon[0] + 1) % 7] + '–' + DAY[(mon[mon.length - 1] + 1) % 7];
    return days.slice().sort((a, b) => ((a + 6) % 7) - ((b + 6) % 7)).map(d => DAY[d]).join(' · ');
  };
  B.daysSpoken = function (days) {
    const l = B.daysLabel(days);
    if (l.indexOf('·') < 0 && l.indexOf('–') < 0) return l;
    if (l.indexOf('–') > 0) { const [a, b] = l.split('–'); return DAY_FULL[DAY.indexOf(a)] + '부터 ' + DAY_FULL[DAY.indexOf(b)] + '까지'; }
    return days.slice().sort((a, b) => ((a + 6) % 7) - ((b + 6) % 7)).map(d => DAY_FULL[d]).join(', ');
  };
  /* 다음 울림(로컬 시간 기준 시연용). */
  B.nextOccurrence = function (al, now) {
    now = now || new Date();
    for (let i = 0; i < 8; i++) {
      const d = new Date(now.getFullYear(), now.getMonth(), now.getDate() + i, al.hour, al.minute, 0, 0);
      if (d <= now) continue;
      if (!al.days.length || al.days.indexOf(d.getDay()) >= 0) return d;
    }
    return null;
  };
  B.nextN = function (al, n) {
    const out = [];
    let from = new Date();
    for (let i = 0; i < n; i++) {
      const d = B.nextOccurrence(al, from);
      if (!d) break;
      out.push(d);
      if (!al.days.length) break;
      from = new Date(d.getTime() + 60000);
    }
    return out;
  };
  B.countdown = function (ms) {
    const m = Math.max(0, Math.round(ms / 60000));
    const d = Math.floor(m / 1440), hh = Math.floor((m % 1440) / 60), mm = m % 60;
    if (d > 0) return d + '일 ' + hh + '시간';
    if (hh > 0) return hh + '시간 ' + mm + '분';
    return mm + '분';
  };
  B.relDay = function (d, now) {
    now = now || new Date();
    const a = new Date(now.getFullYear(), now.getMonth(), now.getDate());
    const b = new Date(d.getFullYear(), d.getMonth(), d.getDate());
    const diff = Math.round((b - a) / 86400000);
    if (diff === 0) return '오늘';
    if (diff === 1) return '내일';
    if (diff === -1) return '어제';
    return (d.getMonth() + 1) + '월 ' + d.getDate() + '일 (' + DAY[d.getDay()] + ')';
  };
  B.dateLong = (d) => (d.getMonth() + 1) + '월 ' + d.getDate() + '일 ' + DAY_FULL[d.getDay()];
  B.uid = () => Math.random().toString(36).slice(2, 9);
})();
