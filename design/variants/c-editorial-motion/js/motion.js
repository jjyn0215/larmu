/* 시안 C 모션 엔진 — 외부 라이브러리 없음.
   1) 스프링(response 초 · 감쇠비 ζ, 질량 1)을 해석해로 표본화 → CSS linear() 이징 + 정착 시간(ms)
   2) Web Animations API 래퍼: 모션 줄이기면 이동·튐을 버리고 짧은 페이드만 남긴다
   3) 키 기반 재개: 이 시안은 렌더마다 DOM을 새로 만들므로, 진행 중 애니메이션을 같은 키의 새 요소에서 이어 재생한다
   4) View Transitions API 래퍼(미지원·모션 줄이기면 즉시 갱신 → 호출 측 WAAPI 대체 경로)
   5) 고스트: 사라지는 요소를 복제해 기기 위에 고정하고 퇴장 애니메이션만 재생(재렌더와 무관) */
(function () {
  'use strict';

  const root = document.documentElement;
  const mq = window.matchMedia('(prefers-reduced-motion: reduce)');
  const hasLinear = !!(window.CSS && CSS.supports && CSS.supports('transition-timing-function', 'linear(0, 1)'));
  const M = { force: false, rate: 1, hasLinear };
  M.system = () => mq.matches;
  M.reduced = () => M.force || mq.matches;
  M.vtSupported = () => typeof document.startViewTransition === 'function';

  /* ---------- 스프링 → linear() ---------- */
  function spring(response, zeta) {
    const w0 = (2 * Math.PI) / response;
    const f = zeta < 1
      ? (t) => { const wd = w0 * Math.sqrt(1 - zeta * zeta); return 1 - Math.exp(-zeta * w0 * t) * (Math.cos(wd * t) + (zeta * w0 / wd) * Math.sin(wd * t)); }
      : (t) => 1 - Math.exp(-w0 * t) * (1 + w0 * t);
    let last = 0, peak = 0;
    for (let t = 0; t < 3; t += 1 / 240) { const x = f(t); if (Math.abs(1 - x) > 0.002) last = t; if (x > peak) peak = x; }
    const T = last + 1 / 240;
    const n = Math.max(24, Math.min(60, Math.round(T * 60)));
    const pts = [];
    for (let i = 0; i <= n; i++) pts.push(i === n ? 1 : +f((T * i) / n).toFixed(4));
    return {
      response, zeta, stiffness: Math.round(w0 * w0 * 10) / 10, overshoot: Math.max(0, peak - 1),
      duration: Math.round(T * 1000),
      easing: hasLinear ? 'linear(' + pts.join(', ') + ')' : (zeta < 1 ? 'cubic-bezier(.3,1.15,.4,1)' : 'cubic-bezier(.2,.8,.2,1)')
    };
  }

  /* README “모션 스펙” 표와 같은 값. 이 방향은 차분함이 기본이라 대부분 임계 감쇠(넘침 없음)에 가깝다. */
  const SPR = {
    page: spring(0.46, 1.0),    // 화면 푸시/뒤로 — 넘침 0
    morph: spring(0.56, 0.92),  // 공유 요소(그룹 카드 → 상세 머리, 초대 썸네일 → 표지)
    sheet: spring(0.5, 0.86),   // 바텀 시트 — 0.5% 남짓 살짝 안착
    settle: spring(0.8, 1.0),   // 트랙 핀·아바타가 자리를 찾아감 — 느리고 넘침 0(경쟁처럼 보이지 않게)
    toggle: spring(0.32, 0.78), // 스위치 손잡이
    ink: spring(0.3, 0.72)      // 칩·배지 선택 잉크
  };
  const EASE = {
    out: 'cubic-bezier(.2, .7, .1, 1)',     // 등장(감속)
    in: 'cubic-bezier(.4, 0, 1, 1)',        // 퇴장(가속)
    write: 'cubic-bezier(.3, .6, .15, 1)',  // 문장 써 내려가기
    tide: 'cubic-bezier(.25, .8, .25, 1)'   // 울림 색 채움
  };
  M.SPR = SPR; M.EASE = EASE; M.spring = spring;

  function installVars() {
    Object.keys(SPR).forEach((k) => {
      root.style.setProperty('--spr-' + k, SPR[k].easing);
      root.style.setProperty('--spr-' + k + '-dur', SPR[k].duration + 'ms');
    });
  }
  installVars();

  /* ---------- WAAPI 래퍼 ----------
     opts: {spring, duration, easing, delay, fill, reduce}
     reduce: 'fade'(기본: 키프레임의 opacity만 140ms) | 'none'(모션 줄이기면 생략) | 키프레임 배열(대체 키프레임) */
  M.animate = function (el, frames, opts) {
    if (!el || !el.animate) return null;
    opts = opts || {};
    let o = { duration: 300, easing: EASE.out, delay: 0, fill: 'both' };
    if (opts.spring) { o.duration = SPR[opts.spring].duration; o.easing = SPR[opts.spring].easing; }
    ['duration', 'easing', 'delay', 'fill', 'composite', 'iterations', 'direction'].forEach((k) => { if (opts[k] != null) o[k] = opts[k]; });
    if (M.reduced()) {
      if (opts.reduce === 'none') return null;
      let fr = Array.isArray(opts.reduce) ? opts.reduce : frames.map((f) => ({ opacity: f.opacity == null ? 1 : f.opacity }));
      if (!Array.isArray(opts.reduce)) {
        const a = fr[0].opacity, b = fr[fr.length - 1].opacity;
        if (a === b) return null;
        fr = [{ opacity: a }, { opacity: b }];
      }
      frames = fr;
      o = { duration: Math.min(o.duration, 140), easing: 'linear', delay: 0, fill: o.fill };
    }
    o.duration = o.duration / M.rate; o.delay = o.delay / M.rate;
    try { return el.animate(frames, o); } catch (e) { return null; }
  };

  /* 끝나면 효과를 지워 원래 스타일로(fill 잔류 방지) */
  M.once = function (el, frames, opts) {
    const a = M.animate(el, frames, Object.assign({ fill: 'backwards' }, opts));
    return a;
  };

  /* ---------- 키 기반 재개 ----------
     scopeFn()이 돌려주는 범위에서 selector로 요소를 찾아 재생하고 기록한다. 렌더 뒤 M.resume()이
     새 요소에 같은 애니메이션을 경과 시간만큼 앞당겨 다시 건다. */
  let scopeFn = () => document;
  M.setScope = (fn) => { scopeFn = fn; };
  const recs = new Map();
  function totalMs(r) { return (r.opts.delay || 0) / M.rate + (r.anim && r.anim.effect ? r.anim.effect.getTiming().duration : 0); }

  M.play = function (sel, frames, opts) {
    const el = typeof sel === 'string' ? scopeFn().querySelector(sel) : sel;
    if (!el) return null;
    const a = M.once(el, frames, opts);
    if (a && typeof sel === 'string') {
      const key = sel + '|' + (opts && opts.key || '');
      recs.set(key, { sel, frames, opts: opts || {}, el, anim: a, t0: performance.now() });
      a.finished.then(() => { const r = recs.get(key); if (r && r.anim === a) recs.delete(key); }, () => {});
    }
    return a;
  };

  M.resume = function () {
    const now = performance.now();
    recs.forEach((r, key) => {
      const el = scopeFn().querySelector(r.sel);
      if (!el || el === r.el) return;
      if (r.split) { runSplit(el, r.opts, now - r.t0, key); return; }
      const elapsed = now - r.t0;
      if (elapsed >= totalMs(r)) { recs.delete(key); return; }
      const a = M.once(el, r.frames, r.opts);
      if (!a) { recs.delete(key); return; }
      a.currentTime = elapsed;
      r.el = el; r.anim = a;
      a.finished.then(() => { const x = recs.get(key); if (x && x.anim === a) recs.delete(key); }, () => {});
    });
  };
  M.clearRecs = () => recs.clear();

  /* ---------- 에디토리얼 등장 ----------
     mode 'chars': 숫자 글자 단위(절제: 5자 이하만), 'line': 줄 단위. 아래 가장자리를 마스크로 잘라 활판에서 올라오듯.
     원문은 .sr 텍스트로 남겨 낭독은 한 번만, 끝나면 원래 노드로 되돌린다. */
  function runSplit(el, opts, elapsed, key) {
    const mode = opts.mode || 'chars';
    if (M.reduced()) {
      const a = M.animate(el, [{ opacity: 0 }, { opacity: 1 }], { duration: 140, fill: 'backwards' });
      if (a && elapsed) a.currentTime = elapsed;
      return;
    }
    if (el.dataset.splitting) return;
    const text = el.textContent;
    if (mode === 'chars' && (text.length > 6 || !text.trim())) { // 길면 줄 단위로 강등
      return runSplit(el, Object.assign({}, opts, { mode: 'line' }), elapsed, key);
    }
    el.dataset.splitting = '1';
    const kids = Array.from(el.childNodes);
    const parts = [];
    let restore;
    if (mode === 'chars') {
      const sr = document.createElement('span'); sr.className = 'sr'; sr.textContent = text;
      const vis = document.createElement('span'); vis.setAttribute('aria-hidden', 'true'); vis.className = 'mo-chars';
      Array.from(text).forEach((c) => { const s = document.createElement('span'); s.className = 'mo-ch'; s.textContent = c; vis.appendChild(s); parts.push(s); });
      el.replaceChildren(sr, vis);
      restore = () => { el.replaceChildren(...kids); };
    } else {
      const w = document.createElement('span'); w.className = 'mo-line';
      kids.forEach((k) => w.appendChild(k));
      el.replaceChildren(w);
      parts.push(w);
      restore = () => { el.replaceChildren(...Array.from(w.childNodes)); };
    }
    el.classList.add('mo-mask');
    const step = opts.stagger == null ? 46 : opts.stagger;
    const dur = opts.duration || 620;
    const from = opts.from || (mode === 'chars' ? '0.62em' : '0.5em');
    const anims = parts.map((p, i) => {
      const a = M.animate(p, [{ transform: 'translateY(' + from + ')', opacity: 0 }, { transform: 'none', opacity: 1 }],
        { duration: dur, delay: (opts.delay || 0) + i * step, easing: opts.easing || EASE.out, fill: 'backwards' });
      if (a && elapsed) a.currentTime = elapsed;
      return a;
    }).filter(Boolean);
    const done = () => { if (el.dataset.splitting) { delete el.dataset.splitting; el.classList.remove('mo-mask'); if (el.isConnected) restore(); } };
    if (!anims.length) { done(); return; }
    Promise.all(anims.map((a) => a.finished)).then(done, done);
    if (key) { const r = recs.get(key); if (r) { r.el = el; r.anim = anims[anims.length - 1]; } }
  }

  M.reveal = function (sel, opts) {
    opts = opts || {};
    const el = typeof sel === 'string' ? scopeFn().querySelector(sel) : sel;
    if (!el) return;
    const key = typeof sel === 'string' ? 'split|' + sel : null;
    if (key) recs.set(key, { sel, split: true, opts, el, t0: performance.now(), anim: null });
    runSplit(el, opts, 0, key);
    if (key) {
      const total = ((opts.delay || 0) + (opts.duration || 620) + 6 * (opts.stagger == null ? 46 : opts.stagger)) / M.rate + 50;
      setTimeout(() => { const r = recs.get(key); if (r && r.split) recs.delete(key); }, total);
    }
  };

  /* ---------- View Transitions ----------
     hold: startViewTransition이 이전 화면을 캡처하기 전에 다른 렌더가 끼어들면 “이전” 사진이 새 상태가 되므로
     콜백 전까지 렌더를 미룬다(콜백이 최신 상태로 한 번 렌더). */
  let hold = false, running = null;
  M.holding = () => hold;
  M.transition = function (kind, update, opts) {
    opts = opts || {};
    if (M.reduced() || !M.vtSupported() || opts.noVT) { update(); return Promise.resolve(false); }
    if (running) { try { running.skipTransition(); } catch (e) { /* noop */ } }
    root.dataset.vt = kind;
    if (opts.vars) Object.keys(opts.vars).forEach((k) => root.style.setProperty(k, opts.vars[k]));
    hold = true;
    const failsafe = setTimeout(() => { if (hold) { hold = false; update(); } }, 1500);
    let t;
    try {
      t = document.startViewTransition(() => { clearTimeout(failsafe); hold = false; update(); });
    } catch (e) {
      clearTimeout(failsafe); hold = false; delete root.dataset.vt; update(); return Promise.resolve(false);
    }
    running = t;
    t.ready.then(() => {
      if (M.rate !== 1) document.getAnimations().forEach((a) => { const pe = a.effect && a.effect.pseudoElement; if (pe && pe.indexOf('view-transition') >= 0) a.playbackRate = M.rate; });
    }, () => {});
    const end = () => {
      if (running === t) { running = null; delete root.dataset.vt; }
      if (opts.done) opts.done();
    };
    return t.finished.then(() => { end(); return true; }, () => { end(); return true; });
  };
  M.vtRunning = () => !!running;

  /* ---------- 고스트 ----------
     el을 복제해 body에 화면 좌표로 고정(기기 축척 k 반영)하고 run(clone)이 돌려준 애니메이션이 끝나면 지운다.
     복제본은 inert·aria-hidden, data-k·id 등 식별자를 지워 검사·포커스·클릭 대상이 되지 않게 한다. */
  const STRIP = ['data-k', 'id', 'data-ring-count', 'data-title', 'data-mk', 'data-flip', 'tabindex', 'for', 'aria-labelledby', 'aria-describedby'];
  M.ghost = function (el, run, opts) {
    if (!el || !el.isConnected || M.reduced() && opts && opts.skipReduced) return null;
    const r = el.getBoundingClientRect();
    if (!r.width || !r.height) return null;
    const k = el.offsetWidth ? r.width / el.offsetWidth : 1;
    const g = el.cloneNode(true);
    g.querySelectorAll('*').forEach((n) => STRIP.forEach((a) => n.removeAttribute(a)));
    STRIP.forEach((a) => g.removeAttribute(a));
    g.setAttribute('aria-hidden', 'true');
    g.setAttribute('inert', '');
    g.classList.add('mo-ghost');
    Object.assign(g.style, {
      position: 'absolute', left: '0', top: '0', right: 'auto', bottom: 'auto', margin: '0',
      width: el.offsetWidth + 'px', height: el.offsetHeight + 'px'
    });
    const wrap = document.createElement('div');
    wrap.className = 'mo-ghost-wrap';
    wrap.setAttribute('aria-hidden', 'true');
    wrap.style.cssText = 'position:fixed;left:' + r.left + 'px;top:' + r.top + 'px;width:' + el.offsetWidth + 'px;height:' + el.offsetHeight + 'px;' +
      'transform:scale(' + k + ');transform-origin:0 0;pointer-events:none;z-index:9999;' + (opts && opts.clip ? 'overflow:hidden;border-radius:' + opts.clip + ';' : '');
    wrap.appendChild(g);
    document.body.appendChild(wrap);
    let anims = [];
    try { anims = (run(g) || []).filter(Boolean); } catch (e) { anims = []; }
    const kill = () => wrap.remove();
    if (!anims.length) { kill(); return null; }
    Promise.all(anims.map((a) => a.finished)).then(kill, kill);
    return anims;
  };

  /* ---------- 보일 때만 반복 ----------
     IntersectionObserver + 문서 가시성으로 .mo-live 클래스를 붙였다 뗀다. CSS 반복 애니메이션은 이 클래스가 있을 때만 재생. */
  let io = null;
  const watched = new Set();
  function setLive(el, on) { el.classList.toggle('mo-live', !!on && !document.hidden && !M.reduced()); }
  M.watchLoop = function (el) {
    if (!el) return;
    if (!io && 'IntersectionObserver' in window) {
      io = new IntersectionObserver((ents) => ents.forEach((e) => { e.target._moVis = e.isIntersecting; setLive(e.target, e.isIntersecting); }), { threshold: 0.05 });
    }
    watched.forEach((x) => { if (!x.isConnected) { if (io) io.unobserve(x); watched.delete(x); } });
    watched.add(el);
    if (io) io.observe(el); else setLive(el, true);
  };
  document.addEventListener('visibilitychange', () => {
    root.toggleAttribute('data-page-hidden', document.hidden);
    watched.forEach((x) => setLive(x, x._moVis !== false));
  });
  M.refreshLoops = () => watched.forEach((x) => setLive(x, x._moVis !== false));

  /* 축척: 기기 프레임이 scale(k)로 맞춰져 있으므로 화면 좌표 차이를 레이아웃 px로 바꿀 때 쓴다 */
  M.scaleOf = function (el) { if (!el) return 1; const r = el.getBoundingClientRect(); return el.offsetWidth ? r.width / el.offsetWidth : 1; };

  mq.addEventListener && mq.addEventListener('change', () => { root.classList.toggle('mo-reduce', M.reduced()); M.refreshLoops(); });
  M.applyClass = () => { root.classList.toggle('mo-reduce', M.reduced()); M.refreshLoops(); };
  M.applyClass();

  window.LAMotion = M;
})();
