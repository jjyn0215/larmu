/* 시안 D 모션 — “조용하고 정밀한 움직임”. 외부 라이브러리 없음(CSS·Web Animations·View Transitions만).
   1) 스프링(응답 시간 response·감쇠비 ζ, 질량 1)을 해석해로 표본화해 CSS linear() 이징 + 정착 시간(±0.2%)으로 바꾼다.
   2) 이 시안은 상태가 바뀔 때마다 화면을 통째로 다시 그린다. 그래서 렌더 직후(after) 직전 렌더의 값(mem)과
      새 DOM을 비교해 “바뀐 것만” 움직인다: 오도미터 숫자 · 스위치 · 세그먼트 표시 · 상태 텍스트 · 목록 행 · 시트/서랍 · 토스트.
   3) 화면 전환은 View Transitions(html[data-vt=종류]로 CSS 분기). 미지원 브라우저는 WAAPI 대체.
   모션 줄이기(prefers-reduced-motion 또는 뷰어 토글 → html.rm)면 이동·튐·반복을 끄고 120ms 안팎의 페이드만 남긴다. */
(function () {
  'use strict';
  const root = document.documentElement;
  const mq = window.matchMedia('(prefers-reduced-motion: reduce)');
  let forced = false;
  const reduced = () => forced || mq.matches;
  const hasLinear = !!(window.CSS && CSS.supports && CSS.supports('transition-timing-function', 'linear(0, 1)'));
  const hasVT = typeof document.startViewTransition === 'function';

  /* ---------- 스프링 → linear() ---------- */
  function spring(response, zeta) {
    const w = (2 * Math.PI) / response;
    const f = zeta < 1
      ? (t) => { const wd = w * Math.sqrt(1 - zeta * zeta); return 1 - Math.exp(-zeta * w * t) * (Math.cos(wd * t) + ((zeta * w) / wd) * Math.sin(wd * t)); }
      : (t) => 1 - Math.exp(-w * t) * (1 + w * t);
    let T = 0;
    for (let t = 0; t < 3; t += 1 / 480) if (Math.abs(1 - f(t)) > 0.002) T = t;
    T += 1 / 480;
    const n = Math.max(24, Math.min(60, Math.round(T * 90)));
    const pts = [];
    for (let i = 0; i <= n; i++) pts.push(i === n ? 1 : +f((T * i) / n).toFixed(4));
    const overshoot = zeta < 1 ? Math.exp((-zeta * Math.PI) / Math.sqrt(1 - zeta * zeta)) * 100 : 0;
    return {
      response, zeta, duration: Math.round(T * 1000), overshoot: +overshoot.toFixed(2),
      easing: hasLinear ? 'linear(' + pts.join(', ') + ')' : (zeta < 1 ? 'cubic-bezier(.25,1.02,.5,1)' : 'cubic-bezier(.2,.8,.2,1)')
    };
  }

  /* 이름 붙은 스프링 — README “모션 스펙” 표와 같은 값. 과한 튐 없이 ζ ≥ 0.78 */
  const S = {
    nav: spring(0.38, 1),       // 푸시/팝: 임계 감쇠, 튕김 0
    shared: spring(0.44, 0.96), // 행 시각 → 편집 시각 공유 요소
    sheet: spring(0.42, 0.88),  // 시트 등장(오버슈트 0.3%)
    sheetH: spring(0.32, 1),    // 시트 → 시트 높이 모핑
    sw: spring(0.26, 0.82),     // 스위치 노브(1.1%)
    seg: spring(0.3, 0.9),      // 세그먼트 표시·탭 점
    odo: spring(0.36, 0.92),    // 오도미터 자리 롤링
    list: spring(0.34, 1),      // 행 펼침
    toast: spring(0.32, 0.9),
    press: spring(0.24, 0.8)    // 요일 칩·체크 눌림
  };
  const EASE = { out: 'cubic-bezier(.2,0,0,1)', in: 'cubic-bezier(.4,0,1,1)', std: 'cubic-bezier(.4,0,.2,1)' };
  for (const k in S) {
    root.style.setProperty('--sp-' + k, S[k].easing);
    root.style.setProperty('--sp-' + k + '-d', S[k].duration + 'ms');
  }
  /* 전환 뒤 화면 안 모션을 시작할 지연(ms) — 새 화면이 대부분 자리 잡은 시점 */
  const SETTLE = { push: 240, pop: 240, tab: 200, fade: 180, ring: 120, 'ring-out': 380, view: 200, web: 200, theme: 0 };

  function anim(el, frames, o) {
    if (!el || !el.animate) return null;
    o = Object.assign({}, o);
    if (o.spring) { const s = S[o.spring]; o.easing = s.easing; if (!o.duration) o.duration = s.duration; delete o.spring; }
    try { return el.animate(frames, o); } catch (e) { return null; }
  }
  const done = (a) => (a ? a.finished.then(() => {}, () => {}) : Promise.resolve());
  function fade(el, from, to, ms, delay, fill) {
    return anim(el, [{ opacity: from }, { opacity: to }], { duration: ms || 120, easing: 'linear', delay: delay || 0, fill: fill || 'backwards' });
  }
  const cssVar = (n) => getComputedStyle(root).getPropertyValue(n).trim();

  /* ---------- 상태 ---------- */
  let mem = blank();
  function blank() { return { odo: {}, tx: {}, txNode: {}, sw: {}, seg: {}, press: {}, lists: {}, reveal: new Set() }; }
  const hints = {};
  const seen = {};
  let settleAt = 0, inVT = false, running = null, shared = null, flashId = null, flashTries = 0;
  let ringLit = false, ringEntering = false, pre = null;
  const wait = () => Math.max(0, settleAt - performance.now());

  function syncClass() { root.classList.toggle('rm', reduced()); }
  syncClass();
  if (mq.addEventListener) mq.addEventListener('change', syncClass);
  document.addEventListener('visibilitychange', () => root.classList.toggle('doc-hidden', document.hidden));
  const io = 'IntersectionObserver' in window
    ? new IntersectionObserver((es) => es.forEach((e) => e.target.classList.toggle('offscreen', !e.isIntersecting))) : null;

  /* ---------- 잔상(ghost): 사라지는 요소를 새 DOM에 잠깐 되돌려 놓고 접는다 ---------- */
  const SAN = ['id', 'data-k', 'data-key', 'data-list', 'data-seg', 'data-odo', 'data-tx', 'data-share', 'data-reveal', 'data-fresh', 'data-sp', 'data-focus-start'];
  function ghost(el) {
    [el].concat(Array.from(el.querySelectorAll('*'))).forEach((n) => {
      SAN.forEach((a) => n.removeAttribute(a));
      if (n.style) n.style.viewTransitionName = '';
    });
    el.classList.add('is-ghost');
    el.setAttribute('inert', '');
    el.setAttribute('aria-hidden', 'true');
    return el;
  }

  /* ---------- 화면 전환 ---------- */
  function nameShared() {
    if (!shared) return false;
    const el = document.querySelector('[data-share="' + CSS.escape(shared) + '"]');
    if (!el) return false;
    const scr = el.closest('.scr');
    if (scr) {
      const a = el.getBoundingClientRect(), b = scr.getBoundingClientRect();
      const bottom = b.bottom - (scr.classList.contains('has-tabs') ? 86 : 0);
      if (a.top < b.top + 4 || a.bottom > bottom) return false;
    }
    el.querySelectorAll('[data-sp]').forEach((p) => { p.style.viewTransitionName = 'ts-' + p.dataset.sp; });
    return true;
  }
  function clearShared() {
    shared = null;
    document.querySelectorAll('[data-sp]').forEach((p) => { p.style.viewTransitionName = ''; });
  }
  /* update는 반드시 한 번 불린다(전환을 건너뛰어도). 반환값: View Transition 사용 여부 */
  function transition(kind, update) {
    if (reduced() || !hasVT) { update(); return false; }
    const hadShared = kind === 'push' || kind === 'pop' ? nameShared() : false;
    if (!hadShared) clearShared();
    root.dataset.vt = kind;
    let called = false;
    const run = () => {
      if (called) return;
      called = true;
      inVT = true;
      settleAt = performance.now() + (SETTLE[kind] || 180);
      try { update(); } finally { inVT = false; }
      if (hadShared) nameShared();
    };
    let t;
    try { t = document.startViewTransition(run); } catch (e) { delete root.dataset.vt; run(); return false; }
    running = t;
    const fin = () => { if (running === t) { running = null; delete root.dataset.vt; clearShared(); } };
    t.ready.catch(() => {});
    t.updateCallbackDone.catch(() => {});
    t.finished.then(fin, fin);
    setTimeout(run, 1500); // 콜백이 불리지 않는 예외 대비(정상이면 이미 불려 무시됨)
    return true;
  }
  /* View Transitions 미지원 또는 모션 줄이기: 새 화면만 WAAPI로 */
  function routeFallback(kind) {
    const el = document.querySelector('#stage .scr, #stage .wmain');
    if (!el || !kind) return;
    if (reduced()) { fade(el, 0, 1, 120); settleAt = performance.now() + 120; return; }
    const from = kind === 'push' ? 'translateX(20px)' : kind === 'pop' ? 'translateX(-20px)' : kind === 'tab' ? 'translateY(6px)' : 'none';
    anim(el, [{ opacity: 0, transform: from }, { opacity: 1, transform: 'none' }],
      kind === 'ring' ? { duration: 420, easing: EASE.out, fill: 'backwards' } : { spring: 'nav', fill: 'backwards' });
    settleAt = performance.now() + (SETTLE[kind] || 180);
  }

  /* ---------- 렌더 직전: 열린 시트·서랍 기억 ---------- */
  function before() {
    const sl = document.querySelector('#stage .sheet-layer:not(.is-ghost)');
    const dl = document.querySelector('#stage .wdrawer-layer:not(.is-ghost)');
    const p = sl && sl.querySelector('.sheet');
    pre = { sheet: sl, sheetName: sl ? sl.dataset.name : null, sheetH: p ? p.offsetHeight : 0, drawer: dl };
  }

  /* ---------- 렌더 직후 ---------- */
  function after(ctx) {
    ctx = ctx || {};
    const rc = !!ctx.routeChanged;
    if (rc && !inVT) routeFallback(ctx.kind);
    if (!inVT && !running) shared = null;
    const delay = wait();
    layers(rc);
    lists(delay);
    segs(rc);
    switches(rc);
    presses(rc);
    odos(delay);
    txs(delay);
    reveals(rc);
    flashRow(delay);
    ringStage(ctx, delay);
    for (const k in hints) delete hints[k];
  }

  /* 시트·서랍: 새로 열림 → 스프링으로 올라옴 / 닫힘 → 잔상이 내려감 / 다른 시트로 바뀜 → 높이 모핑 */
  function layers(rc) {
    const p = pre || {};
    pre = null;
    const sl = document.querySelector('#stage .sheet-layer:not(.is-ghost)');
    if (sl && !p.sheet) enterLayer(sl, '.sheet', 'Y');
    else if (sl && p.sheet && sl.dataset.name !== p.sheetName) morphSheet(sl, p.sheetH);
    else if (!sl && p.sheet && !rc) exitLayer(p.sheet, '.phone', '.sheet', 'Y');
    const dl = document.querySelector('#stage .wdrawer-layer:not(.is-ghost)');
    if (dl && !p.drawer) enterLayer(dl, '.wdrawer', 'X');
    else if (!dl && p.drawer && !rc) exitLayer(p.drawer, '.wapp', '.wdrawer', 'X');
  }
  function enterLayer(layer, sel, axis) {
    const scrim = layer.querySelector('.scrim'), panel = layer.querySelector(sel);
    if (reduced()) { fade(scrim, 0, 1, 120); fade(panel, 0, 1, 140); return; }
    anim(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 260, easing: EASE.out });
    anim(panel, [{ transform: 'translate' + axis + '(100%)' }, { transform: 'none' }], { spring: 'sheet' });
  }
  function exitLayer(old, parentSel, sel, axis) {
    const parent = document.querySelector('#stage ' + parentSel);
    if (!parent) return;
    parent.appendChild(ghost(old));
    const scrim = old.querySelector('.scrim'), panel = old.querySelector(sel);
    let a;
    if (reduced()) a = fade(old, 1, 0, 120, 0, 'forwards');
    else {
      anim(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 220, easing: EASE.std, fill: 'forwards' });
      a = anim(panel, [{ transform: 'none' }, { transform: 'translate' + axis + '(100%)' }], { duration: 240, easing: EASE.in, fill: 'forwards' });
    }
    done(a).then(() => old.remove());
  }
  function morphSheet(layer, oldH) {
    const panel = layer.querySelector('.sheet');
    if (!panel) return;
    const kids = Array.from(panel.children);
    if (reduced()) { kids.forEach((c) => fade(c, 0, 1, 120)); return; }
    const h = panel.offsetHeight;
    if (oldH && Math.abs(h - oldH) > 1) anim(panel, [{ height: oldH + 'px' }, { height: h + 'px' }], { spring: 'sheetH' });
    kids.forEach((c) => anim(c, [{ opacity: 0 }, { opacity: 1 }], { duration: 200, delay: 70, easing: EASE.out, fill: 'backwards' }));
  }

  /* 목록: data-list 컨테이너의 data-key 자식을 직전과 비교 → 새 행 펼침, 빠진 행 잔상 접힘 */
  function lists(delay) {
    document.querySelectorAll('[data-list]').forEach((list) => {
      const id = list.dataset.list;
      const kids = Array.from(list.children).filter((c) => c.dataset.key);
      const keys = kids.map((c) => c.dataset.key);
      const m = mem.lists[id];
      mem.lists[id] = { keys, nodes: new Map(kids.map((c) => [c.dataset.key, c])) };
      if (!m) { kids.filter((c) => c.dataset.fresh).forEach((c) => enterRow(c, delay)); return; }
      const added = kids.filter((c) => !m.nodes.has(c.dataset.key));
      const gone = m.keys.filter((k) => keys.indexOf(k) < 0);
      if (added.length + gone.length > 8) { if (added.length || gone.length) fade(list, 0.2, 1, 180, delay); return; }
      added.forEach((c) => enterRow(c, delay));
      gone.forEach((k) => {
        const old = m.nodes.get(k);
        if (!old || old.isConnected) return;
        let anchor = null;
        for (let i = m.keys.indexOf(k) - 1; i >= 0 && !anchor; i--) anchor = list.querySelector(':scope > [data-key="' + CSS.escape(m.keys[i]) + '"]');
        ghost(old);
        if (anchor) anchor.after(old); else list.prepend(old);
        exitRow(old, delay);
      });
    });
  }
  function box(el) {
    const cs = getComputedStyle(el);
    return { h: el.offsetHeight, pt: cs.paddingTop, pb: cs.paddingBottom };
  }
  function tint(el, delay) {
    const t = el.querySelectorAll('.h-time');
    if (!t.length) return;
    const acc = cssVar('--accent'), ink = cssVar('--ink');
    if (reduced()) return;
    t.forEach((x) => anim(x, [{ color: acc }, { color: acc, offset: 0.45 }, { color: ink }], { duration: 2000, delay, easing: 'ease-out' }));
  }
  function enterRow(el, delay) {
    if (el.closest('.is-entering')) return;
    el.classList.add('is-entering');
    tint(el, delay);
    let a;
    if (reduced()) a = fade(el, 0, 1, 140, Math.min(delay, 120));
    else {
      const b = box(el);
      el.style.overflow = 'hidden';
      a = anim(el, [
        { height: '0px', minHeight: '0px', paddingTop: '0px', paddingBottom: '0px', opacity: 0, transform: 'translateY(-8px)' },
        { height: b.h + 'px', minHeight: '0px', paddingTop: b.pt, paddingBottom: b.pb, opacity: 1, transform: 'none' }
      ], { spring: 'list', delay, fill: 'backwards' });
    }
    done(a).then(() => { el.classList.remove('is-entering'); el.style.overflow = ''; });
  }
  function exitRow(el, delay) {
    if (reduced()) { el.remove(); return; }
    const b = box(el);
    el.style.overflow = 'hidden';
    const a = anim(el, [
      { height: b.h + 'px', minHeight: '0px', paddingTop: b.pt, paddingBottom: b.pb, opacity: 1 },
      { opacity: 0, offset: 0.55 },
      { height: '0px', minHeight: '0px', paddingTop: '0px', paddingBottom: '0px', opacity: 0 }
    ], { duration: 300, easing: EASE.std, delay, fill: 'both' });
    done(a).then(() => el.remove());
  }

  /* 세그먼트: 선택 표시(.seg-ind)가 미끄러진다. 위치는 매 렌더 다시 잰다 */
  function segs(rc) {
    document.querySelectorAll('.seg[data-seg]').forEach((g) => {
      const ind = g.querySelector(':scope > .seg-ind');
      if (!ind) return;
      const btns = Array.from(g.querySelectorAll(':scope > .seg-b'));
      const i = btns.findIndex((b) => b.classList.contains('sel'));
      const k = g.dataset.seg;
      if (i < 0 || !btns[i].offsetWidth) { g.classList.remove('has-ind'); delete mem.seg[k]; return; }
      const x = btns[i].offsetLeft, w = btns[i].offsetWidth;
      ind.style.width = w + 'px';
      ind.style.transform = 'translateX(' + x + 'px)';
      g.classList.add('has-ind');
      const was = mem.seg[k];
      mem.seg[k] = { i, x, w };
      if (rc || !was || was.i === i) return;
      if (reduced()) { fade(ind, 0.3, 1, 120); return; }
      anim(ind, [{ transform: 'translateX(' + was.x + 'px) scaleX(' + (was.w / w).toFixed(4) + ')' }, { transform: 'translateX(' + x + 'px) scaleX(1)' }], { spring: 'seg' });
    });
  }

  /* 스위치: 노브 스프링. 켤 때만 Ember 빛이 노브 출발점에서 차오르고 짧은 후광 */
  function switches(rc) {
    document.querySelectorAll('.sw[data-k]').forEach((b) => {
      const k = b.dataset.k, on = b.classList.contains('on');
      const was = mem.sw[k];
      mem.sw[k] = on;
      if (rc || was === undefined || was === on) return;
      const th = b.querySelector('.sw-thumb'), fill = b.querySelector('.sw-fill'), glow = b.querySelector('.sw-glow');
      if (reduced()) {
        anim(fill, [{ opacity: on ? 0 : 1, transform: 'scale(1)' }, { opacity: on ? 1 : 0, transform: 'scale(1)' }], { duration: 120, easing: 'linear' });
        return;
      }
      anim(th, [{ transform: 'translateX(' + (on ? 0 : 20) + 'px)' }, { transform: 'translateX(' + (on ? 20 : 0) + 'px)' }], { spring: 'sw' });
      if (on) {
        b.classList.add('sw-filling');
        const a = anim(fill, [{ transform: 'scale(0)' }, { transform: 'scale(1)' }], { duration: 320, easing: EASE.out });
        anim(glow, [{ opacity: 0, transform: 'scale(.92)' }, { opacity: 0.32, transform: 'scale(1.06)', offset: 0.35 }, { opacity: 0, transform: 'scale(1.2)' }], { duration: 600, easing: 'ease-out' });
        done(a).then(() => b.classList.remove('sw-filling'));
      } else {
        anim(fill, [{ opacity: 1, transform: 'scale(1)' }, { opacity: 0, transform: 'scale(1)' }], { duration: 180, easing: EASE.std });
      }
    });
  }

  /* 요일 칩·체크: 눌림 촉감(작게 → 제자리), 체크 표시는 선이 그려진다 */
  function presses(rc) {
    document.querySelectorAll('.day[data-k], .check[data-k]').forEach((b) => {
      const k = b.dataset.k;
      const on = b.getAttribute('aria-pressed') === 'true' || b.getAttribute('aria-checked') === 'true';
      const was = mem.press[k];
      mem.press[k] = on;
      if (rc || was === undefined || was === on || reduced()) return;
      if (b.classList.contains('day')) { anim(b, [{ transform: 'scale(' + (on ? 0.86 : 0.94) + ')' }, { transform: 'scale(1)' }], { spring: 'press' }); return; }
      if (!on) return;
      const bx = b.querySelector('.check-box'), path = b.querySelector('.check-box path');
      anim(bx, [{ transform: 'scale(.82)' }, { transform: 'scale(1)' }], { spring: 'press' });
      if (path && path.getTotalLength) {
        const len = Math.ceil(path.getTotalLength());
        anim(path, [{ strokeDasharray: len, strokeDashoffset: len }, { strokeDasharray: len, strokeDashoffset: 0 }], { duration: 240, delay: 40, easing: EASE.out, fill: 'backwards' });
      }
    });
  }

  /* 오도미터: 바뀐 자리만 굴린다. 값이 커지면 아래에서 위로, 작아지면 위에서 아래로 */
  const num = (v) => parseInt(String(v).replace(/\D/g, ''), 10) || 0;
  function odos(delay) {
    document.querySelectorAll('[data-odo]').forEach((el) => {
      const k = el.dataset.odo, v = el.dataset.val || '';
      const was = mem.odo[k];
      mem.odo[k] = v;
      if (was === undefined || was === v) return;
      const dir = hints[k] || (num(v) >= num(was) ? 1 : -1);
      const vv = el.querySelector('.odo-v');
      const cells = vv ? Array.from(vv.querySelectorAll('.dg, .dg-s')) : [];
      const a = Array.from(was), b = Array.from(v);
      if (a.length !== b.length || cells.length !== b.length) {
        if (vv) anim(vv, [{ opacity: 0 }, { opacity: 1 }], { duration: reduced() ? 120 : 260, delay, easing: EASE.out, fill: 'backwards' });
        return;
      }
      let n = 0;
      b.forEach((ch, i) => {
        if (ch === a[i]) return;
        const c = cells[i];
        if (reduced()) fade(c, 0, 1, 120);
        else if (c.classList.contains('dg') && /\d/.test(a[i])) roll(c, a[i], dir, delay + n * 26);
        else anim(c, [{ opacity: 0 }, { opacity: 1 }], { duration: 260, delay, easing: EASE.out, fill: 'backwards' });
        n++;
      });
    });
  }
  function roll(cell, oldCh, dir, delay) {
    const inn = cell.querySelector('.dg-in');
    const g = document.createElement('span');
    g.className = 'dg-old';
    g.textContent = oldCh;
    cell.appendChild(g);
    cell.classList.add('rolling');
    anim(inn, [{ transform: 'translateY(' + dir * 100 + '%)', opacity: 0 }, { transform: 'none', opacity: 1 }], { spring: 'odo', delay, fill: 'backwards' });
    const a = anim(g, [{ transform: 'none', opacity: 1 }, { transform: 'translateY(' + -dir * 100 + '%)', opacity: 0 }], { spring: 'odo', delay, fill: 'both' });
    done(a).then(() => { g.remove(); cell.classList.remove('rolling'); });
  }

  /* 상태 텍스트: 바뀐 글만 조용히 페이드(+4px). data-grow면 비었다/생길 때 높이도 접고 편다 */
  function txs(delay) {
    document.querySelectorAll('[data-tx]').forEach((el) => {
      const k = el.dataset.tx, t = el.textContent;
      const was = mem.tx[k], oldNode = mem.txNode[k];
      mem.tx[k] = t;
      mem.txNode[k] = el;
      if (was === undefined || was === t) return;
      const grow = el.hasAttribute('data-grow');
      if (grow && t === '' && oldNode && oldNode !== el) { shrinkTx(el, oldNode, delay); return; }
      if (reduced()) { fade(el, 0, 1, 120); return; }
      if (grow && was === '') {
        const cs = getComputedStyle(el), h = el.offsetHeight;
        anim(el, [{ height: '0px', marginTop: '0px', opacity: 0, transform: 'translateY(4px)' }, { height: h + 'px', marginTop: cs.marginTop, opacity: 1, transform: 'none' }], { spring: 'list', delay, fill: 'backwards' });
        return;
      }
      anim(el, [{ opacity: 0, transform: 'translateY(5px)' }, { opacity: 1, transform: 'none' }], { duration: 340, easing: EASE.out, delay, fill: 'backwards' });
    });
  }
  function shrinkTx(el, oldNode, delay) {
    if (reduced()) return;
    const kids = Array.from(oldNode.childNodes);
    if (!kids.length) return;
    el.append.apply(el, kids);
    el.classList.add('is-ghost');
    const cs = getComputedStyle(el), h = el.offsetHeight;
    const a = anim(el, [{ height: h + 'px', marginTop: cs.marginTop, opacity: 1 }, { opacity: 0, offset: 0.5 }, { height: '0px', marginTop: '0px', opacity: 0 }], { duration: 300, delay, easing: EASE.std, fill: 'both' });
    done(a).then(() => { if (el.dataset.tx && mem.tx[el.dataset.tx] === '') { el.replaceChildren(); el.classList.remove('is-ghost'); } });
  }

  /* 같은 화면에서 새로 나타난 덩어리(그룹 설정, 오류 문구) */
  function reveals(rc) {
    const now = new Set();
    document.querySelectorAll('[data-reveal]').forEach((el) => {
      const k = el.dataset.reveal;
      now.add(k);
      if (rc || mem.reveal.has(k)) return;
      if (reduced()) fade(el, 0, 1, 120);
      else anim(el, [{ opacity: 0, transform: 'translateY(8px)' }, { opacity: 1, transform: 'none' }], { spring: 'list', fill: 'backwards' });
    });
    mem.reveal = now;
  }

  /* 해제·스누즈 뒤 그 알람 행에 아주 옅은 Ember가 머물다 사라진다 */
  function flashRow(delay) {
    if (!flashId) return;
    const el = document.querySelector('[data-list] > [data-key="' + CSS.escape(flashId) + '"]');
    if (!el) { if (++flashTries > 2) flashId = null; return; }
    flashId = null;
    const c = cssVar('--accent-soft');
    anim(el, [{ backgroundColor: c }, { backgroundColor: c, offset: 0.3 }, { backgroundColor: 'transparent' }], { duration: reduced() ? 240 : 1800, delay, easing: 'ease-out', fill: 'backwards' });
  }

  /* 울림 등장: 어둠 속에서 시각이 천천히 밝아지고, 빛 호흡은 그 뒤에 시작(보일 때만) */
  function ringStage(ctx, delay) {
    const r = document.querySelector('#stage .ring');
    if (io) io.disconnect();
    if (!r) { ringLit = false; ringEntering = false; return; }
    if (io) io.observe(r);
    if (ctx.routeChanged && ctx.kind === 'ring') {
      ringLit = false;
      ringEntering = true;
      r.classList.remove('lit');
      if (reduced()) { ringEntering = false; ringLit = true; r.classList.add('lit'); return; }
      const q = (s) => r.querySelector(s);
      anim(q('.t-ring'), [{ opacity: 0 }, { opacity: 0.08, offset: 0.12 }, { opacity: 1 }], { duration: 1800, delay: delay + 120, easing: 'cubic-bezier(.45,0,.2,1)', fill: 'backwards' });
      anim(q('.ring-k'), [{ opacity: 0 }, { opacity: 1 }], { duration: 700, delay, easing: EASE.out, fill: 'backwards' });
      r.querySelectorAll('.ring-date, .ring-name, .ring-meta').forEach((el, i) =>
        anim(el, [{ opacity: 0, transform: 'translateY(6px)' }, { opacity: 1, transform: 'none' }], { duration: 640, delay: delay + 760 + i * 90, easing: EASE.out, fill: 'backwards' }));
      anim(q('.ring-bot'), [{ opacity: 0, transform: 'translateY(12px)' }, { opacity: 1, transform: 'none' }], { duration: 520, delay: delay + 220, easing: EASE.out, fill: 'backwards' });
      const spent = q('.rdots [data-spent]');
      if (spent) anim(spent, [{ backgroundColor: cssVar('--ring-accent'), boxShadow: 'none' }, { backgroundColor: cssVar('--ring-accent'), boxShadow: 'none', offset: 0.4 }, { backgroundColor: 'transparent' }], { duration: 1400, delay: delay + 900, easing: 'ease-in-out', fill: 'backwards' });
      setTimeout(() => {
        ringEntering = false;
        ringLit = true;
        const cur = document.querySelector('#stage .ring');
        if (cur) cur.classList.add('lit');
      }, delay + 260);
      return;
    }
    if (!ringEntering && !r.classList.contains('lit')) { ringLit = true; r.classList.add('lit'); }
  }

  /* ---------- 토스트 ---------- */
  function toastIn(n) {
    if (reduced()) return fade(n, 0, 1, 120);
    return anim(n, [{ opacity: 0, transform: 'translateY(10px)' }, { opacity: 1, transform: 'none' }], { spring: 'toast' });
  }
  function toastOut(n) {
    if (!n || !n.isConnected) return Promise.resolve();
    return done(reduced() ? fade(n, 1, 0, 120, 0, 'forwards')
      : anim(n, [{ opacity: 1 }, { opacity: 0, transform: 'translateY(4px)' }], { duration: 200, easing: EASE.in, fill: 'forwards' }));
  }

  window.Motion = {
    S, EASE, spring, reduced, hasVT, hasLinear,
    forced: () => forced,
    setReduce(v) { forced = !!v; syncClass(); },
    willTransition: () => hasVT && !reduced(),
    transition, before, after, toastIn, toastOut,
    hint(key, dir) { hints[key] = dir > 0 ? 1 : -1; },
    share(id) { shared = id || null; },
    flash(id) { flashId = id; flashTries = 0; },
    ringLit: () => ringLit,
    ringOff() { ringLit = false; ringEntering = false; },
    seed(ns, ids) { seen[ns] = new Set(ids); },
    fresh(ns, id) { const s = seen[ns] || (seen[ns] = new Set()); if (s.has(id)) return false; s.add(id); return true; },
    reset() { mem = blank(); shared = null; flashId = null; ringLit = false; ringEntering = false; }
  };
})();
