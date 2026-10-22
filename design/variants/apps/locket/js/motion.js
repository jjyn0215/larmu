/* motion.js — 외부 라이브러리 없는 모션 엔진.
   - 스프링(response 초·감쇠비 ζ)을 감쇠 진동 해석해로 표본화해 CSS linear() 이징으로 만든다(미지원이면 cubic-bezier 근사).
   - 화면 전환은 View Transitions API(공유 요소 이름 지정), 미지원이면 WAAPI로 새 화면만 들인다.
   - 모션 줄이기(prefers-reduced-motion 또는 뷰어 토글)면 이동·튐·반복을 끄고 짧은 페이드만 쓴다.
   값은 README ‘모션 스펙’ 표와 같다(Mobbin은 정지 이미지라 시간·이징은 이 시안이 정했다). */
'use strict';
(function () {
  const html = document.documentElement;
  const mq = window.matchMedia('(prefers-reduced-motion: reduce)');
  const hasLinear = !!(window.CSS && CSS.supports('animation-timing-function', 'linear(0, 1)'));
  const hasVT = typeof document.startViewTransition === 'function';
  let forced = null; // 'reduce' | 'full' | null(시스템 따름)
  const M = (LA.motion = {});
  M.reduced = () => forced === 'reduce' || (forced !== 'full' && mq.matches);
  M.hasVT = hasVT;

  /* 감쇠 진동자 계단 응답 → linear() */
  function spring(response, zeta) {
    const w0 = (2 * Math.PI) / response;
    const z = Math.min(zeta, 1);
    const x = (t) => {
      if (z < 1) {
        const wd = w0 * Math.sqrt(1 - z * z);
        return 1 - Math.exp(-z * w0 * t) * (Math.cos(wd * t) + ((z * w0) / wd) * Math.sin(wd * t));
      }
      return 1 - Math.exp(-w0 * t) * (1 + w0 * t);
    };
    const dt = 1 / 120;
    let dur = 2, still = 0;
    for (let t = 0; t < 2; t += dt) {
      if (Math.abs(1 - x(t)) < 0.0015) { if (++still > 12) { dur = t - 12 * dt; break; } } else still = 0;
    }
    const n = Math.max(20, Math.round(dur * 50));
    const pts = [];
    for (let i = 0; i <= n; i++) pts.push(i === n ? 1 : +x((dur * i) / n).toFixed(4));
    return {
      easing: hasLinear ? 'linear(' + pts.join(', ') + ')' : (z < 0.8 ? 'cubic-bezier(.3,1.4,.5,1)' : 'cubic-bezier(.2,.85,.25,1)'),
      duration: Math.round(dur * 1000),
      overshoot: z < 1 ? +Math.exp((-z * Math.PI) / Math.sqrt(1 - z * z)).toFixed(3) : 0
    };
  }
  /* 이름 붙은 스프링 [response 초, ζ] — README 모션 스펙 */
  const SPRINGS = {
    nav: [0.42, 0.94],    // 푸시·탭 전환, 공유 요소
    sheet: [0.5, 0.86],   // 바텀 시트
    rise: [0.56, 0.8],    // 울림 화면 등장
    pop: [0.34, 0.52],    // 응답 배지·셔터 복귀
    dot: [0.32, 0.72],    // 페이저 점·스위치 노브
    launch: [0.5, 0.9]    // 위젯 → 앱 열기
  };
  const SP = {};
  Object.keys(SPRINGS).forEach((k) => { SP[k] = spring(SPRINGS[k][0], SPRINGS[k][1]); });
  M.SP = SP;

  function install() {
    const st = html.style;
    Object.keys(SP).forEach((k) => {
      st.setProperty('--ease-' + k, SP[k].easing);
      st.setProperty('--dur-' + k, SP[k].duration + 'ms');
    });
    html.dataset.motion = M.reduced() ? 'reduce' : 'full';
  }
  M.setMode = (mode) => { forced = mode; install(); };
  M.mode = () => (forced || 'auto');
  if (mq.addEventListener) mq.addEventListener('change', install);
  install();

  /* WAAPI 래퍼 */
  M.anim = function anim(el, frames, o = {}) {
    if (!el || !el.animate) return null;
    const opt = Object.assign({ fill: 'none' }, o);
    if (opt.spring) { const sp = SP[opt.spring]; opt.easing = sp.easing; if (opt.duration == null) opt.duration = sp.duration; delete opt.spring; }
    if (opt.duration == null) opt.duration = 260;
    try { return el.animate(frames, opt); } catch (e) { return null; }
  };
  const done = (a) => (a ? a.finished.catch(() => {}) : Promise.resolve());
  M.done = done;

  /* ── 1. 화면 전환(View Transitions + 공유 요소) ──
     kind: tab | push | pop | up | down | fade
     share: [{ from: Element, name, to: selector }] — 이전 화면 요소와 새 화면 요소에 같은 이름을 붙여 모핑 */
  let current = null;
  M.swap = function swap(kind, update, share) {
    const shares = (share || []).filter((s) => s && s.from);
    if (current) { try { current.skipTransition(); } catch (e) { /* 이전 전환 정리 */ } }
    if (!hasVT || M.reduced() || document.visibilityState === 'hidden') {
      update();
      fallback(kind);
      return Promise.resolve();
    }
    html.dataset.vt = kind;
    shares.forEach((s) => { s.from.style.viewTransitionName = s.name; });
    let t, ran = false;
    const run = () => {
      if (ran) return; ran = true;
      update();
      shares.forEach((s) => { const el = document.querySelector(s.to); if (el) el.style.viewTransitionName = s.name; });
    };
    try { t = document.startViewTransition(run); } catch (e) { run(); return Promise.resolve(); }
    // 전환이 중단돼도(중복 이름·문서 상태) 화면 갱신은 반드시 실행하고, 거부된 프라미스는 삼킨다
    t.ready.catch(() => {});
    t.updateCallbackDone.catch(() => {}).then(() => { if (!ran) run(); });
    current = t;
    return t.finished.catch(() => {}).then(() => {
      if (current === t) { current = null; delete html.dataset.vt; }
      shares.forEach((s) => { const el = document.querySelector(s.to); if (el) el.style.viewTransitionName = ''; });
    });
  };
  function fallback(kind) {
    const scr = document.querySelector('.device .screen');
    if (!scr) return;
    if (M.reduced()) { M.anim(scr, [{ opacity: 0 }, { opacity: 1 }], { duration: 120, easing: 'linear' }); return; }
    const from = { push: 'translateX(28%)', pop: 'translateX(-20%)', up: 'translateY(14%)', down: 'translateY(-6%)', tab: 'scale(.985)', fade: 'none' }[kind] || 'none';
    M.anim(scr, [{ opacity: 0, transform: from }, { opacity: 1, transform: 'none' }], { spring: 'nav' });
  }

  /* ── 2. 셔터 플래시(해제 순간): 누른 버튼 중심에서 빛이 번졌다 사라짐 ── */
  M.flash = function flash(host, originEl) {
    if (!host) return Promise.resolve();
    const hr = host.getBoundingClientRect();
    const r = originEl ? originEl.getBoundingClientRect() : { left: hr.left + hr.width / 2, top: hr.top + hr.height / 2, width: 0, height: 0 };
    const k = hr.width / host.offsetWidth || 1; // 뷰어 축척 보정
    const x = (r.left + r.width / 2 - hr.left) / k, y = (r.top + r.height / 2 - hr.top) / k;
    const f = LA.h('div', { class: 'flash', 'aria-hidden': 'true', vars: { '--fx': x + 'px', '--fy': y + 'px' } });
    host.append(f);
    const a = M.reduced()
      ? M.anim(f, [{ opacity: 0 }, { opacity: 0.35 }, { opacity: 0 }], { duration: 160, easing: 'linear' })
      : M.anim(f, [{ opacity: 0, transform: 'scale(.4)' }, { opacity: 0.9, transform: 'scale(1)', offset: 0.32 }, { opacity: 0, transform: 'scale(1.15)' }], { duration: 520, easing: 'cubic-bezier(.2,.7,.2,1)' });
    return done(a).then(() => f.remove());
  };

  /* ── 3. 누름 피드백: 셔터는 눌리면 줄고 떼면 스프링으로 복귀(CSS :active + 여기서는 떼는 순간 팝) ── */
  M.release = function release(el) {
    if (!el || M.reduced()) return null;
    return M.anim(el, [{ transform: 'scale(.9)' }, { transform: 'scale(1)' }], { spring: 'pop' });
  };

  /* ── 4. 바텀 시트(끌어 닫기 포함) ── */
  M.sheetIn = function sheetIn(sheet, scrim) {
    if (M.reduced()) {
      M.anim(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 120 });
      return done(M.anim(sheet, [{ opacity: 0 }, { opacity: 1 }], { duration: 140 }));
    }
    M.anim(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 220, easing: 'linear' });
    return done(M.anim(sheet, [{ transform: 'translateY(100%)' }, { transform: 'translateY(0)' }], { spring: 'sheet' }));
  };
  M.sheetOut = function sheetOut(sheet, scrim, fromY) {
    const y0 = fromY || 0;
    if (M.reduced()) {
      M.anim(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 100, fill: 'forwards' });
      return done(M.anim(sheet, [{ opacity: 1 }, { opacity: 0 }], { duration: 120, fill: 'forwards' }));
    }
    M.anim(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 200, easing: 'linear', fill: 'forwards' });
    return done(M.anim(sheet, [{ transform: 'translateY(' + y0 + 'px)' }, { transform: 'translateY(100%)' }], { duration: 240, easing: 'cubic-bezier(.4,0,1,1)', fill: 'forwards' }));
  };
  M.sheetBack = function sheetBack(sheet, fromY) {
    return M.anim(sheet, [{ transform: 'translateY(' + fromY + 'px)' }, { transform: 'translateY(0)' }], { spring: 'sheet' });
  };

  /* ── 5. 울림 등장: 아래에서 올라오고 시각·버튼이 차례로 떠오름 ── */
  M.ringIn = function ringIn(layer) {
    if (!layer) return;
    if (M.reduced()) { M.anim(layer, [{ opacity: 0 }, { opacity: 1 }], { duration: 160 }); return; }
    M.anim(layer, [{ transform: 'translateY(100%)' }, { transform: 'translateY(0)' }], { spring: 'rise' });
    LA.$$('[data-rise]', layer).forEach((el, i) => {
      M.anim(el, [{ opacity: 0, transform: 'translateY(26px) scale(.96)' }, { opacity: 1, transform: 'none' }], { spring: 'rise', delay: 120 + i * 70, fill: 'backwards' });
    });
  };
  M.ringOut = function ringOut(layer) {
    if (!layer) return Promise.resolve();
    if (M.reduced()) return done(M.anim(layer, [{ opacity: 1 }, { opacity: 0 }], { duration: 120, fill: 'forwards' }));
    return done(M.anim(layer, [{ transform: 'none', opacity: 1 }, { transform: 'translateY(8%) scale(.96)', opacity: 0 }], { duration: 300, easing: 'cubic-bezier(.4,0,1,1)', fill: 'forwards' }));
  };

  /* ── 6. 응답 링 채움(공개 멤버만): 새 상태 아바타에만 is-new를 붙여 CSS 키프레임 실행 ── */
  const seen = new Set();
  M.markSeen = (key) => seen.add(key);
  M.isNew = function isNew(key) { if (seen.has(key)) return false; seen.add(key); return true; };

  /* ── 7. 위젯 → 앱 열기: 위젯 사각형에서 화면이 펼쳐짐(clip-path) ── */
  M.launch = function launch(layer, fromEl) {
    if (!layer || !fromEl) return Promise.resolve();
    if (M.reduced()) return done(M.anim(layer, [{ opacity: 0 }, { opacity: 1 }], { duration: 140 }));
    const lr = layer.getBoundingClientRect(), fr = fromEl.getBoundingClientRect();
    const k = lr.width / layer.offsetWidth || 1;
    const t = (fr.top - lr.top) / k, l = (fr.left - lr.left) / k, b = (lr.bottom - fr.bottom) / k, rr = (lr.right - fr.right) / k;
    return done(M.anim(layer, [
      { clipPath: 'inset(' + t + 'px ' + rr + 'px ' + b + 'px ' + l + 'px round 28px)', opacity: 0.6 },
      { clipPath: 'inset(0px 0px 0px 0px round 0px)', opacity: 1 }
    ], { spring: 'launch' }));
  };
  /* 위젯 내용 갱신: 새 내용이 살짝 떠오르며 교차(앱 안 미리보기 전용 — 실제 Android 위젯은 기본 교체만) */
  M.widgetUpdate = function widgetUpdate(root) {
    if (!root || M.reduced()) return;
    LA.$$('.w-anim', root).forEach((el, i) => {
      M.anim(el, [{ opacity: 0, transform: 'translateY(6px)' }, { opacity: 1, transform: 'none' }], { duration: 360, delay: i * 40, easing: 'cubic-bezier(.2,.8,.2,1)', fill: 'backwards' });
    });
  };
})();
