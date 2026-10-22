/* 모션 — 외부 라이브러리 없이 CSS + Web Animations API.
   1 숫자 롤링  2 한 질문 단계 전환  3 떠 있는 바텀 시트  4 결과 체크 그리기  5 눌림 축소(CSS .press)
   모션 축소(시스템 설정 또는 시안 토글)면 움직임 없이 즉시 바꾸거나 짧은 디졸브만 쓴다.
   값(시간·탄성)은 Mobbin 정지 화면에서 알 수 없어 이 시안이 정했다 — README 모션 표 참고. */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const { h } = LA;
  const mq = window.matchMedia('(prefers-reduced-motion: reduce)');
  const reduced = () => mq.matches || document.documentElement.dataset.reduce === '1';
  const hasLinear = CSS.supports('transition-timing-function', 'linear(0, 1)');

  /** 감쇠 스프링 해석해 → CSS linear() 이징. response(초)·damping(0~1) */
  function spring(response, damping) {
    const w0 = (2 * Math.PI) / response, z = Math.min(damping, 1);
    const f = t => {
      if (z < 1) {
        const wd = w0 * Math.sqrt(1 - z * z);
        return 1 - Math.exp(-z * w0 * t) * (Math.cos(wd * t) + (z * w0 / wd) * Math.sin(wd * t));
      }
      return 1 - Math.exp(-w0 * t) * (1 + w0 * t);
    };
    const dt = 1 / 240;
    let dur = 2, calm = 0;
    for (let t = 0; t < 2; t += dt) {
      if (Math.abs(1 - f(t)) < 0.002) { if (++calm > 24) { dur = t - 24 * dt; break; } } else calm = 0;
    }
    const n = Math.max(16, Math.round(dur * 40));
    const pts = [];
    for (let i = 0; i <= n; i++) pts.push(i === n ? 1 : +f(dur * i / n).toFixed(4));
    return {
      easing: hasLinear ? `linear(${pts.join(', ')})` : (z < 1 ? 'cubic-bezier(.3,1.3,.5,1)' : 'cubic-bezier(.2,.9,.3,1)'),
      duration: Math.round(dur * 1000)
    };
  }

  /* 이름 붙은 스프링(README 모션 표와 같은 값) */
  const S = {
    roll: spring(0.46, 0.74),   // 숫자 롤링: 살짝 넘쳤다 제자리
    sheet: spring(0.42, 0.9),   // 바텀 시트: 거의 튕김 없이 빠르게 감속
    mark: spring(0.5, 0.56),    // 결과 체크 원: 톡 튀어나옴
    resize: spring(0.36, 1)     // 시트 높이 변화(단계형 확인 시트)
  };
  const EASE_OUT = 'cubic-bezier(.22,.9,.3,1)';
  const EASE_IN = 'cubic-bezier(.4,0,1,1)';

  function quiet(a) { return a.finished.catch(() => {}); }

  /* ── 1 숫자 롤링 ── 각 자리 0~9 띠를 세로로 굴린다. key별로 직전 값을 기억해 전체 다시 그리기에도 이어진다. */
  const mem = new Map();
  const ROW = 1.12; // em, CSS .roll-strip > span 높이와 같아야 한다
  function roll(text, key, opts = {}) {
    text = String(text);
    const prev = key ? mem.get(key) : undefined;
    if (key) mem.set(key, text);
    const wrap = h('span.roll' + (opts.cls ? '.' + opts.cls : ''));
    const vis = h('span', { 'aria-hidden': 'true', style: { display: 'inline-flex', alignItems: 'baseline' } });
    const chars = [...text];
    const pchars = prev != null ? [...prev] : null;
    const shift = pchars ? pchars.length - chars.length : 0; // 오른쪽 끝 정렬로 자리 비교
    const animate = !reduced() && prev != null && prev !== text;
    let changed = 0;
    chars.forEach((ch, i) => {
      if (!/\d/.test(ch)) { vis.appendChild(h('span.roll-ch', null, ch)); return; }
      const target = +ch;
      const strip = h('span.roll-strip');
      for (let d = 0; d < 10; d++) strip.appendChild(h('span', null, String(d)));
      strip.style.transform = `translateY(${-target * ROW}em)`;
      vis.appendChild(h('span.roll-col', null, strip));
      if (!animate) return;
      const pch = pchars[i + shift];
      const from = pch != null && /\d/.test(pch) ? +pch : null;
      if (from === target) return;
      const fromY = from == null ? (-target + 1) * ROW : -from * ROW; // 새 자리는 아래에서 올라온다
      const a = strip.animate([{ transform: `translateY(${fromY}em)` }, { transform: `translateY(${-target * ROW}em)` }],
        { duration: S.roll.duration, easing: S.roll.easing, delay: changed * 35, fill: 'backwards' });
      quiet(a);
      changed++;
    });
    wrap.append(h('span.sr-only', null, opts.label || text), vis);
    return wrap;
  }
  function forget(key) { mem.delete(key); }

  /* ── 2 한 질문 단계 전환 ── 이전 질문은 왼쪽으로 살짝 빠지며 사라지고, 새 질문이 오른쪽에서 들어온다.
     전체 다시 그리기 전에 snapshot()으로 떠 둔 유령을 새 화면 위에 겹쳐 내보낸다(폰 화면 안에서 잘림). */
  function snapshot(el) {
    if (!el || reduced()) return null;
    const host = el.closest('.page, .sheet');
    if (!host) return null;
    const r = el.getBoundingClientRect(), hr = host.getBoundingClientRect();
    const ghost = el.cloneNode(true);
    ghost.removeAttribute('id');
    ghost.setAttribute('aria-hidden', 'true');
    ghost.inert = true;
    Object.assign(ghost.style, { position: 'absolute', left: (r.left - hr.left) + 'px', top: (r.top - hr.top) + 'px', width: r.width + 'px', height: r.height + 'px', margin: 0, pointerEvents: 'none', zIndex: 5 });
    return ghost;
  }
  function stepIn(newEl, ghost, back) {
    if (reduced() || !newEl) { if (ghost) ghost.remove(); return; }
    const dx = back ? -1 : 1;
    if (ghost) {
      const host = newEl.closest('.page, .sheet');
      if (host) {
        host.appendChild(ghost);
        newEl.style.visibility = 'hidden';
        const out = ghost.animate([{ opacity: 1, transform: 'translateX(0)' }, { opacity: 0, transform: `translateX(${-28 * dx}px)` }], { duration: 140, easing: EASE_IN, fill: 'forwards' });
        out.finished.catch(() => {}).then(() => { ghost.remove(); newEl.style.visibility = ''; inA(); });
        return;
      }
    }
    inA();
    function inA() {
      quiet(newEl.animate([{ opacity: 0, transform: `translateX(${44 * dx}px)` }, { opacity: 1, transform: 'translateX(0)' }], { duration: 300, easing: EASE_OUT }));
    }
  }

  /* 페이지 푸시/팝(기본 iOS식 가로 이동 — 브랜드 모션 목록에는 넣지 않음) */
  function push(next, prev) {
    if (reduced()) return quiet(next.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 160 }));
    if (prev) quiet(prev.animate([{ transform: 'translateX(0)' }, { transform: 'translateX(-24%)' }], { duration: 340, easing: EASE_OUT }));
    return quiet(next.animate([{ transform: 'translateX(100%)', boxShadow: '-8px 0 24px rgba(0,0,0,.08)' }, { transform: 'translateX(0)', boxShadow: '-8px 0 24px rgba(0,0,0,0)' }], { duration: 340, easing: EASE_OUT }));
  }
  function pop(top, below) {
    if (reduced()) return quiet(top.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 140, fill: 'forwards' }));
    if (below) quiet(below.animate([{ transform: 'translateX(-24%)' }, { transform: 'translateX(0)' }], { duration: 300, easing: EASE_OUT }));
    return quiet(top.animate([{ transform: 'translateX(0)' }, { transform: 'translateX(100%)' }], { duration: 300, easing: EASE_OUT, fill: 'forwards' }));
  }

  /* ── 3 바텀 시트 ── 아래에서 떠오르고 배경이 어두워진다. 내용이 바뀌면 높이를 스프링으로 맞춘다. */
  function sheetIn(sheet, scrim) {
    if (reduced()) {
      quiet(scrim.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 120 }));
      return quiet(sheet.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 150 }));
    }
    quiet(scrim.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 220, easing: 'linear' }));
    return quiet(sheet.animate([{ transform: 'translateY(calc(100% + 16px))' }, { transform: 'translateY(0)' }], { duration: S.sheet.duration, easing: S.sheet.easing }));
  }
  function sheetOut(sheet, scrim) {
    if (reduced()) {
      quiet(scrim.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 120, fill: 'forwards' }));
      return quiet(sheet.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 120, fill: 'forwards' }));
    }
    quiet(scrim.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 200, fill: 'forwards' }));
    return quiet(sheet.animate([{ transform: 'translateY(0)' }, { transform: 'translateY(calc(100% + 16px))' }], { duration: 200, easing: EASE_IN, fill: 'forwards' }));
  }
  function sheetResize(sheet, fromH) {
    if (reduced() || !fromH) return;
    const to = sheet.getBoundingClientRect().height;
    if (Math.abs(to - fromH) < 2) return;
    quiet(sheet.animate([{ height: fromH + 'px' }, { height: to + 'px' }], { duration: S.resize.duration, easing: S.resize.easing }));
  }

  /* ── 4 결과 체크 ── 원이 톡 튀어나오고, 체크가 그려지고, 문장이 한 줄씩 올라온다. */
  function check(markSvg, lines) {
    const circle = markSvg.querySelector('circle'), path = markSvg.querySelector('path');
    if (reduced()) {
      lines.forEach(l => quiet(l.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 150 })));
      return;
    }
    circle.style.transformOrigin = '36px 36px';
    quiet(circle.animate([{ transform: 'scale(.3)', opacity: 0 }, { transform: 'scale(1)', opacity: 1 }], { duration: S.mark.duration, easing: S.mark.easing }));
    const len = path.getTotalLength ? path.getTotalLength() : 60;
    path.style.strokeDasharray = String(len);
    quiet(path.animate([{ strokeDashoffset: len }, { strokeDashoffset: 0 }], { duration: 300, delay: 200, easing: 'cubic-bezier(.5,0,.2,1)', fill: 'backwards' }));
    lines.forEach((l, i) => quiet(l.animate([{ opacity: 0, transform: 'translateY(10px)' }, { opacity: 1, transform: 'translateY(0)' }],
      { duration: 280, delay: 380 + i * 70, easing: EASE_OUT, fill: 'backwards' })));
  }

  /* 울림 화면 등장(전체 화면 알림) */
  function ringIn(el) {
    if (reduced()) return quiet(el.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 160 }));
    return quiet(el.animate([{ transform: 'translateY(6%)', opacity: 0 }, { transform: 'translateY(0)', opacity: 1 }], { duration: 360, easing: EASE_OUT }));
  }
  function fadeIn(el, ms = 200) { return quiet(el.animate([{ opacity: 0 }, { opacity: 1 }], { duration: reduced() ? 0 : ms })); }
  function toastIn(el) {
    if (reduced()) return quiet(el.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 120 }));
    return quiet(el.animate([{ opacity: 0, transform: 'translateY(12px) scale(.98)' }, { opacity: 1, transform: 'none' }], { duration: 260, easing: EASE_OUT }));
  }

  LA.motion = { reduced, spring, S, roll, forget, snapshot, stepIn, push, pop, sheetIn, sheetOut, sheetResize, check, ringIn, fadeIn, toastIn };
})(window.LA);
