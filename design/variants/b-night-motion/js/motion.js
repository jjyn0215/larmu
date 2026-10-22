/* 시안 B 모션 엔진 — 외부 라이브러리 없이 CSS linear() 스프링 + Web Animations API + View Transitions API.
   B의 모션 문법은 “밤에서 아침으로”: 켜기·추가·해제는 해가 뜨듯(아래 → 위, 밝아짐), 끄기·삭제·스누즈는 해가 지듯(위 → 아래, 어두워짐).
   이 앱은 상태가 바뀔 때마다 화면 전체를 다시 그린다. 그래서 그리기 직전 상태를 capture()로 기억하고,
   그린 직후 after()에서 바뀐 것만 골라 움직인다(이전 DOM 노드는 ‘유령’으로 잠깐 다시 붙여 퇴장 연출).
   모션 줄이기(시스템 prefers-reduced-motion 또는 뷰어 토글)면 이동·튐·반복을 끄고 160ms 이하 페이드만 남긴다. */
(function () {
  'use strict';
  const B = window.B;
  const h = B.h;
  const root = document.documentElement;
  const M = B.motion = {};

  /* ── 모션 줄이기 ── */
  const mq = window.matchMedia ? window.matchMedia('(prefers-reduced-motion: reduce)') : { matches: false };
  const RM_KEY = 'letsalarm-variant-b-motion-rm';
  let forced = false;
  try { forced = localStorage.getItem(RM_KEY) === '1'; } catch (e) { /* 저장소 없음 */ }
  M.system = () => !!mq.matches;
  M.forced = () => forced;
  M.reduced = () => forced || !!mq.matches;
  M.setReduced = function (v) {
    forced = !!v;
    try { localStorage.setItem(RM_KEY, forced ? '1' : '0'); } catch (e) { /* 저장소 없음 */ }
    syncAttr();
  };
  function syncAttr() { root.toggleAttribute('data-reduce-motion', M.reduced()); }
  if (mq.addEventListener) mq.addEventListener('change', syncAttr);
  syncAttr();

  /* ── 스프링 → CSS linear() ──
     질량 1, 강성 k, 감쇠비 ζ의 감쇠 조화 진동자 해석해를 표본화한다. 정착 = |x − 1| < 0.002가 끝나는 시점.
     Compose의 spring(dampingRatio = ζ, stiffness = k)와 같은 값이다. */
  const LINEAR_OK = !!(window.CSS && CSS.supports && CSS.supports('transition-timing-function', 'linear(0, 1)'));
  function spring(k, z) {
    const w0 = Math.sqrt(k);
    const f = z < 1
      ? (t) => { const wd = w0 * Math.sqrt(1 - z * z); return 1 - Math.exp(-z * w0 * t) * (Math.cos(wd * t) + (z * w0 / wd) * Math.sin(wd * t)); }
      : (t) => 1 - Math.exp(-w0 * t) * (1 + w0 * t);
    let last = 0, peak = 0;
    for (let t = 0; t < 4; t += 1 / 240) { const x = f(t); if (Math.abs(x - 1) > 0.002) last = t; if (x > peak) peak = x; }
    const T = last + 1 / 240;
    const n = Math.max(24, Math.min(64, Math.round(T * 60)));
    const pts = [];
    for (let i = 0; i <= n; i++) pts.push(i === n ? 1 : +f(T * i / n).toFixed(4));
    const over = Math.max(0, peak - 1);
    return {
      k, z, duration: Math.round(T * 1000), overshoot: Math.round(over * 1000) / 10,
      easing: LINEAR_OK ? 'linear(' + pts.join(', ') + ')' : (over > 0.02 ? 'cubic-bezier(.3,1.25,.5,1)' : 'cubic-bezier(.2,.8,.2,1)')
    };
  }
  M.spring = spring;

  /* README ‘모션 스펙’ 표와 같은 값 */
  const SPR = M.SPR = {
    knob: spring(400, 0.75),  // 스위치 손잡이·선택 팝·탭 알약 (387ms, 2.8% 넘침)
    roll: spring(420, 0.82),  // 숫자 롤링 (396ms, 1.1%)
    sheet: spring(380, 0.86), // 하단 시트·토스트·스누즈 띠 (412ms, 0.5%)
    morph: spring(220, 0.92), // 카드 ↔ 편집 시트, 푸시, 목록 FLIP, 울림 글자 (429ms, 0.1%)
    rise: spring(120, 1),     // 카드 일출(켜기) (775ms, 임계 감쇠)
    dawn: spring(50, 1)       // 울림 해돋이 (1200ms, 임계 감쇠)
  };
  const EASE = M.EASE = {
    enter: 'cubic-bezier(0,0,.2,1)',  // 감속 등장
    exit: 'cubic-bezier(.4,0,1,1)',   // 가속 퇴장
    set: 'cubic-bezier(.45,0,.55,1)', // 일몰: 천천히 기울어 천천히 가라앉음
    sink: 'cubic-bezier(.5,0,.7,.4)'  // 해가 지평선 아래로(끝으로 갈수록 빨라짐)
  };
  for (const n of Object.keys(SPR)) {
    root.style.setProperty('--ease-' + n, SPR[n].easing);
    root.style.setProperty('--dur-' + n, SPR[n].duration + 'ms');
  }

  /* WAAPI 래퍼. o.spring = 프리셋 이름. 모션 줄이기면 opacity만 남겨 160ms 이하로(o.reduced로 대체 키프레임 지정 가능). */
  function anim(el, frames, o) {
    if (!el || !el.animate) return null;
    o = Object.assign({ fill: 'backwards' }, o);
    if (o.spring) { const s = SPR[o.spring]; o.easing = s.easing; if (!o.duration) o.duration = s.duration; }
    const red = o.reduced, motionOnly = o.motionOnly;
    delete o.spring; delete o.reduced; delete o.motionOnly;
    if (M.reduced()) {
      if (motionOnly) return null;
      let fades = red || frames.map((f) => { const x = { opacity: f.opacity == null ? 1 : f.opacity }; if (f.offset != null) x.offset = f.offset; return x; });
      if (!fades.length || fades.every((f) => f.opacity === 1)) return null;
      return el.animate(fades, { duration: Math.min(o.duration || 160, 160), easing: 'linear', fill: o.fill });
    }
    return el.animate(frames, o);
  }
  M.anim = anim;
  const done = (a) => (a ? a.finished.then(() => {}, () => {}) : Promise.resolve());
  const esc = (s) => (window.CSS && CSS.escape ? CSS.escape(s) : String(s).replace(/"/g, '\\"'));

  /* ── 무한 반복은 보일 때만 ── */
  let io = null;
  const LOOPS = '.stars, .al-card, .horizon-sun, .ring-dismiss';
  function observeLoops(scope) {
    if (io) io.disconnect();
    const els = scope.querySelectorAll(LOOPS);
    if (!('IntersectionObserver' in window)) { els.forEach((e) => e.classList.add('in-view')); return; }
    io = new IntersectionObserver((ents) => ents.forEach((e) => e.target.classList.toggle('in-view', e.isIntersecting)));
    els.forEach((e) => io.observe(e));
  }
  document.addEventListener('visibilitychange', () => root.classList.toggle('doc-hidden', document.hidden));
  /* 다시 그려도 반복 애니메이션이 처음부터 시작하지 않도록 전역 시계에 위상을 맞춘다. */
  function phaseLoops(scope) {
    const t = -Math.round(performance.now()) + 'ms';
    scope.querySelectorAll('.phone-screen, .browser').forEach((s) => s.style.setProperty('--loop-t', t));
    scope.querySelectorAll('.al-card[data-id]').forEach((c) => {
      let x = 0;
      for (const ch of c.dataset.id) x = (x * 31 + ch.charCodeAt(0)) >>> 0;
      c.style.setProperty('--loop-salt', -(x % 18000) + 'ms');
    });
  }

  /* ── 유령: 다시 그리기로 떨어져 나간 이전 노드를 퇴장 연출 동안 새 화면에 다시 붙인다 ── */
  const ghosts = new Set();
  function strip(node) {
    [node].concat(Array.from(node.querySelectorAll('*'))).forEach((e) => {
      ['id', 'role', 'aria-modal', 'aria-labelledby', 'aria-describedby', 'data-k', 'data-live', 'tabindex'].forEach((a) => e.removeAttribute(a));
      if (e.style && e.style.viewTransitionName) e.style.viewTransitionName = '';
    });
  }
  function keep(node, hostSel) {
    node.classList.add('fx-ghost');
    node.setAttribute('aria-hidden', 'true');
    node.inert = true;
    const g = { node, hostSel };
    ghosts.add(g);
    return () => { ghosts.delete(g); node.remove(); };
  }
  function reattach(viewer) {
    ghosts.forEach((g) => {
      if (g.node.isConnected) return;
      const host = viewer.querySelector(g.hostSel);
      if (host) host.appendChild(g.node); else ghosts.delete(g);
    });
  }
  M.ghostCount = () => ghosts.size;

  /* ── 그리기 전 상태 ── */
  const viewerEl = () => document.getElementById('viewer');
  M.domRoute = () => ((viewerEl() && viewerEl().getAttribute('data-route')) || '').split(':')[0];
  M.capture = function (viewer) {
    const p = { route: viewer.getAttribute('data-route') || '' };
    p.name = p.route.split(':')[0];
    p.screen = viewer.querySelector('.phone-screen');
    p.scroll = viewer.querySelector('.phone-screen > .scroll');
    p.sheet = viewer.querySelector('.phone-screen > .sheet-layer:not(.fx-ghost)');
    p.sheetType = p.sheet ? p.sheet.dataset.type : null;
    p.drawer = viewer.querySelector('.browser .web > .w-drawer-layer:not(.fx-ghost)');
    p.ring = viewer.querySelector('.phone-screen > .scroll .ring');
    const cd = viewer.querySelector('[data-live="countdown"]');
    p.countdown = cd ? (cd.dataset.rollText != null ? cd.dataset.rollText : cd.textContent) : null;
    p.ctrl = new Map();
    viewer.querySelectorAll('.stage [data-k]').forEach((el) => {
      if (el.closest('.fx-ghost')) return;
      const s = el.getAttribute('aria-checked') || el.getAttribute('aria-pressed');
      if (s != null) p.ctrl.set(el.dataset.k, s);
    });
    p.cards = new Map();
    viewer.querySelectorAll('.stage .al-card[data-id]:not(.fx-leaving)').forEach((c) => { if (!c.closest('.fx-ghost')) p.cards.set(c.dataset.id, !c.classList.contains('off')); });
    p.segs = new Map();
    viewer.querySelectorAll('.stage .seg[role=radiogroup]').forEach((s) => {
      p.segs.set(s.getAttribute('aria-label'), Array.from(s.querySelectorAll('.seg-opt')).findIndex((o) => o.classList.contains('sel')));
    });
    p.times = {};
    ['e-h', 'e-m'].forEach((k) => { const el = viewer.querySelector('[data-k="' + k + '"]'); if (el) p.times[k] = +el.value; });
    const nx = viewer.querySelector('.e-next');
    p.eNext = nx ? nx.textContent : null;
    p.flip = new Map();
    viewer.querySelectorAll('.phone-screen > .scroll [data-flip]').forEach((el) => p.flip.set(el.dataset.flip, el.getBoundingClientRect()));
    const pill = viewer.querySelector('.phone-screen > .tabbar .tab-pill');
    p.tabX = pill ? pill.getBoundingClientRect().left : null;
    return p;
  };

  /* ── 그린 뒤 ── */
  M.after = function (prev, viewer) {
    reattach(viewer);
    observeLoops(viewer);
    phaseLoops(viewer);
    const route = viewer.getAttribute('data-route') || '';
    const name = route.split(':')[0];
    const same = !!prev.route && prev.route === route;
    const screen = viewer.querySelector('.phone-screen');
    if (same) {
      flipList(prev, viewer);
      cardsToggle(prev, viewer);
      controls(prev, viewer);
      segThumbs(prev, viewer);
      editTime(prev, viewer);
      layers(prev, viewer, screen);
    }
    countdown(prev, viewer, same);
    if (name === 'ring' && prev.name !== 'ring') ringIn(viewer);
    if (prev.ring && name !== 'ring') ringOut(prev, viewer);
    if (name === 'welcome' && prev.name !== 'welcome') sunUp(viewer.querySelector('.welcome .horizon-sun'), 150);
    navAfter(prev, viewer, name, same);
  };

  /* ═════ 1. 화면 전환(View Transitions, 미지원이면 WAAPI) ═════ */
  const LEVEL = { today: 0, together: 0, history: 0, welcome: 0, web: 0, settings: 1, group: 1, invite: 1, join: 1 };
  const TABS = ['today', 'together', 'history'];
  M.kindFor = function (from, to, back) {
    if (!from || from === to) return 'none';
    if (from === 'ring' || to === 'ring') return 'none'; // 울림은 전용 연출(7·8)
    if (to === 'edit') return 'sheet-open';
    if (from === 'edit') return 'sheet-close';
    if (from === 'web' || to === 'web' || from === 'welcome' || to === 'welcome') return 'fade';
    if (TABS.indexOf(from) >= 0 && TABS.indexOf(to) >= 0) return 'tab';
    const a = LEVEL[from] || 0, b = LEVEL[to] || 0;
    if (b > a) return 'push';
    if (b < a) return 'pop';
    return back ? 'pop' : 'push';
  };

  let navCtx = null, running = null;
  let lastPress = null, lastPressAt = 0;
  document.addEventListener('pointerdown', (e) => { lastPress = e.target.closest && e.target.closest('[data-k]'); lastPressAt = Date.now(); }, true);
  function nameEl(ctx, el, n) { if (!el) return; el.style.viewTransitionName = n; ctx.named.push(el); }
  function visibleBox(screen) {
    const r = screen.getBoundingClientRect();
    const tb = screen.querySelector(':scope > .tabbar');
    return { top: r.top + 32, bottom: tb ? tb.getBoundingClientRect().top : r.bottom };
  }
  function fullyVisible(el, screen) {
    if (!el || !screen) return false;
    const b = visibleBox(screen), r = el.getBoundingClientRect();
    return r.height > 0 && r.top >= b.top - 1 && r.bottom <= b.bottom + 1;
  }
  function ensureVisible(el, screen) {
    const sc = screen && screen.querySelector(':scope > .scroll');
    if (!sc || !el) return;
    const b = visibleBox(screen), r = el.getBoundingClientRect();
    if (r.bottom > b.bottom - 12) sc.scrollTop += r.bottom - b.bottom + 16;
    else if (r.top < b.top + 12) sc.scrollTop -= b.top - r.top + 16;
  }

  /** 상태는 이미 바뀐 뒤 그리기(render)만 전환으로 감싼다. 미지원·숨김·‘none’이면 바로 그린다. */
  M.navigate = function (kind, ctx, render) {
    ctx = Object.assign({ kind, named: [], afterVT: [] }, ctx);
    if (kind === 'sheet-open') M.editId = ctx.id || null;
    const canVT = typeof document.startViewTransition === 'function' && !document.hidden && kind !== 'none';
    if (!canVT) { ctx.vt = false; navCtx = ctx; try { render(); } finally { navCtx = null; } return; }
    if (M.reduced()) ctx.kind = 'fade';
    ctx.vt = true;
    if (running) { try { running.skipTransition(); } catch (e) { /* 이미 끝남 */ } }
    const screen = document.querySelector('.phone-screen');
    if (ctx.kind === 'sheet-open' && screen) {
      /* 원래 카드(또는 누른 + 버튼) → 편집 시트 */
      let src = ctx.id && screen.querySelector('.al-card[data-id="' + esc(ctx.id) + '"]');
      if (!src && ctx.isNew && lastPress && Date.now() - lastPressAt < 1500 && screen.contains(lastPress) && /^(add-top|add-sec|empty-add|g-add)$/.test(lastPress.dataset.k)) src = lastPress;
      if (src && fullyVisible(src, screen)) {
        nameEl(ctx, src, 'al-sheet');
        const chip = src.querySelector('.al-time');
        if (chip) { nameEl(ctx, chip, 'al-time'); ctx.sharedTime = true; }
      }
    }
    if (ctx.kind === 'sheet-close' && screen) {
      const sc = screen.querySelector(':scope > .scroll');
      nameEl(ctx, sc, 'al-sheet');
      const tr = sc && sc.querySelector('.time-row');
      if (tr && fullyVisible(tr, screen)) { nameEl(ctx, tr, 'al-time'); ctx.sharedTime = true; }
    }
    root.dataset.vt = ctx.kind;
    let vt;
    try {
      vt = document.startViewTransition(() => { navCtx = ctx; try { render(); } finally { navCtx = null; } });
    } catch (e) {
      delete root.dataset.vt; ctx.named.forEach((el) => { el.style.viewTransitionName = ''; });
      ctx.vt = false; navCtx = ctx; try { render(); } finally { navCtx = null; } return;
    }
    running = vt;
    vt.ready.catch(() => {});
    vt.updateCallbackDone.catch(() => {});
    vt.finished.catch(() => {}).then(() => {
      if (running === vt) { running = null; delete root.dataset.vt; }
      ctx.named.forEach((el) => { el.style.viewTransitionName = ''; });
      ctx.afterVT.forEach((f) => f());
    });
  };
  M.isTransitioning = () => !!running;

  function navAfter(prev, viewer, name, same) {
    const ctx = navCtx && navCtx.to === name ? navCtx : null;
    const screen = viewer.querySelector('.phone-screen');
    const scroll = screen && screen.querySelector(':scope > .scroll');
    if (!same && prev.tabX != null) pillSlide(viewer, prev.tabX);
    if (!ctx) return;
    let ghostCard = null, target = null;
    if (ctx.kind === 'sheet-close' || (ctx.kind === 'fade' && ctx.from === 'edit')) {
      if (M.pendingDelete) ghostCard = insertDeleted(viewer, M.pendingDelete);
      target = ghostCard || (ctx.id && screen && screen.querySelector('.al-card[data-id="' + esc(ctx.id) + '"]:not(.fx-leaving)'));
      if (target && M.pendingAdd === ctx.id) ensureVisible(target, screen);
    }
    const added = M.pendingAdd === ctx.id ? target : null;
    M.pendingDelete = null; M.pendingAdd = null;
    const finish = () => {
      if (ghostCard) collapse(ghostCard);
      else if (added && !added.classList.contains('off')) glow(added, 0);
    };
    if (ctx.vt) {
      if (ctx.kind === 'sheet-open' && scroll) {
        nameEl(ctx, scroll, 'al-sheet');
        if (ctx.sharedTime) nameEl(ctx, scroll.querySelector('.time-row'), 'al-time');
      }
      if (ctx.kind === 'sheet-close' && target && fullyVisible(target, screen)) {
        nameEl(ctx, target, 'al-sheet');
        if (ctx.sharedTime) nameEl(ctx, target.querySelector('.al-time'), 'al-time');
      }
      ctx.afterVT.push(finish);
      return;
    }
    /* View Transitions 미지원 대체 경로 */
    if (!scroll) { finish(); return; }
    const k = ctx.kind;
    if (M.reduced() && k !== 'sheet-close') { anim(scroll, [{ opacity: 0 }, { opacity: 1 }], { duration: 140 }); finish(); return; }
    if (k === 'sheet-open') anim(scroll, [{ transform: 'translateY(100%)' }, { transform: 'none' }], { spring: 'sheet', reduced: [{ opacity: 0 }, { opacity: 1 }] });
    else if (k === 'sheet-close') {
      if (prev.scroll && screen) {
        strip(prev.scroll);
        prev.scroll.style.top = '32px';
        prev.scroll.style.zIndex = '25';
        const release = keep(prev.scroll, '.phone-screen');
        screen.appendChild(prev.scroll);
        done(anim(prev.scroll, [{ transform: 'none' }, { transform: 'translateY(100%)' }], { duration: 300, easing: EASE.exit, fill: 'forwards', reduced: [{ opacity: 1 }, { opacity: 0 }] })).then(release);
      }
      setTimeout(finish, M.reduced() ? 0 : 220);
      return;
    } else if (k === 'push' || k === 'pop') anim(scroll, [{ transform: 'translateX(' + (k === 'push' ? 28 : -28) + 'px)', opacity: 0 }, { transform: 'none', opacity: 1 }], { spring: 'morph' });
    else anim(scroll, [{ opacity: 0, transform: 'translateY(8px)' }, { opacity: 1, transform: 'none' }], { duration: 260, easing: EASE.enter });
    finish();
  }

  /* 탭 알약: 이전 탭 자리에서 미끄러져 온다 */
  function pillSlide(viewer, oldX) {
    const pill = viewer.querySelector('.phone-screen > .tabbar .tab-pill');
    if (!pill) return;
    const nx = pill.getBoundingClientRect().left;
    if (Math.abs(nx - oldX) < 1) return;
    anim(pill, [{ transform: 'translateX(' + (oldX - nx) + 'px)' }, { transform: 'none' }], { spring: 'knob', motionOnly: true });
  }

  /* ═════ 2. 목록: 추가(일출 빛)·삭제(일몰 후 접힘)·높이 변화(FLIP) ═════ */
  function insertDeleted(viewer, al) {
    const screen = viewer.querySelector('.phone-screen');
    if (!screen || !B.S || !B.S.alarmCard) return null;
    let stack = null, inGroup = false;
    screen.querySelectorAll('.sec-card').forEach((s) => {
      if (stack) return;
      const lab = s.getAttribute('aria-label');
      if (al.kind === 'group' && (lab === '그룹 알람' || lab === '이 그룹의 알람')) { stack = s.querySelector('.card-stack'); inGroup = lab === '이 그룹의 알람'; }
      if (al.kind === 'personal' && lab === '내 알람') stack = s.querySelector('.card-stack');
    });
    if (!stack) return null;
    const t = al.hour * 60 + al.minute;
    const before = Array.from(stack.querySelectorAll(':scope > .al-card')).find((c) => {
      const x = B.alarmById(c.dataset.id);
      return x && x.hour * 60 + x.minute > t;
    });
    let card;
    try { card = B.S.alarmCard(al, { inGroup }); } catch (e) { return null; }
    card.classList.add('fx-leaving');
    card.removeAttribute('data-flip');
    card.setAttribute('aria-hidden', 'true');
    card.inert = true;
    card.querySelectorAll('[data-k]').forEach((e) => e.removeAttribute('data-k'));
    stack.insertBefore(card, before || null);
    return card;
  }
  /* 삭제: 하늘이 지고(일몰) 자리가 접힌다 */
  function collapse(card) {
    if (!card.isConnected) return;
    const hgt = card.offsetHeight;
    if (M.reduced()) { done(anim(card, [{ opacity: 1 }, { opacity: 0 }], { duration: 160, fill: 'forwards' })).then(() => card.remove()); return; }
    card.classList.add('fx-set');
    card.classList.add('off');
    const sw = card.querySelector('.sw');
    if (sw) sw.classList.remove('on');
    const a = anim(card, [
      { height: hgt + 'px', marginTop: '0px', opacity: 1 },
      { height: hgt + 'px', marginTop: '0px', opacity: 1, offset: 0.5 },
      { height: '0px', marginTop: '-10px', opacity: 0 }
    ], { duration: 980, easing: 'cubic-bezier(.4,0,.2,1)', fill: 'forwards' });
    done(a).then(() => card.remove());
  }
  /* 추가·켜기: 카드 아래에서 따뜻한 빛이 떠오른다 */
  function glow(card, delay) {
    anim(card && card.querySelector('.al-glow'), [
      { opacity: 0, transform: 'translateY(45%) scale(.8)' },
      { opacity: 0.85, transform: 'translateY(5%) scale(1)', offset: 0.45 },
      { opacity: 0, transform: 'translateY(-18%) scale(1.1)' }
    ], { duration: 1100, delay: delay || 0, easing: 'cubic-bezier(.2,.6,.3,1)', motionOnly: true });
  }
  M.glow = glow;

  function flipList(prev, viewer) {
    if (M.reduced()) return;
    const els = Array.from(viewer.querySelectorAll('.phone-screen > .scroll [data-flip]'));
    const dy = new Map();
    els.forEach((el) => {
      const a = prev.flip.get(el.dataset.flip);
      if (a) dy.set(el, a.top - el.getBoundingClientRect().top);
    });
    els.forEach((el) => {
      if (!dy.has(el)) {
        if (prev.flip.size) anim(el, [{ opacity: 0, transform: 'translateY(6px)' }, { opacity: 1, transform: 'none' }], { duration: 240, easing: EASE.enter });
        return;
      }
      let d = dy.get(el);
      const par = el.parentElement && el.parentElement.closest('[data-flip]');
      if (par && dy.has(par)) d -= dy.get(par);
      if (Math.abs(d) < 1) return;
      anim(el, [{ transform: 'translateY(' + d + 'px)' }, { transform: 'none' }], { spring: 'morph', motionOnly: true });
    });
  }

  /* ═════ 3. 하단 시트·웹 서랍 ═════ */
  let ringGhostUntil = 0;
  function layers(prev, viewer, screen) {
    const nl = screen && screen.querySelector(':scope > .sheet-layer:not(.fx-ghost)');
    if (nl && (!prev.sheet || prev.sheetType !== nl.dataset.type)) {
      const sheet = nl.querySelector('.msheet'), scrim = nl.querySelector('.scrim');
      if (prev.sheet) {
        anim(sheet, [{ opacity: 0, transform: 'translateY(20px)' }, { opacity: 1, transform: 'none' }], { spring: 'sheet' });
      } else {
        const delay = Math.max(0, ringGhostUntil - performance.now());
        anim(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 240, delay, easing: 'linear' });
        anim(sheet, [{ transform: 'translateY(100%)' }, { transform: 'none' }], { spring: 'sheet', delay, reduced: [{ opacity: 0 }, { opacity: 1 }] });
      }
    } else if (!nl && prev.sheet && screen) {
      out(prev.sheet, '.phone-screen', screen, 'translateY(100%)');
    }
    const web = viewer.querySelector('.browser .web');
    const nd = web && web.querySelector(':scope > .w-drawer-layer:not(.fx-ghost)');
    if (nd && !prev.drawer) {
      anim(nd.querySelector('.scrim'), [{ opacity: 0 }, { opacity: 1 }], { duration: 220, easing: 'linear' });
      anim(nd.querySelector('.msheet'), [{ transform: 'translateX(100%)' }, { transform: 'none' }], { spring: 'sheet', reduced: [{ opacity: 0 }, { opacity: 1 }] });
    } else if (!nd && prev.drawer && web) {
      out(prev.drawer, '.browser .web', web, 'translateX(100%)');
    }
  }
  function out(layer, hostSel, host, to) {
    strip(layer);
    const release = keep(layer, hostSel);
    host.appendChild(layer);
    const a = anim(layer.querySelector('.msheet'), [{ transform: 'none' }, { transform: to }], { duration: 240, easing: EASE.exit, fill: 'forwards', reduced: [{ opacity: 1 }, { opacity: 0 }] });
    anim(layer.querySelector('.scrim'), [{ opacity: 1 }, { opacity: 0 }], { duration: 220, fill: 'forwards' });
    done(a).then(release);
  }

  /* ═════ 4. 토글·선택: 카드 일출/일몰, 스위치 손잡이, 선택 팝, 세그먼트 썸 ═════ */
  function cardsToggle(prev, viewer) {
    viewer.querySelectorAll('.stage .al-card[data-id]:not(.fx-leaving)').forEach((card) => {
      if (card.closest('.fx-ghost')) return;
      const id = card.dataset.id;
      if (!prev.cards.has(id)) return;
      const now = !card.classList.contains('off');
      if (prev.cards.get(id) !== now) M.cardSky(card, now);
    });
  }
  /** 켜기 = 하늘 피부가 아래에서 떠오르며 밝아짐(+빛), 끄기 = 아래로 가라앉으며 밤색으로. */
  M.cardSky = function (card, on) {
    const skin = card.querySelector('.al-skin');
    const sw = card.querySelector('.sw');
    if (M.reduced()) { anim(skin, on ? [{ opacity: 0 }, { opacity: 1 }] : [{ opacity: 1 }, { opacity: 0 }], { duration: 150 }); return; }
    card.classList.add('fx-instant');
    card.classList.toggle('off', on);
    if (sw) sw.classList.toggle('on', !on);
    void card.offsetWidth; // 이전 상태를 한 번 계산시켜 CSS 전환의 출발점으로 쓴다
    card.classList.remove('fx-instant');
    card.classList.add(on ? 'fx-rise' : 'fx-set');
    card.classList.toggle('off', !on);
    if (sw) sw.classList.toggle('on', on);
    if (on) glow(card, 120);
    anim(card.querySelector('.al-badges'), [{ opacity: 0, transform: 'translateY(-4px)' }, { opacity: 1, transform: 'none' }], { duration: 260, delay: 160, easing: EASE.enter });
    setTimeout(() => card.classList.remove('fx-rise', 'fx-set'), 1200);
  };
  function flipSwitch(sw, on) {
    if (M.reduced()) return;
    sw.classList.add('fx-instant');
    sw.classList.toggle('on', !on);
    void sw.offsetWidth;
    sw.classList.remove('fx-instant');
    sw.classList.toggle('on', on);
  }
  function controls(prev, viewer) {
    viewer.querySelectorAll('.stage [data-k]').forEach((el) => {
      const k = el.dataset.k;
      if (!prev.ctrl.has(k) || el.closest('.fx-ghost')) return;
      const s = el.getAttribute('aria-checked') || el.getAttribute('aria-pressed');
      if (s == null || s === prev.ctrl.get(k)) return;
      const on = s === 'true';
      if (el.classList.contains('sw')) { if (!el.closest('.al-card')) flipSwitch(el, on); return; }
      if (!on || el.classList.contains('seg-opt')) return;
      const target = el.querySelector('.sky-dot, .cbox') || el;
      anim(target, [{ transform: 'scale(.84)' }, { transform: 'none' }], { spring: 'knob', motionOnly: true });
    });
  }
  function segThumbs(prev, viewer) {
    if (M.reduced()) return;
    viewer.querySelectorAll('.stage .seg[role=radiogroup]').forEach((seg) => {
      const key = seg.getAttribute('aria-label');
      if (!prev.segs.has(key)) return;
      const opts = Array.from(seg.querySelectorAll('.seg-opt'));
      const ni = opts.findIndex((o) => o.classList.contains('sel'));
      const oi = prev.segs.get(key);
      if (ni < 0 || oi < 0 || ni === oi || !opts[oi]) return;
      const to = opts[ni], from = opts[oi];
      const sr = seg.getBoundingClientRect(), tr = to.getBoundingClientRect(), fr = from.getBoundingClientRect();
      const cs = getComputedStyle(to);
      const thumb = h('span', { class: 'seg-thumb', 'aria-hidden': 'true' });
      Object.assign(thumb.style, {
        left: (tr.left - sr.left - seg.clientLeft) + 'px', top: (tr.top - sr.top - seg.clientTop) + 'px',
        width: tr.width + 'px', height: tr.height + 'px', background: cs.backgroundColor, borderRadius: cs.borderTopLeftRadius
      });
      seg.insertBefore(thumb, seg.firstChild);
      [to, from].forEach((o) => o.classList.add('fx-instant'));
      to.classList.remove('sel'); from.classList.add('sel');
      void seg.offsetWidth;
      [to, from].forEach((o) => o.classList.remove('fx-instant'));
      to.classList.add('sel', 'fx-under'); from.classList.remove('sel');
      const a = anim(thumb, [{ transform: 'translateX(' + (fr.left - tr.left) + 'px) scaleX(' + (fr.width / tr.width) + ')' }, { transform: 'none' }], { spring: 'knob', fill: 'none' });
      done(a).then(() => { thumb.remove(); to.classList.remove('fx-under'); });
    });
  }

  /* ═════ 5. 숫자 롤링: 카운트다운 헤드라인·편집 시각 ═════ */
  /** 바뀐 숫자만 아래에서 올라오고 이전 숫자는 위로 빠진다. 단어는 줄바꿈되지 않게 묶는다. */
  M.rollText = function (el, next, o) {
    o = o || {};
    const prevText = el.dataset.rollText != null ? el.dataset.rollText : el.textContent;
    el.dataset.rollText = next;
    if (!o.enter && prevText === next) return;
    const red = M.reduced();
    const shape = (s) => s.replace(/\d/g, '0');
    const sameShape = shape(prevText) === shape(next);
    el.textContent = '';
    let word = null, di = 0;
    for (let i = 0; i < next.length; i++) {
      const ch = next[i];
      if (/\s/.test(ch)) { word = null; el.appendChild(document.createTextNode(ch)); continue; }
      if (!word) { word = h('span', { class: 'roll-word' }); el.appendChild(word); }
      if (!/\d/.test(ch)) { word.appendChild(document.createTextNode(ch)); continue; }
      const neu = h('span', { class: 'roll-new' }, ch);
      const slot = h('span', { class: 'roll-slot' }, neu);
      word.appendChild(slot);
      const changed = o.enter || !sameShape || prevText[i] !== ch;
      if (!changed) continue;
      if (red) { if (!o.enter) anim(neu, [{ opacity: 0.25 }, { opacity: 1 }], { duration: 140 }); continue; }
      anim(neu, [{ transform: 'translateY(.62em)', opacity: 0 }, { transform: 'none', opacity: 1 }], { spring: 'roll', delay: o.enter ? 80 + di * 45 : 0 });
      di++;
      if (!o.enter && sameShape) {
        const old = h('span', { class: 'roll-old', 'aria-hidden': 'true' }, prevText[i]);
        slot.appendChild(old);
        done(anim(old, [{ transform: 'none', opacity: 1 }, { transform: 'translateY(-.62em)', opacity: 0 }], { duration: 260, easing: EASE.exit, fill: 'forwards' })).then(() => old.remove());
      }
    }
  };
  function countdown(prev, viewer, same) {
    const el = viewer.querySelector('[data-live="countdown"]');
    if (!el) return;
    const text = el.textContent;
    if (!same) {
      M.rollText(el, text, { enter: true });
      const hz = viewer.querySelector('.hero-horizon');
      anim(hz, [{ transform: 'translateY(36%)', opacity: 0 }, { transform: 'none' }], { spring: 'dawn', motionOnly: true });
      return;
    }
    if (prev.countdown && prev.countdown !== text) { el.dataset.rollText = prev.countdown; M.rollText(el, text); }
    else el.dataset.rollText = text;
  }
  function editTime(prev, viewer) {
    ['e-h', 'e-m'].forEach((k) => {
      const el = viewer.querySelector('[data-k="' + k + '"]');
      if (!el || prev.times[k] == null) return;
      const nv = +el.value, ov = prev.times[k];
      if (nv === ov) return;
      const range = k === 'e-h' ? 24 : 60;
      const up = (nv - ov + range) % range <= range / 2;
      anim(el, [{ transform: 'translateY(' + (up ? 36 : -36) + '%)', opacity: 0 }, { transform: 'none', opacity: 1 }], { spring: 'roll' });
    });
    const nx = viewer.querySelector('.e-next');
    if (nx && prev.eNext != null && nx.textContent !== prev.eNext) anim(nx, [{ opacity: 0.2 }, { opacity: 1 }], { duration: 240, easing: EASE.enter });
  }

  /* ═════ 7. 울림 등장: 별 하늘 → 지평선 해돋이 ═════ */
  function sunUp(sun, delay) {
    anim(sun, [{ translate: '0 56px', scale: '.86', opacity: 0 }, { translate: '0 0', scale: '1', opacity: 1 }], { spring: 'dawn', delay: delay || 0 });
  }
  function ringIn(viewer) {
    const ring = viewer.querySelector('.phone-screen > .scroll .ring');
    if (!ring) return;
    if (M.reduced()) { anim(ring, [{ opacity: 0 }, { opacity: 1 }], { duration: 160 }); return; }
    const q = (s) => ring.querySelector(s);
    anim(q('.ring-night'), [{ opacity: 1 }, { opacity: 0 }], { duration: 1500, easing: 'cubic-bezier(.35,0,.25,1)' });
    sunUp(q('.horizon-sun'), 120);
    anim(q('.ring-top'), [{ opacity: 0, transform: 'translateY(-10px)' }, { opacity: 1, transform: 'none' }], { spring: 'morph', delay: 160 });
    Array.from(q('.ring-clock').children).forEach((el, i) => anim(el, [{ opacity: 0, transform: 'translateY(18px)' }, { opacity: 1, transform: 'none' }], { spring: 'morph', delay: 240 + i * 70 }));
    /* 버튼은 처음부터 보이고 누를 수 있다(흐리게 시작, 지연 최소) */
    Array.from(ring.querySelectorAll('.ring-actions > :not(.horizon-sun)')).forEach((el, i) => anim(el, [{ opacity: 0.4, transform: 'translateY(22px)' }, { opacity: 1, transform: 'none' }], { spring: 'morph', delay: 60 + i * 50 }));
  }

  /* ═════ 8. 해제·스누즈 결과 ═════ */
  /* 해제: 해가 솟고 하늘이 아침빛으로 밝아진 뒤 걷히며, 빛 한 점이 ‘기록’ 탭으로 들어간다.
     스누즈·자동 종료: 해가 다시 지평선 아래로 지고 하늘이 어두워진 뒤, 오늘의 스누즈 띠가 내려온다. */
  function ringOut(prev, viewer) {
    const screen = viewer.querySelector('.phone-screen');
    const kind = M.ringExit || 'leave'; // leave = 뷰어에서 다른 화면으로 이동(응답 아님): 짧은 페이드만
    M.ringExit = null;
    if (!screen) return;
    const ring = prev.ring;
    strip(ring);
    const wrap = h('div', { class: 'fx-ring' });
    wrap.appendChild(ring);
    const release = keep(wrap, '.phone-screen');
    screen.appendChild(wrap);
    if (M.reduced() || kind === 'leave') {
      ringGhostUntil = performance.now() + 160;
      done(anim(wrap, [{ opacity: 1 }, { opacity: 0 }], { duration: 160, fill: 'forwards' })).then(release);
      return;
    }
    const q = (s) => ring.querySelector(s);
    const content = [q('.ring-top'), q('.ring-clock')].concat(Array.from(ring.querySelectorAll('.ring-actions > :not(.horizon-sun)'))).filter(Boolean);
    const sun = q('.horizon-sun'), stars = q('.stars');
    let last;
    if (kind === 'dismiss' || kind === 'test') {
      const dawn = h('div', { class: 'fx-dawn' });
      wrap.appendChild(dawn);
      content.forEach((el) => anim(el, [{ opacity: 1, transform: 'none' }, { opacity: 0, transform: 'translateY(-14px)' }], { duration: 300, easing: EASE.exit, fill: 'forwards' }));
      /* 지평선 해(아래가 잘린 반원 빛)는 그 자리에서 사그라들고, 가장자리가 없는 둥근 해가 대신 솟아 하늘을 채운다. */
      const actions = q('.ring-actions');
      const disc = h('div', { class: 'fx-sun' });
      if (actions) { disc.style.top = (actions.offsetTop - 24) + 'px'; ring.insertBefore(disc, actions); } /* 땅(.ring-actions) 뒤에서 솟는다 */
      anim(sun, [{ opacity: 1 }, { opacity: 0 }], { duration: 360, fill: 'forwards' });
      anim(disc, [
        { transform: 'translate(-50%, -50%) scale(.55)', opacity: 0.6 },
        { transform: 'translate(-50%, calc(-50% - 120px)) scale(1.4)', opacity: 1, offset: 0.45 },
        { transform: 'translate(-50%, calc(-50% - 230px)) scale(3)', opacity: 1 }
      ], { duration: 1000, easing: 'cubic-bezier(.25,.6,.3,1)', fill: 'forwards' });
      anim(stars, [{ opacity: 0.85 }, { opacity: 0 }], { duration: 520, fill: 'forwards' });
      anim(dawn, [{ opacity: 0 }, { opacity: 0.94 }], { duration: 520, delay: 160, easing: 'cubic-bezier(.3,0,.3,1)', fill: 'both' });
      last = anim(wrap, [{ opacity: 1 }, { opacity: 0 }], { duration: 440, delay: 660, easing: 'cubic-bezier(.4,0,.6,1)', fill: 'both' });
      ringGhostUntil = performance.now() + 760;
      if (kind === 'dismiss') toHistory(viewer, 780);
    } else {
      const night = h('div', { class: 'fx-night' });
      ring.insertBefore(night, stars || ring.firstChild);
      content.forEach((el) => anim(el, [{ opacity: 1, transform: 'none' }, { opacity: 0, transform: 'translateY(16px)' }], { duration: 360, easing: EASE.exit, fill: 'forwards' }));
      anim(sun, [{ translate: '0 0', scale: '1', opacity: 1 }, { translate: '0 64px', scale: '.9', opacity: 0.1 }], { duration: 780, easing: EASE.sink, fill: 'forwards' });
      anim(night, [{ opacity: 0 }, { opacity: 0.82 }], { duration: 720, easing: EASE.set, fill: 'forwards' });
      last = anim(wrap, [{ opacity: 1 }, { opacity: 0 }], { duration: 340, delay: 700, easing: EASE.set, fill: 'both' });
      ringGhostUntil = performance.now() + 760;
      if (kind === 'snooze') {
        const strip = viewer.querySelector('.snooze-strip');
        anim(strip, [{ opacity: 0, transform: 'translateY(-14px)' }, { opacity: 1, transform: 'none' }], { spring: 'sheet', delay: 720 });
        anim(strip && strip.querySelector('.ic'), [{ transform: 'rotate(-14deg)' }, { transform: 'rotate(8deg)', offset: 0.5 }, { transform: 'none' }], { duration: 700, delay: 760, easing: 'ease-in-out', motionOnly: true });
      }
    }
    done(last).then(release);
  }
  /* 해제 기록이 ‘기록’ 탭으로 들어가는 빛 한 점(탭이 없으면 기록 화면의 새 줄을 밝힌다) */
  function toHistory(viewer, delay) {
    const screen = viewer.querySelector('.phone-screen');
    const tab = screen && screen.querySelector(':scope > .tabbar [data-k="tab-history"] .tab-ic');
    const row = screen && screen.querySelector('.scr-history .h-row, .h-row');
    if (screen && screen.classList.contains('scr-history') && row) {
      anim(row, [{ backgroundColor: 'rgba(255, 211, 154, .26)' }, { backgroundColor: 'rgba(255, 211, 154, 0)' }], { duration: 1400, delay, easing: 'ease-out' });
    }
    if (!tab) return;
    const sr = screen.getBoundingClientRect(), tr = tab.getBoundingClientRect();
    const x0 = sr.width / 2, y0 = sr.height * 0.58;
    const x1 = tr.left - sr.left + tr.width / 2, y1 = tr.top - sr.top + tr.height / 2;
    const cx = (x0 + x1) / 2 + 70, cy = Math.min(y0, y1) - 150;
    const frames = [];
    for (let i = 0; i <= 10; i++) {
      const t = i / 10, u = 1 - t;
      const x = u * u * x0 + 2 * u * t * cx + t * t * x1, y = u * u * y0 + 2 * u * t * cy + t * t * y1;
      const s = i === 0 ? 0.4 : i === 10 ? 0.55 : 1.15 - t * 0.4;
      frames.push({ transform: 'translate(' + x.toFixed(1) + 'px, ' + y.toFixed(1) + 'px) scale(' + s.toFixed(2) + ')', opacity: i === 0 ? 0 : 1, offset: t });
    }
    const dot = h('div', { class: 'fx-ember' });
    const release = keep(dot, '.phone-screen');
    screen.appendChild(dot);
    const a = anim(dot, frames, { duration: 820, delay, easing: 'cubic-bezier(.45,0,.25,1)', fill: 'both', motionOnly: true });
    if (!a) { release(); return; }
    done(a).then(() => {
      release();
      const t = document.querySelector('.phone-screen > .tabbar [data-k="tab-history"] .tab-ic');
      anim(t, [{ transform: 'none' }, { transform: 'scale(1.18)', offset: 0.35 }, { transform: 'none' }], { duration: 520, easing: 'cubic-bezier(.3,.7,.4,1)', motionOnly: true });
      anim(t, [{ backgroundColor: 'rgba(255, 211, 154, .38)' }, { backgroundColor: 'rgba(255, 211, 154, 0)' }], { duration: 900, easing: 'ease-out' });
    });
  }

  /* ── 토스트: 아래에서 떠오르고, 사라질 땐 가라앉는다 ── */
  M.toastIn = function (el) { return anim(el, [{ opacity: 0, transform: 'translateY(14px) scale(.98)' }, { opacity: 1, transform: 'none' }], { spring: 'sheet' }); };
  M.toastOut = function (el) { return done(anim(el, [{ opacity: 1, transform: 'none' }, { opacity: 0, transform: 'translateY(8px)' }], { duration: 180, easing: EASE.exit, fill: 'forwards' })); };
})();
