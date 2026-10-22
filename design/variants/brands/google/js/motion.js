/* 모션 — M3 Expressive 스프링 모션 스킴을 브라우저 기본 기능으로 재현한다(외부 라이브러리 없음).
 * 1) 스프링(감쇠비 ζ, 강성 k, 질량 1)을 해석해로 표본화 → CSS linear() 이징 + 정착 시간(ms)
 * 2) View Transitions API(컨테이너 변형·페이드 스루), Web Animations API, rAF 스프링(도형 morph)
 * prefers-reduced-motion 또는 뷰어의 '모션 줄이기'면 위치 이동·확대·회전 없이 즉시/짧은 페이드로 대체한다. */
'use strict';

const Motion = (() => {
  /* M3 Expressive 모션 스킴(Compose MotionScheme.expressive()) 토큰 근사값 [stiffness, dampingRatio] */
  const SPRINGS = {
    'fast-spatial': [800, 0.6],
    'default-spatial': [380, 0.8],
    'slow-spatial': [200, 0.8],
    'fast-effects': [3800, 1],
    'default-effects': [1600, 1],
    'slow-effects': [800, 1],
  };
  /* 비스프링 M3 이징 토큰 */
  const EASE = {
    emphasized: 'cubic-bezier(.2,0,0,1)',
    'emphasized-decel': 'cubic-bezier(.05,.7,.1,1)',
    'emphasized-accel': 'cubic-bezier(.3,0,.8,.15)',
    standard: 'cubic-bezier(.2,0,0,1)',
  };

  function springFn(k, z) {
    const w0 = Math.sqrt(k);
    if (z < 1) {
      const wd = w0 * Math.sqrt(1 - z * z);
      return (t) => 1 - Math.exp(-z * w0 * t) * (Math.cos(wd * t) + ((z * w0) / wd) * Math.sin(wd * t));
    }
    return (t) => 1 - Math.exp(-w0 * t) * (1 + w0 * t);
  }

  const curves = {};
  function curve(name) {
    if (curves[name]) return curves[name];
    const [k, z] = SPRINGS[name];
    const x = springFn(k, z);
    let last = 0;
    for (let t = 0; t < 3; t += 1 / 240) if (Math.abs(x(t) - 1) > 0.002) last = t;
    const T = last + 1 / 240;
    const N = 40;
    const pts = [];
    for (let i = 0; i <= N; i++) pts.push(i === N ? 1 : +x((T * i) / N).toFixed(4));
    curves[name] = { duration: Math.round(T * 1000), easing: `linear(${pts.join(', ')})`, fn: x, T };
    return curves[name];
  }

  const linearOk = typeof CSS !== 'undefined' && CSS.supports && CSS.supports('transition-timing-function', 'linear(0, 1)');

  function install(root = document.documentElement) {
    for (const name of Object.keys(SPRINGS)) {
      const c = curve(name);
      root.style.setProperty(`--spring-${name}`, linearOk ? c.easing : EASE.emphasized);
      root.style.setProperty(`--dur-${name}`, c.duration + 'ms');
    }
  }

  const reduced = () => document.documentElement.classList.contains('reduce-motion');

  function easing(name) { return linearOk ? curve(name).easing : EASE.emphasized; }
  function duration(name) { return curve(name).duration; }

  /* WAAPI 래퍼: 모션 줄이기면 opacity 이외 키프레임을 버리고 짧은 페이드만(또는 즉시) */
  function animate(el, frames, opts) {
    if (!el || !el.animate) return Promise.resolve();
    if (reduced()) {
      const fades = frames.map((f) => ({ opacity: f.opacity ?? 1 }));
      const has = fades.some((f) => f.opacity !== 1);
      if (!has) return Promise.resolve();
      return el.animate(fades, { duration: 120, easing: 'linear', fill: opts.fill || 'none' }).finished.catch(() => {});
    }
    const o = { ...opts };
    if (o.spring) { o.easing = easing(o.spring); o.duration = o.duration || duration(o.spring); delete o.spring; }
    return el.animate(frames, o).finished.catch(() => {});
  }

  /* rAF 스프링: from→to 값을 스프링 곡선으로 보간(도형 morph·다이얼 바늘) */
  function spring(from, to, name, onFrame) {
    if (reduced()) { onFrame(to, 1); return Promise.resolve(); }
    const c = curve(name);
    return new Promise((res) => {
      const t0 = performance.now();
      const step = (now) => {
        const t = (now - t0) / 1000;
        if (t >= c.T) { onFrame(to, 1); res(); return; }
        const p = c.fn(t);
        onFrame(from + (to - from) * p, p);
        requestAnimationFrame(step);
      };
      requestAnimationFrame(step);
    });
  }

  /* View Transitions: kind = 'fade'(페이드 스루) | 'ct'(컨테이너 변형) | 'ct-back' | 'none'
   * 미지원·모션 줄이기면 update만 실행. */
  let running = null;
  function transition(kind, update) {
    const html = document.documentElement;
    if (reduced() || !document.startViewTransition || kind === 'none') {
      update();
      return { updated: Promise.resolve(), finished: Promise.resolve() };
    }
    if (running) { try { running.skipTransition(); } catch (_) { /* noop */ } }
    html.dataset.vt = kind;
    const t = document.startViewTransition(update);
    running = t;
    t.ready.catch((e) => console.warn('view transition skipped:', e && e.message));
    const done = () => { if (running === t) { running = null; delete html.dataset.vt; } };
    t.finished.then(done, done);
    return { updated: t.updateCallbackDone.catch(() => {}), finished: t.finished.catch(() => {}) };
  }

  return { install, animate, spring, transition, easing, duration, reduced, EASE, SPRINGS, curve };
})();
