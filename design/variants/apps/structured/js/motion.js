/* motion.js — 모션 엔진(외부 라이브러리 없음).
   - 스프링(응답 시간 s · 감쇠비 ζ)을 감쇠 진동 해석해로 표본화해 CSS linear() 이징으로 바꾼다(미지원 → cubic-bezier 근사).
   - WAAPI 래퍼 LA.anim: 모션 축소면 애니메이션 없이 최종 상태로(Promise는 즉시 resolve).
   - 화면 전환 LA.vt: View Transitions API, 미지원이면 WAAPI로 새 화면만 들어오게.
   값은 README “모션 스펙” 표와 같다(Mobbin은 정지 이미지라 시간·이징은 우리가 정했다). */
(function () {
  'use strict';
  const LA = window.LA;
  const html = document.documentElement;
  const mq = window.matchMedia('(prefers-reduced-motion: reduce)');
  const hasLinear = window.CSS && CSS.supports && CSS.supports('transition-timing-function', 'linear(0, 1)');
  LA.hasVT = typeof document.startViewTransition === 'function';
  LA.reduced = () => mq.matches || html.dataset.motion === 'reduce';

  function spring(response, damping) {
    const w0 = (2 * Math.PI) / response, z = Math.min(damping, 1);
    const f = (t) => {
      if (z < 1) { const wd = w0 * Math.sqrt(1 - z * z); return 1 - Math.exp(-z * w0 * t) * (Math.cos(wd * t) + ((z * w0) / wd) * Math.sin(wd * t)); }
      return 1 - Math.exp(-w0 * t) * (1 + w0 * t);
    };
    const dt = 1 / 240; let dur = 2, calm = 0;
    for (let t = 0; t < 2; t += dt) { if (Math.abs(1 - f(t)) < 0.002) { if (++calm > 24) { dur = t - 24 * dt; break; } } else calm = 0; }
    const n = Math.max(24, Math.round(dur * 60)), pts = [];
    for (let i = 0; i <= n; i++) pts.push(i === n ? 1 : +f((dur * i) / n).toFixed(4));
    return {
      easing: hasLinear ? 'linear(' + pts.join(', ') + ')' : (z < 0.8 ? 'cubic-bezier(.3,1.35,.5,1)' : 'cubic-bezier(.2,.9,.3,1)'),
      duration: Math.round(dur * 1000),
      overshoot: z < 1 ? Math.exp((-z * Math.PI) / Math.sqrt(1 - z * z)) : 0,
    };
  }
  /* 이름 붙은 스프링 [응답 s, 감쇠비 ζ] */
  const SPR = {
    sheet: [0.5, 0.86],   // 시트·빠른 추가
    bloom: [0.56, 0.9],   // 알약 → 울림 화면 펼침
    pop: [0.4, 0.62],     // 알약 등장·체크 팝
    stretch: [0.5, 0.72], // 스누즈 캡슐 늘어남
    wheel: [0.32, 0.8],   // 시간 휠
    knob: [0.3, 0.7],     // 스위치
    slide: [0.42, 1],     // 주간 날짜 표시 이동
  };
  const S = {};
  Object.keys(SPR).forEach((k) => { S[k] = spring(SPR[k][0], SPR[k][1]); });
  LA.SPR = S; LA.spring = spring;
  (function install() {
    Object.keys(S).forEach((k) => { html.style.setProperty('--ease-' + k, S[k].easing); html.style.setProperty('--dur-' + k, S[k].duration + 'ms'); });
  })();

  LA.anim = function (el, frames, o) {
    if (!el || !el.animate) return Promise.resolve();
    const opt = Object.assign({ duration: 300, easing: 'cubic-bezier(.2,.8,.2,1)' }, o);
    if (opt.spring) { const sp = S[opt.spring]; opt.easing = sp.easing; if (o.duration == null) opt.duration = sp.duration; delete opt.spring; }
    if (LA.reduced()) {
      // 모션 축소: 이동 없이 짧은 페이드만 허용(opt.fadeOnly), 나머지는 즉시
      if (!opt.fadeOnly) return Promise.resolve();
      const op = frames.map((f) => ({ opacity: f.opacity == null ? 1 : f.opacity }));
      try { return el.animate(op, { duration: 120, easing: 'linear', fill: opt.fill }).finished.catch(() => {}); } catch (e) { return Promise.resolve(); }
    }
    delete opt.fadeOnly;
    try { return el.animate(frames, opt).finished.catch(() => {}); } catch (e) { return Promise.resolve(); }
  };

  /* View Transitions: kind = tab | push | pop | up | down | day-next | day-prev */
  let tok = 0;
  LA.vt = function (kind, fn, fallbackEl) {
    if (LA.reduced() || !LA.hasVT) {
      fn();
      if (!LA.reduced() && fallbackEl) {
        const el = typeof fallbackEl === 'function' ? fallbackEl() : fallbackEl;
        const from = kind === 'push' ? 'translateX(40px)' : kind === 'pop' ? 'translateX(-40px)' : kind === 'up' ? 'translateY(60px)' : 'translateY(10px)';
        LA.anim(el, [{ opacity: 0, transform: from }, { opacity: 1, transform: 'none' }], { duration: 280, easing: 'cubic-bezier(.2,.8,.2,1)' });
      }
      return Promise.resolve();
    }
    const my = ++tok;
    html.dataset.vt = kind;
    let t;
    try { t = document.startViewTransition(() => fn()); } catch (e) { fn(); delete html.dataset.vt; return Promise.resolve(); }
    return t.finished.catch(() => {}).finally(() => { if (my === tok) delete html.dataset.vt; });
  };
})();
