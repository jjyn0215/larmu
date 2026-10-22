/* 모션 엔진(외부 라이브러리 없음).
   - 감쇠 조화 진동자를 직접 적분해 스프링을 CSS linear() 이징으로 만든다(CSS transition·WAAPI 공용).
   - View Transitions API로 공유 요소·검색 바→시트 모핑·푸시 전환을 만든다(미지원이면 즉시 갱신).
   - prefers-reduced-motion 또는 뷰어의 “모션 축소”면 모든 애니메이션을 건너뛴다. */
(function () {
  'use strict';
  const M = {};
  const mq = window.matchMedia('(prefers-reduced-motion: reduce)');
  M.forceReduce = false;
  M.reduced = () => M.forceReduce || mq.matches;

  // 스프링 프리셋(질량 1). README 모션 스펙 표와 같은 값.
  const PRESETS = {
    snappy: { stiffness: 520, damping: 34 },  // 스위치·칩·밑줄
    gentle: { stiffness: 240, damping: 21 },  // 검색 바→시트, 카드 확장
    sheet: { stiffness: 300, damping: 30 },   // 시트·상세 본문·공유 요소
    bouncy: { stiffness: 400, damping: 18 },  // 토스트·팝
  };

  function simulate({ stiffness, damping, mass = 1 }) {
    const dt = 1 / 1000;
    let x = 0, v = 0, t = 0;
    const xs = [0];
    while (t < 2.5) {
      const a = (-stiffness * (x - 1) - damping * v) / mass;
      v += a * dt; x += v * dt; t += dt;
      xs.push(x);
      if (t > 0.05 && Math.abs(1 - x) < 0.001 && Math.abs(v) < 0.01) break;
    }
    const duration = Math.round(t * 1000);
    const n = 48;
    const pts = [];
    for (let i = 0; i <= n; i++) {
      const idx = Math.min(xs.length - 1, Math.round((i / n) * (xs.length - 1)));
      pts.push(i === n ? 1 : Math.round(xs[idx] * 1000) / 1000);
    }
    return { duration, easing: 'linear(' + pts.join(', ') + ')', overshoot: Math.max(...xs) - 1 };
  }

  const supportsLinear = window.CSS && CSS.supports && CSS.supports('transition-timing-function', 'linear(0, 0.5, 1)');
  M.springs = {};
  const root = document.documentElement;
  for (const [name, p] of Object.entries(PRESETS)) {
    const s = simulate(p);
    const css = getComputedStyle(root);
    M.springs[name] = {
      duration: s.duration,
      easing: supportsLinear ? s.easing : css.getPropertyValue('--spring-' + name).trim() || 'ease-out',
      overshoot: s.overshoot,
      params: p,
    };
    if (supportsLinear) {
      root.style.setProperty('--spring-' + name, s.easing);
      root.style.setProperty('--spring-' + name + '-dur', s.duration + 'ms');
    }
  }

  /** WAAPI 래퍼. opts.spring = 'snappy'|'gentle'|'sheet'|'bouncy' 이면 스프링 이징·시간 사용. */
  M.animate = function (el, keyframes, opts = {}) {
    if (!el || !el.animate || M.reduced()) return null;
    const o = Object.assign({ duration: 240, easing: 'ease', fill: 'both' }, opts);
    if (opts.spring) {
      const s = M.springs[opts.spring];
      o.duration = s.duration; o.easing = s.easing;
      delete o.spring;
    }
    try { return el.animate(keyframes, o); } catch (e) { return null; }
  };

  M.stagger = function (els, keyframes, opts = {}, step = 40) {
    Array.from(els).forEach((el, i) => M.animate(el, keyframes, Object.assign({}, opts, { delay: (opts.delay || 0) + i * step })));
  };

  /** View Transition. type은 html[data-vt]로 CSS 분기. 미지원·축소 모드면 즉시 update. */
  M.transition = function (update, type = 'fade') {
    if (M.reduced() || !document.startViewTransition) {
      update();
      return Promise.resolve();
    }
    root.dataset.vt = type;
    let vt;
    try {
      vt = document.startViewTransition(() => update());
    } catch (e) {
      update();
      delete root.dataset.vt;
      return Promise.resolve();
    }
    vt.ready.catch(() => {});
    return vt.finished.catch(() => {}).finally(() => {
      if (root.dataset.vt === type) delete root.dataset.vt;
    });
  };

  /** FLIP: data-flip 키별 위치를 기록했다가 재렌더 뒤 이전 위치에서 스프링으로 옮긴다. */
  M.flipCapture = function (scope) {
    const map = new Map();
    if (!scope) return map;
    scope.querySelectorAll('[data-flip]').forEach((el) => map.set(el.dataset.flip, el.getBoundingClientRect()));
    return map;
  };
  M.flipPlay = function (scope, before, spring = 'snappy') {
    if (!scope || M.reduced()) return;
    scope.querySelectorAll('[data-flip]').forEach((el) => {
      const a = before.get(el.dataset.flip);
      const b = el.getBoundingClientRect();
      if (!a) {
        if (el.dataset.flipEnter) M.animate(el, [{ opacity: 0, transform: 'scale(.92)' }, { opacity: 1, transform: 'none' }], { spring: 'bouncy', fill: 'none' });
        return;
      }
      const dx = a.left - b.left, dy = a.top - b.top;
      const sx = b.width ? a.width / b.width : 1, sy = b.height ? a.height / b.height : 1;
      if (Math.abs(dx) < .5 && Math.abs(dy) < .5 && Math.abs(sx - 1) < .01 && Math.abs(sy - 1) < .01) return;
      const scale = el.dataset.flipScale === 'x' ? `scaleX(${sx})` : el.dataset.flipScale === 'none' ? '' : `scale(${sx}, ${sy})`;
      M.animate(el, [
        { transformOrigin: '0 0', transform: `translate(${dx}px, ${dy}px) ${scale}` },
        { transformOrigin: '0 0', transform: 'none' },
      ], { spring, fill: 'none' });
    });
  };

  /** 눌림 팝(Airbnb 하트처럼 살짝 줄었다 튀어 오름). */
  M.pop = function (el) {
    M.animate(el, [{ transform: 'scale(1)' }, { transform: 'scale(.86)', offset: .25 }, { transform: 'scale(1)' }], { duration: 420, easing: M.springs.bouncy.easing, fill: 'none' });
  };

  window.Motion = M;
})();
