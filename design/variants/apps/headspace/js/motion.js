/* 모션 헬퍼(외부 라이브러리 없음): WAAPI + View Transitions + CSS 키프레임.
   느리고 부드럽게 — 단, 울림 화면의 해제·스누즈 버튼은 등장 애니메이션 없이 처음부터 누를 수 있다.
   prefers-reduced-motion 또는 뷰어의 “모션 줄이기”면 전환·반복 애니메이션을 모두 건너뛴다(상태 변화는 그대로). */
(function () {
  'use strict';
  const M = {};
  const mq = window.matchMedia('(prefers-reduced-motion: reduce)');
  const root = document.documentElement;
  M.force = false;
  M.reduced = () => M.force || mq.matches;
  M.sync = () => { root.dataset.motion = M.reduced() ? 'reduce' : 'full'; };
  if (mq.addEventListener) mq.addEventListener('change', M.sync);

  // README 모션 스펙과 같은 이징
  M.ease = {
    dawn: 'cubic-bezier(.22, .8, .24, 1)',
    float: 'cubic-bezier(.16, 1, .3, 1)',
    soft: 'cubic-bezier(.45, 0, .25, 1)',
    pop: 'cubic-bezier(.34, 1.36, .64, 1)',
    quick: 'cubic-bezier(.4, 0, 1, 1)',
  };

  M.animate = function (el, keyframes, opts = {}) {
    if (!el || !el.animate || M.reduced()) return null;
    const o = Object.assign({ duration: 400, easing: M.ease.soft, fill: 'none' }, opts);
    try { return el.animate(keyframes, o); } catch (e) { return null; }
  };
  M.done = (anim) => (anim && anim.finished ? anim.finished.catch(() => {}) : Promise.resolve());

  /** [data-rise] 요소를 순서대로 떠오르게(M1 보조). */
  M.riseIn = function (scope, opts = {}) {
    if (!scope || M.reduced()) return;
    const els = scope.querySelectorAll('[data-rise]');
    els.forEach((el, i) => M.animate(el, [
      { opacity: 0, transform: 'translateY(16px)' },
      { opacity: 1, transform: 'none' },
    ], { duration: opts.duration || 680, delay: (opts.delay || 0) + i * (opts.step || 90), easing: M.ease.dawn, fill: 'backwards' }));
  };

  /** View Transition(M5). 미지원·축소면 즉시 갱신하고, 미지원 브라우저는 WAAPI 페이드로 대체. */
  M.transition = function (update, type = 'fade', fallbackTarget) {
    if (M.reduced()) { update(); return Promise.resolve(); }
    if (!document.startViewTransition) {
      update();
      const t = typeof fallbackTarget === 'function' ? fallbackTarget() : fallbackTarget;
      if (t) M.animate(t, [{ opacity: 0, transform: type === 'back' ? 'translateX(-14px)' : 'translateY(12px)' }, { opacity: 1, transform: 'none' }], { duration: 420, easing: M.ease.dawn });
      return Promise.resolve();
    }
    root.dataset.vt = type;
    let vt;
    try { vt = document.startViewTransition(() => update()); }
    catch (e) { update(); delete root.dataset.vt; return Promise.resolve(); }
    vt.ready.catch(() => {});
    return vt.finished.catch(() => {}).finally(() => { if (root.dataset.vt === type) delete root.dataset.vt; });
  };

  /** 누른 요소에서 원이 번져 화면을 덮는다(M3 해 → 아침). */
  M.bloom = function (fromEl, host, color, ms = 760) {
    if (M.reduced() || !fromEl || !host) return Promise.resolve();
    const a = fromEl.getBoundingClientRect(), b = host.getBoundingClientRect();
    const cx = a.left + a.width / 2 - b.left, cy = a.top + a.height / 2 - b.top;
    const r = Math.hypot(Math.max(cx, b.width - cx), Math.max(cy, b.height - cy));
    const veil = document.createElement('div');
    veil.className = 'bloom-veil';
    veil.style.background = color;
    host.appendChild(veil);
    const anim = M.animate(veil, [
      { clipPath: `circle(${a.width / 2}px at ${cx}px ${cy}px)`, opacity: 1 },
      { clipPath: `circle(${r}px at ${cx}px ${cy}px)`, opacity: 1 },
    ], { duration: ms, easing: M.ease.soft, fill: 'forwards' });
    return M.done(anim).then(() => veil);
  };
  M.fadeOut = function (el, ms = 520) {
    if (!el) return Promise.resolve();
    const anim = M.animate(el, [{ opacity: 1 }, { opacity: 0 }], { duration: ms, easing: M.ease.soft, fill: 'forwards' });
    return M.done(anim).then(() => el.remove());
  };

  /** 시트가 구름처럼 떠오른다(M4). */
  M.sheetIn = function (sheet, scrim) {
    M.animate(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 400, easing: M.ease.soft });
    M.animate(sheet, [{ transform: 'translateY(44px)', opacity: 0 }, { transform: 'none', opacity: 1 }], { duration: 560, easing: M.ease.float });
  };
  M.sheetOut = function (sheet, scrim) {
    const a = M.animate(sheet, [{ transform: 'none', opacity: 1 }, { transform: 'translateY(36px)', opacity: 0 }], { duration: 260, easing: M.ease.quick, fill: 'forwards' });
    M.animate(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 260, easing: M.ease.soft, fill: 'forwards' });
    return M.done(a);
  };

  /** 살짝 커졌다 돌아오는 팝(M6 보조). */
  M.pop = function (el, k = 1.12) {
    M.animate(el, [{ transform: 'scale(1)' }, { transform: `scale(${k})`, offset: 0.4 }, { transform: 'scale(1)' }], { duration: 520, easing: M.ease.pop });
  };

  window.Motion = M;
})();
