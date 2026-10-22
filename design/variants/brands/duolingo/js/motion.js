/* 모션 — 외부 라이브러리 없이 직접 작성한 스프링 → CSS linear() / Web Animations.
   prefers-reduced-motion(또는 뷰어의 '모션 줄이기')이면 이동·튐·색종이를 끄고 짧은 페이드만 남긴다. */
(function () {
  'use strict';
  const { h } = window.LA;

  /* 감쇠 조화 진동자를 수치 적분해 0→1 진행 곡선을 샘플링한다. */
  function spring({ stiffness = 300, damping = 24, mass = 1 } = {}) {
    const dt = 1 / 1000;
    let x = 0, v = 0, t = 0, settled = 0;
    const samples = [0];
    let next = 1 / 60;
    while (t < 3) {
      const a = (-stiffness * (x - 1) - damping * v) / mass;
      v += a * dt; x += v * dt; t += dt;
      if (t >= next) { samples.push(x); next += 1 / 60; }
      if (Math.abs(x - 1) < 0.002 && Math.abs(v) < 0.02) { if (++settled > 30) break; } else settled = 0;
    }
    samples[samples.length - 1] = 1;
    const duration = Math.round(t * 1000);
    const easing = 'linear(' + samples.map((s) => +s.toFixed(4)).join(', ') + ')';
    const peak = Math.max(...samples);
    return { easing, duration, overshoot: Math.round((peak - 1) * 1000) / 10 };
  }

  /* README 모션 표와 같은 값 */
  const PRESETS = {
    pop: { stiffness: 420, damping: 16 },       // 아이콘·배지·통계 카드 튀어나옴
    sheet: { stiffness: 320, damping: 24 },     // 시트·피드백 배너 올라옴
    screen: { stiffness: 260, damping: 30 },    // 화면 밀어 넣기
    progress: { stiffness: 200, damping: 17 },  // 진행 바 채움(살짝 넘침)
    press: { stiffness: 700, damping: 22 },     // 입체 버튼 눌림 후 복귀
  };
  const supportsLinear = typeof CSS !== 'undefined' && CSS.supports && CSS.supports('transition-timing-function', 'linear(0, 1)');
  const curves = {};
  for (const [name, cfg] of Object.entries(PRESETS)) curves[name] = spring(cfg);

  function installCssVars() {
    if (!supportsLinear) return;
    const root = document.documentElement.style;
    for (const [name, c] of Object.entries(curves)) {
      root.setProperty('--ease-' + name, c.easing);
      root.setProperty('--dur-' + name, c.duration + 'ms');
    }
  }

  const mq = window.matchMedia ? window.matchMedia('(prefers-reduced-motion: reduce)') : { matches: false };
  let forcedReduce = false;
  function reduced() { return forcedReduce || mq.matches; }
  function setForcedReduce(v) {
    forcedReduce = !!v;
    document.documentElement.toggleAttribute('data-reduce-motion', reduced());
  }
  if (mq.addEventListener) mq.addEventListener('change', () => setForcedReduce(forcedReduce));

  function ease(name) { return supportsLinear ? curves[name].easing : 'cubic-bezier(.34,1.56,.64,1)'; }
  function dur(name) { return supportsLinear ? curves[name].duration : 420; }

  function animate(el, frames, opts) {
    if (!el || !el.animate) return null;
    return el.animate(frames, Object.assign({ fill: 'both' }, opts));
  }

  /* 튀어나옴: 크기 0.6 → 1(넘침) */
  function pop(el, delay = 0, from = 0.6) {
    if (!el) return;
    if (reduced()) { animate(el, [{ opacity: 0 }, { opacity: 1 }], { duration: 120, delay }); return; }
    animate(el, [{ transform: `scale(${from})`, opacity: 0 }, { transform: 'scale(1)', opacity: 1 }],
      { duration: dur('pop'), easing: ease('pop'), delay });
  }

  /* 오답 흔들기(Duolingo 오답 피드백 원리) — 저장 불가 입력에 사용 */
  function shake(el) {
    if (!el) return;
    if (reduced()) { animate(el, [{ outlineColor: 'transparent' }, { outlineColor: 'var(--rose)' }, { outlineColor: 'transparent' }], { duration: 400, fill: 'none' }); return; }
    animate(el, [0, -10, 9, -7, 5, -2, 0].map((x) => ({ transform: `translateX(${x}px)` })), { duration: 420, easing: 'ease-out', fill: 'none' });
  }

  /* 숫자 올리기 */
  function countUp(el, to, ms = 700) {
    if (!el) return;
    if (reduced() || to <= 0) { el.textContent = String(to); return; }
    const t0 = performance.now();
    const step = (now) => {
      const p = Math.min(1, (now - t0) / ms);
      el.textContent = String(Math.round(to * (1 - Math.pow(1 - p, 3))));
      if (p < 1) requestAnimationFrame(step);
    };
    el.textContent = '0';
    requestAnimationFrame(step);
  }

  /* 색종이: 점 28개를 중심에서 흩뿌리고 중력으로 떨어뜨린다 */
  function confetti(host, { count = 28, originY = 0.32 } = {}) {
    if (!host || reduced()) return;
    const colors = ['var(--brand)', 'var(--sun)', 'var(--mint)', 'var(--sky)', 'var(--rose)'];
    const layer = h('div', { class: 'confetti', 'aria-hidden': 'true' });
    host.appendChild(layer);
    const w = host.clientWidth, hh = host.clientHeight;
    const ox = w / 2, oy = hh * originY;
    for (let i = 0; i < count; i++) {
      const piece = h('i', { class: i % 3 === 0 ? 'cf cf-dot' : 'cf' });
      piece.style.background = colors[i % colors.length];
      piece.style.left = ox + 'px';
      piece.style.top = oy + 'px';
      layer.appendChild(piece);
      const ang = (Math.PI * 2 * i) / count + (Math.random() - 0.5) * 0.5;
      const vel = 120 + Math.random() * 120;
      const dx = Math.cos(ang) * vel, dy = Math.sin(ang) * vel - 80;
      const rot = (Math.random() - 0.5) * 720;
      animate(piece, [
        { transform: 'translate(-50%,-50%) translate(0,0) rotate(0deg) scale(.4)', opacity: 1 },
        { transform: `translate(-50%,-50%) translate(${dx * 0.75}px,${dy * 0.75}px) rotate(${rot * 0.5}deg) scale(1)`, opacity: 1, offset: 0.35 },
        { transform: `translate(-50%,-50%) translate(${dx}px,${dy + 260}px) rotate(${rot}deg) scale(.9)`, opacity: 0 },
      ], { duration: 1100 + Math.random() * 300, easing: 'cubic-bezier(.2,.6,.4,1)' });
    }
    setTimeout(() => layer.remove(), 1600);
  }

  /* 화면 전환: View Transitions API(지원 시) → WAAPI fallback */
  function transition(kind, update, screenEl) {
    const root = document.documentElement;
    if (reduced() || kind === 'none') { update(); return; }
    root.dataset.nav = kind;
    if (document.startViewTransition) {
      const vt = document.startViewTransition(() => update());
      vt.finished.finally(() => { delete root.dataset.nav; });
      return;
    }
    update();
    delete root.dataset.nav;
    const el = typeof screenEl === 'function' ? screenEl() : screenEl;
    if (!el) return;
    const fromX = kind === 'push' ? 48 : kind === 'pop' ? -48 : 0;
    animate(el, [{ transform: `translateX(${fromX}px) scale(${kind === 'tab' ? 0.98 : 1})`, opacity: 0 }, { transform: 'none', opacity: 1 }],
      { duration: dur('screen'), easing: ease('screen'), fill: 'none' });
  }

  window.LA.motion = { spring, curves, PRESETS, installCssVars, reduced, setForcedReduce, ease, dur, animate, pop, shake, countUp, confetti, transition, supportsLinear };
})();
