/* 알람 앱 최종 시안 — 모션 엔진(외부 라이브러리 없음). 시안 A 모션판을 이어받고 Android 동작을 더했다.
   - 스프링(response 초 · 감쇠비)을 감쇠 진동 해석해로 표본화해 CSS linear() 이징으로 바꾼다(미지원이면 cubic-bezier 근사).
   - 화면 전환은 View Transitions API(이전 화면 퇴장·공유 요소만), 새 화면 등장은 실제 DOM에서 WAAPI.
   - 하늘은 등록 색 속성(@property)을 WAAPI로 시계 방향 경로(밤→새벽→아침→황혼)를 따라 보간.
   - 추가: 누름 리플(M3 상태 층), 예측형 뒤로(화면 축소·이전 화면 미리보기), 시트 끌어 닫기, 기기 적용 상태 아이콘, 저장 결과 체크, 대화상자.
   - 모션 줄이기(prefers-reduced-motion 또는 뷰어 토글): 이동·튐·반복을 끄고 짧은 페이드만.
   값은 README “모션 스펙” 표와 같다. */
(function () {
  'use strict';
  const LA = window.LA;
  const html = document.documentElement;
  const mq = window.matchMedia('(prefers-reduced-motion: reduce)');
  const hasLinear = window.CSS && CSS.supports('transition-timing-function', 'linear(0, 1)');
  const hasVT = typeof document.startViewTransition === 'function';
  let simReduce = false;
  let speed = 1; // 뷰어 ‘재생 속도’(검토용). 0.25면 4배 느리게
  const reduced = () => mq.matches || simReduce;
  const MO = (LA.motion = {});
  MO.reduced = reduced;

  /* ---------- 스프링 → linear() ---------- */
  function spring(response, damping) {
    const w0 = (2 * Math.PI) / response;
    const z = Math.min(damping, 1);
    const f = (t) => {
      if (z < 1) {
        const wd = w0 * Math.sqrt(1 - z * z);
        return 1 - Math.exp(-z * w0 * t) * (Math.cos(wd * t) + ((z * w0) / wd) * Math.sin(wd * t));
      }
      return 1 - Math.exp(-w0 * t) * (1 + w0 * t);
    };
    const dt = 1 / 240;
    let dur = 2.5, calm = 0;
    for (let t = 0; t < 2.5; t += dt) {
      if (Math.abs(1 - f(t)) < 0.002) { if (++calm > 24) { dur = t - 24 * dt; break; } } else calm = 0;
    }
    const n = Math.max(24, Math.round(dur * 60));
    const pts = [];
    for (let i = 0; i <= n; i++) pts.push(i === n ? 1 : +f((dur * i) / n).toFixed(4));
    const over = z < 1 ? Math.exp((-z * Math.PI) / Math.sqrt(1 - z * z)) : 0;
    return {
      easing: hasLinear ? 'linear(' + pts.join(', ') + ')' : (z < 0.9 ? 'cubic-bezier(.3,1.3,.5,1)' : 'cubic-bezier(.2,.9,.3,1)'),
      duration: Math.round(dur * 1000), response, damping, overshoot: over
    };
  }
  /* 이름 붙은 스프링: [response(초), 감쇠비]. 새벽 하늘의 차분함을 위해 대부분 0.8 이상(튕김 2% 이하) */
  const SPRINGS = {
    nav: [0.46, 1], sheet: [0.52, 0.82], morph: [0.42, 0.9], shared: [0.42, 0.9], tab: [0.4, 0.78],
    seg: [0.34, 0.86], knob: [0.3, 0.68], rise: [0.5, 0.86], pop: [0.36, 0.64], press: [0.28, 0.6],
    back: [0.32, 0.9],    // 예측형 뒤로 취소 복귀
    status: [0.38, 0.62]  // 적용 상태 아이콘 맥동·결과 체크
  };
  const S = {};
  Object.keys(SPRINGS).forEach((k) => { S[k] = spring(SPRINGS[k][0], SPRINGS[k][1]); });
  MO.S = S;

  function install() {
    const st = html.style;
    st.setProperty('--spd', String(speed));
    Object.keys(S).forEach((k) => {
      st.setProperty('--ease-' + k, S[k].easing);
      st.setProperty('--dur-' + k, Math.round(S[k].duration / speed) + 'ms');
    });
    html.dataset.reduce = reduced() ? '1' : '0';
  }
  MO.setReduce = function (v) { simReduce = !!v; install(); };
  MO.setSpeed = function (k) { speed = k > 0 ? k : 1; install(); };
  MO.speed = () => speed;
  if (mq.addEventListener) mq.addEventListener('change', install);
  install();

  function anim(el, frames, o) {
    if (!el || !el.animate) return null;
    const opt = Object.assign({}, o);
    if (opt.spring) { const sp = S[opt.spring]; opt.easing = sp.easing; if (opt.duration == null) opt.duration = sp.duration; delete opt.spring; }
    opt.duration = (opt.duration == null ? 300 : opt.duration) / speed;
    if (opt.delay) opt.delay = opt.delay / speed;
    try { return el.animate(frames, opt); } catch (e) { return null; }
  }
  MO.anim = anim;
  function fadeIn(el, ms, delay) { return anim(el, [{ opacity: 0 }, { opacity: 1 }], { duration: ms || 160, delay: delay || 0, easing: 'linear', fill: 'backwards' }); }
  const done = (a, fn) => { if (a) a.finished.then(fn, fn); else fn(); };
  MO.done = done;

  /* ---------- 하늘: 시계 방향 경로 보간 ---------- */
  const SKY = ['--s1', '--s2', '--s3', '--s4', '--glow', '--stars'];
  const INK = ['--ink', '--ink-2', '--ink-3', '--glass', '--line'];
  const ALL = SKY.concat(INK);
  const ORDER = ['night', 'dawn', 'day', 'dusk'];
  const tokCache = {};
  /* 토큰은 CSS에서 읽는다(값의 원본은 css/tokens.css 하나). 테마(‘항상 어둡게’)·블러 없음에 따라 값이 달라 키에 포함 */
  function tokens(phase) {
    phase = LA.skyOf(phase);
    const theme = LA.themeOf(phase), nb = html.dataset.noblur === '1' ? 'nb' : 'b';
    const key = phase + ':' + theme + ':' + nb;
    if (tokCache[key]) return tokCache[key];
    const p = document.createElement('div');
    p.className = 'skyhost';
    p.dataset.sky = phase;
    p.dataset.theme = theme;
    p.style.cssText = 'position:absolute;left:-9999px;width:1px;height:1px;visibility:hidden';
    document.body.append(p);
    const cs = getComputedStyle(p);
    const tk = {};
    ALL.forEach((k) => { tk[k] = cs.getPropertyValue(k).trim(); });
    p.remove();
    return (tokCache[key] = tk);
  }
  function current(el) { const cs = getComputedStyle(el); const tk = {}; ALL.forEach((k) => { tk[k] = cs.getPropertyValue(k).trim(); }); return tk; }
  function parseC(str) { const m = String(str).match(/-?[\d.]+/g) || [0, 0, 0]; return [+m[0] || 0, +m[1] || 0, +m[2] || 0, m[3] == null ? 1 : +m[3]]; }
  function mixC(a, b, k) {
    const x = parseC(a), y = parseC(b);
    const r = x.map((v, i) => v + (y[i] - v) * k);
    return 'rgba(' + r.slice(0, 3).map((v) => Math.round(v)).join(', ') + ', ' + r[3].toFixed(3) + ')';
  }
  function mixTok(a, b, k, keys) {
    const o = Object.assign({}, a);
    keys.forEach((key) => { o[key] = key === '--stars' ? String(+a[key] + (+b[key] - +a[key]) * k) : mixC(a[key], b[key], k); });
    return o;
  }
  const pick = (tk, keys) => { const o = {}; keys.forEach((k) => { o[k] = tk[k]; }); return o; };
  const DEEP = { '--s1': 'rgb(2, 3, 12)', '--s2': 'rgb(5, 8, 26)', '--s3': 'rgb(10, 13, 42)', '--s4': 'rgb(18, 20, 56)', '--glow': 'rgba(120, 110, 220, 0.04)', '--stars': '1' };

  function pathOf(from, to, dir) {
    const i = ORDER.indexOf(from), j = ORDER.indexOf(to);
    if (i < 0 || j < 0 || i === j) return [from, to];
    const f = (j - i + 4) % 4, b = 4 - f;
    const step = dir > 0 ? 1 : dir < 0 ? -1 : (f <= b ? 1 : -1);
    const out = [from];
    let k = i;
    while (k !== j) { k = (k + step + 4) % 4; out.push(ORDER[k]); }
    return out;
  }
  MO.pathOf = pathOf;
  const skyRun = new WeakMap();
  MO.sky = function (el, from, to, hint) {
    if (!el || !from || !to) return null;
    from = LA.skyOf(from); to = LA.skyOf(to);
    hint = hint || {};
    const prev = skyRun.get(el);
    const live = prev && prev.playState === 'running';
    if (from === to && !hint.kind && !live && !hint.force) return null;
    const start = live ? current(el) : (hint.fromTok || tokens(from));
    if (prev) prev.cancel();
    const end = tokens(to);
    let frames, dur, easing = 'cubic-bezier(.45,.05,.25,1)';
    if (reduced()) { frames = [start, end]; dur = 200; easing = 'linear'; }
    else if (hint.kind === 'dismiss') {
      const peak = Object.assign(mixTok(start, tokens('day'), 0.78, SKY), pick(end, INK));
      frames = [Object.assign({}, start, { easing: 'cubic-bezier(.2,.7,.25,1)' }), Object.assign({ offset: 0.34, easing: 'cubic-bezier(.5,0,.25,1)' }, peak), end];
      dur = 1800; easing = 'linear';
    } else if (hint.kind === 'snooze') {
      const peak = Object.assign(mixTok(start, DEEP, 0.5, SKY), pick(end, INK));
      frames = [Object.assign({}, start, { easing: 'cubic-bezier(.3,0,.2,1)' }), Object.assign({ offset: 0.3, easing: 'cubic-bezier(.45,0,.2,1)' }, peak), end];
      dur = 1500; easing = 'linear';
    } else if (from === to) {
      frames = [start, end]; dur = 420;
    } else {
      const path = pathOf(from, to, hint.dir);
      frames = path.map((p) => tokens(p));
      frames[0] = start;
      dur = Math.min(2000, 1100 + 450 * (path.length - 2));
    }
    const a = anim(el, frames, { duration: dur, easing });
    if (a) { skyRun.set(el, a); done(a, () => { if (skyRun.get(el) === a) skyRun.delete(el); }); }
    return a;
  };
  MO.skyTokens = tokens;
  MO.clearTokens = function () { Object.keys(tokCache).forEach((k) => delete tokCache[k]); };

  MO.glow = function (skyEl, kind) {
    if (!skyEl || reduced()) return null;
    const o = { pseudoElement: '::after' };
    if (kind === 'rise') return anim(skyEl, [{ opacity: 0, transform: 'translateY(18%)' }, { opacity: 1, transform: 'none' }], Object.assign(o, { duration: 1700, easing: 'cubic-bezier(.16,1,.3,1)' }));
    if (kind === 'bright') return anim(skyEl, [{ transform: 'none' }, { transform: 'translateY(-10%) scale(1.3)', offset: 0.34 }, { transform: 'none' }], Object.assign(o, { duration: 1800, easing: 'ease-in-out' }));
    if (kind === 'sink') return anim(skyEl, [{ transform: 'none', opacity: 1 }, { transform: 'translateY(24%)', opacity: 0.35, offset: 0.32 }, { transform: 'none', opacity: 1 }], Object.assign(o, { duration: 1500, easing: 'ease-in-out' }));
    return null;
  };

  /* ---------- 화면 전환(View Transitions) ---------- */
  MO.canVT = () => hasVT && !reduced();
  const named = new Set();
  function nameEl(el, name) { el.style.viewTransitionName = name; named.add(el); }
  function clearNames() { named.forEach((el) => { el.style.viewTransitionName = ''; }); named.clear(); }
  function shareSel(sh) { return '[data-vt-' + sh.type + '="' + sh.id + '"]'; }
  function inView(el, box) {
    const r = el.getBoundingClientRect(), b = box.getBoundingClientRect();
    return r.width > 0 && r.height > 0 && r.bottom > b.top + 24 && r.top < b.bottom - 24 && r.right > b.left && r.left < b.right;
  }
  let vt = null;
  MO.transition = function (nav, scope, update) {
    if (vt) { try { vt.skipTransition(); } catch (e) { /* noop */ } }
    clearNames();
    html.dataset.vt = nav.kind;
    html.style.setProperty('--vt-dir', String(nav.dir || 1));
    if (nav.fx) html.dataset.vtFx = nav.fx.type; else delete html.dataset.vtFx;
    let shared = false;
    if (nav.share) {
      const el = scope.querySelector(shareSel(nav.share));
      if (el && inView(el, scope)) { nameEl(el, 'vt-' + nav.share.type); shared = true; }
    }
    let tr;
    try {
      tr = document.startViewTransition(() => {
        update();
        if (shared) {
          const el = scope.querySelector(shareSel(nav.share));
          if (el && inView(el, scope)) nameEl(el, 'vt-' + nav.share.type);
        }
      });
    } catch (e) { delete html.dataset.vt; update(); return null; }
    vt = tr;
    const fin = () => { if (vt === tr) { vt = null; delete html.dataset.vt; delete html.dataset.vtFx; clearNames(); } };
    tr.finished.then(fin, fin);
    tr.ready.catch(() => { /* 건너뜀은 정상 */ });
    return tr;
  };
  MO.enter = function (scr, nav) {
    if (!scr) return;
    if (reduced()) { fadeIn(scr, 160); return; }
    const k = nav.kind;
    const move = (from, delay) => anim(scr, [{ opacity: 0, transform: from }, { opacity: 1, transform: 'none' }], { spring: 'nav', delay, fill: 'backwards' });
    if (k === 'tab') move('translateX(' + (nav.dir || 1) * 24 + 'px)', 60);
    else if (k === 'pop') move('translateY(-12px)', 60);
    else if (k === 'back') fadeIn(scr, 120); // 예측형 뒤로를 끝까지 당긴 경우: 이전 화면은 이미 미리 보였으므로 짧게
    else if (k === 'ring-in') fadeIn(scr, 220);
    else if (k === 'load') fadeIn(scr, 260);
    else if (k === 'ring-out') fadeIn(scr, 380, 260);
    else move('translateY(28px)', 70);
  };

  /* ---------- 시트 ---------- */
  MO.sheetIn = function (sheet, scrim, prev) {
    if (reduced()) { fadeIn(sheet, 160); if (!prev) fadeIn(scrim, 160); return; }
    if (!prev) {
      anim(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 260, easing: 'linear' });
      anim(sheet, [{ transform: 'translateY(calc(100% + 16px))' }, { transform: 'none' }], { spring: 'sheet' });
      return;
    }
    const dh = sheet.offsetHeight - prev.h;
    if (dh > 1) anim(sheet, [{ transform: 'translateY(' + dh + 'px)' }, { transform: 'none' }], { spring: 'morph' });
    else anim(sheet, [{ transform: 'translateY(' + Math.max(-14, dh / 4) + 'px)' }, { transform: 'none' }], { spring: 'morph' });
    Array.from(sheet.children).forEach((c, i) => anim(c, [{ opacity: 0 }, { opacity: 1 }], { duration: 220, delay: 60 + i * 18, easing: 'linear', fill: 'backwards' }));
  };
  function strip(node) {
    node.inert = true;
    node.setAttribute('aria-hidden', 'true');
    [node].concat(Array.from(node.querySelectorAll('[id], [data-k], [aria-labelledby]'))).forEach((e) => {
      e.removeAttribute('id'); e.removeAttribute('data-k'); e.removeAttribute('aria-labelledby');
    });
  }
  let dragFrom = null; // 끌어 닫은 시트·예측형 뒤로로 닫은 시트의 현재 transform
  MO.sheetOut = function (sheet, scrim, host, swap) {
    strip(sheet);
    host.append(sheet);
    if (scrim) { strip(scrim); host.prepend(scrim); }
    const rm = () => { sheet.remove(); if (scrim) scrim.remove(); };
    const from = dragFrom || 'none';
    dragFrom = null;
    if (reduced() || swap) {
      const a = anim(sheet, [{ opacity: 1, transform: from }, { opacity: 0, transform: from }], { duration: swap ? 180 : 140, easing: 'linear', fill: 'forwards' });
      if (scrim) anim(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 140, easing: 'linear', fill: 'forwards' });
      done(a, rm);
      return;
    }
    const a = anim(sheet, [{ transform: from }, { transform: 'translateY(calc(100% + 16px))' }], { duration: 280, easing: 'cubic-bezier(.4,0,1,1)', fill: 'forwards' });
    if (scrim) anim(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 260, easing: 'linear', fill: 'forwards' });
    done(a, rm);
  };
  /* 하단 시트 끌기 손잡이: 아래로 끌어 닫기(거리 96px 또는 빠른 튕김), 놓으면 스프링 복귀. 누르면(탭) 닫기 — M3 drag handle */
  MO.sheetDrag = function (handle, sheet) {
    let y0 = null, last = [], moved = false;
    handle.addEventListener('pointerdown', (e) => {
      y0 = e.clientY; last = [{ t: e.timeStamp, y: 0 }]; moved = false;
      handle.setPointerCapture(e.pointerId);
    });
    handle.addEventListener('pointermove', (e) => {
      if (y0 == null) return;
      const k = sheet.offsetHeight / sheet.getBoundingClientRect().height || 1;
      const dy = Math.max(0, (e.clientY - y0) * k);
      if (dy > 4) moved = true;
      last.push({ t: e.timeStamp, y: dy }); if (last.length > 6) last.shift();
      sheet.style.transform = 'translateY(' + dy + 'px)';
    });
    const end = (e) => {
      if (y0 == null) return;
      const k = sheet.offsetHeight / sheet.getBoundingClientRect().height || 1;
      const dy = Math.max(0, (e.clientY - y0) * k);
      y0 = null;
      const a0 = last[0], a1 = last[last.length - 1];
      const v = a1 && a0 && a1.t > a0.t ? (a1.y - a0.y) / (a1.t - a0.t) : 0;
      if (!moved) { sheet.style.transform = ''; return; } // 탭은 click이 닫는다
      handle.addEventListener('click', (ev) => { ev.stopImmediatePropagation(); ev.preventDefault(); }, { capture: true, once: true });
      if (dy > 96 || v > 0.6) { dragFrom = 'translateY(' + dy + 'px)'; sheet.style.transform = ''; LA.mobile.closeSheet(); return; }
      sheet.style.transform = '';
      anim(sheet, [{ transform: 'translateY(' + dy + 'px)' }, { transform: 'none' }], { spring: 'back' });
    };
    handle.addEventListener('pointerup', end);
    handle.addEventListener('pointercancel', end);
  };

  /* M3 대화상자: 살짝 커지며 나타남 / 짧게 사라짐 */
  MO.dialogIn = function (dlg, scrim) {
    if (reduced()) { fadeIn(dlg, 140); fadeIn(scrim, 140); return; }
    anim(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 200, easing: 'linear' });
    anim(dlg, [{ opacity: 0, transform: 'scale(.92)' }, { opacity: 1, transform: 'none' }], { duration: 260, easing: 'cubic-bezier(.05,.7,.1,1)' });
  };
  MO.dialogOut = function (dlg, scrim, host) {
    strip(dlg); host.append(dlg);
    if (scrim) { strip(scrim); host.prepend(scrim); }
    const a = anim(dlg, [{ opacity: 1 }, { opacity: 0, transform: reduced() ? 'none' : 'scale(.96)' }], { duration: 150, easing: 'cubic-bezier(.3,0,.8,.15)', fill: 'forwards' });
    if (scrim) anim(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 150, easing: 'linear', fill: 'forwards' });
    done(a, () => { dlg.remove(); if (scrim) scrim.remove(); });
  };

  /* ---------- 누름 리플(M3 상태 층): 누른 점에서 번짐, 떼면 사라짐. 줄이면 상태 층 색만 ---------- */
  MO.ripple = function (el, e) {
    const r = el.getBoundingClientRect();
    if (!r.width) return;
    const k = el.offsetWidth / r.width;
    const x = (e.clientX - r.left) * k, y = (e.clientY - r.top) * k;
    const w = el.offsetWidth, hgt = el.offsetHeight;
    const size = 2 * Math.hypot(Math.max(x, w - x), Math.max(y, hgt - y));
    const sp = document.createElement('span');
    sp.className = 'rip';
    sp.setAttribute('aria-hidden', 'true');
    Object.assign(sp.style, { left: x - size / 2 + 'px', top: y - size / 2 + 'px', width: size + 'px', height: size + 'px' });
    el.append(sp);
    const grow = reduced() ? anim(sp, [{ opacity: 0 }, { opacity: 1 }], { duration: 90, easing: 'linear', fill: 'forwards' })
      : anim(sp, [{ transform: 'scale(.08)', opacity: 0.6 }, { transform: 'scale(1)', opacity: 1 }], { duration: 420, easing: 'cubic-bezier(.2,0,0,1)', fill: 'forwards' });
    let gone = false;
    const out = () => {
      if (gone) return; gone = true;
      const f = () => { const a = anim(sp, [{ opacity: 1 }, { opacity: 0 }], { duration: reduced() ? 120 : 260, easing: 'linear', fill: 'forwards' }); done(a, () => sp.remove()); };
      if (grow && !reduced() && grow.playState === 'running') setTimeout(f, Math.max(0, 140 / speed - (grow.currentTime || 0))); else f();
    };
    ['pointerup', 'pointercancel', 'pointerleave'].forEach((ev) => el.addEventListener(ev, out, { once: true }));
    setTimeout(out, 1600);
  };

  /* ---------- 예측형 뒤로(Android 13+): 가장자리에서 끌면 지금 화면이 줄어들며 이전 화면이 뒤에서 보임 ----------
     ctx: {kind: 'screen'|'sheet'|'dialog'|'home'|'blocked', cur, under, sheet, arrow} */
  MO.backMove = function (ctx, p, edge) {
    const q = Math.max(0, Math.min(1, p));
    const dir = edge === 'left' ? 1 : -1;
    if (ctx.arrow) { ctx.arrow.style.opacity = String(Math.min(1, q * 3)); ctx.arrow.style.setProperty('--p', String(q)); }
    if (reduced()) { // 이동 없이 이전 화면이 비쳐 보이기만
      if (ctx.kind === 'screen' && ctx.under) ctx.cur.style.opacity = String(1 - q * 0.5);
      return;
    }
    if (ctx.kind === 'screen' || ctx.kind === 'home') {
      const sc = 1 - (ctx.kind === 'home' ? 0.14 : 0.1) * q;
      ctx.cur.style.transform = 'translateX(' + dir * q * 20 + 'px) scale(' + sc + ')';
      ctx.cur.style.borderRadius = Math.round(q * 36) + 'px';
      if (ctx.under) { ctx.under.style.opacity = String(0.35 + 0.65 * q); ctx.under.style.transform = 'scale(' + (0.96 + 0.04 * q) + ')'; }
    } else if (ctx.kind === 'sheet' || ctx.kind === 'dialog') {
      const el = ctx.sheet;
      if (el) el.style.transform = (ctx.kind === 'sheet' ? 'translateY(' + q * 28 + 'px) ' : '') + 'scale(' + (1 - 0.06 * q) + ')';
    } else if (ctx.kind === 'blocked') {
      ctx.cur.style.transform = 'translateX(' + dir * Math.min(10, q * 30) + 'px)';
    }
  };
  MO.backEnd = function (ctx, commit) {
    const clear = (el) => { if (el) { el.style.transform = ''; el.style.opacity = ''; el.style.borderRadius = ''; } };
    if (ctx.arrow) anim(ctx.arrow, [{ opacity: getComputedStyle(ctx.arrow).opacity }, { opacity: 0 }], { duration: 120, easing: 'linear', fill: 'forwards' });
    if (!commit || ctx.kind === 'blocked') {
      const els = [ctx.cur, ctx.sheet].filter(Boolean);
      els.forEach((el) => {
        const from = el.style.transform || 'none';
        clear(el);
        if (!reduced() && from !== 'none') anim(el, [{ transform: from }, { transform: 'none' }], { spring: 'back' });
      });
      if (ctx.under) { const u = ctx.under; const a = anim(u, [{ opacity: u.style.opacity || 0 }, { opacity: 0 }], { duration: 160, easing: 'linear', fill: 'forwards' }); done(a, () => { if (a) a.cancel(); u.replaceChildren(); u.style.opacity = ''; u.style.transform = ''; }); }
      return Promise.resolve();
    }
    if (ctx.kind === 'sheet' || ctx.kind === 'dialog') { if (ctx.sheet) { dragFrom = ctx.sheet.style.transform || null; clear(ctx.sheet); } return Promise.resolve(); }
    if (ctx.kind === 'home') {
      const from = ctx.cur.style.transform;
      const a = reduced() ? anim(ctx.cur, [{ opacity: 1 }, { opacity: 0 }], { duration: 160, easing: 'linear', fill: 'forwards' })
        : anim(ctx.cur, [{ transform: from, opacity: 1, borderRadius: '36px' }, { transform: 'scale(.62) translateY(30%)', opacity: 0, borderRadius: '48px' }], { duration: 320, easing: 'cubic-bezier(.3,0,.8,.15)', fill: 'forwards' });
      return new Promise((res) => done(a, () => { if (a) a.cancel(); clear(ctx.cur); fadeIn(ctx.cur, 260); res(); }));
    }
    // 화면: 지금 화면을 마저 줄여 지우고 이전 화면이 제자리로
    const from = ctx.cur.style.transform;
    const a = reduced() ? anim(ctx.cur, [{ opacity: ctx.cur.style.opacity || 1 }, { opacity: 0 }], { duration: 100, easing: 'linear', fill: 'forwards' })
      : anim(ctx.cur, [{ transform: from, opacity: 1 }, { transform: from.replace(/scale\([^)]*\)/, 'scale(.86)'), opacity: 0 }], { duration: 160, easing: 'cubic-bezier(.3,0,.8,.15)', fill: 'forwards' });
    if (ctx.under && !reduced()) anim(ctx.under, [{ transform: ctx.under.style.transform, opacity: ctx.under.style.opacity }, { transform: 'none', opacity: 1 }], { duration: 160, easing: 'cubic-bezier(.2,0,0,1)', fill: 'forwards' });
    return new Promise((res) => done(a, () => { if (a) a.cancel(); clear(ctx.cur); res(); }));
  };

  /* ---------- 선택 표시·적용 상태(그리기 전 상태를 찍어 두고 차이만큼 움직임) ---------- */
  MO.snapshot = function (scope) {
    if (!scope || reduced()) return null;
    const sw = new Map();
    scope.querySelectorAll('.sw[data-k]').forEach((el) => {
      const a = getComputedStyle(el, '::after'), b = getComputedStyle(el, '::before');
      const run = el.getAnimations({ subtree: true }).filter((x) => x.playState === 'running')
        .map((x) => ({ kf: x.effect.getKeyframes(), t: x.effect.getTiming(), pe: x.effect.pseudoElement, ct: x.currentTime }));
      sw.set(el.dataset.k, { on: el.getAttribute('aria-checked'), t: a.transform, kb: a.backgroundColor, tb: b.backgroundColor, bc: b.borderColor, run });
    });
    const seg = new Map();
    scope.querySelectorAll('.seg[data-seg]').forEach((el) => seg.set(el.dataset.seg, +el.dataset.i));
    const st = new Map();
    scope.querySelectorAll('svg.st[data-stk]').forEach((el) => st.set(el.dataset.stk, el.dataset.st));
    const tabs = scope.querySelector('.tabs');
    return { sw, seg, st, tab: tabs ? { i: +tabs.dataset.i, w: tabs.offsetWidth, fab: !!scope.querySelector('.fab') } : null };
  };
  const ST_P = { queued: 0, saved: 0.25, delivered: 0.5, applied: 1, failed: 0, off: 0 };
  MO.diff = function (scope, snap, nav) {
    if (!snap || !scope || reduced()) return;
    scope.querySelectorAll('.sw[data-k]').forEach((el) => {
      const o = snap.sw.get(el.dataset.k);
      if (!o) return;
      if (o.on === el.getAttribute('aria-checked')) {
        o.run.forEach((r) => { try { const n = el.animate(r.kf, Object.assign({}, r.t, { pseudoElement: r.pe })); n.currentTime = r.ct; } catch (e) { /* noop */ } });
        return;
      }
      anim(el, [{ offset: 0, transform: o.t }], { pseudoElement: '::after', spring: 'knob' });
      anim(el, [{ scale: '1 1' }, { scale: '1.22 .9', offset: 0.3 }, { scale: '1 1' }], { pseudoElement: '::after', duration: 300, easing: 'ease-out' });
      anim(el, [{ offset: 0, backgroundColor: o.kb }], { pseudoElement: '::after', duration: 200, easing: 'ease-out' });
      anim(el, [{ offset: 0, backgroundColor: o.tb, borderColor: o.bc }], { pseudoElement: '::before', duration: 240, easing: 'ease-out' });
    });
    scope.querySelectorAll('.seg[data-seg]').forEach((g) => {
      const i0 = snap.seg.get(g.dataset.seg), i1 = +g.dataset.i;
      if (i0 == null || i0 === i1 || i0 < 0 || i1 < 0) return;
      const th = g.querySelector('.seg-thumb');
      const dx = getComputedStyle(g).direction === 'rtl' ? -1 : 1;
      const T = (i) => 'translateX(calc(' + i * dx + ' * (100% + 4px)))';
      anim(th, [{ transform: T(i0) }, { transform: T(i1) }], { spring: 'seg' });
    });
    // 기기 적용 상태: 궤도가 이전 단계에서 새 단계로 차오르고, 적용됨이면 체크가 그려지며 한 번 맥동
    scope.querySelectorAll('svg.st[data-stk]').forEach((el) => {
      const was = snap.st.get(el.dataset.stk), now = el.dataset.st;
      if (!was || was === now) return;
      const arc = el.querySelector('.st-arc');
      if (arc) anim(arc, [{ strokeDasharray: Math.min(0.999, ST_P[was] || 0) + ' 1' }, { strokeDasharray: (ST_P[now] >= 1 ? 1 : ST_P[now]) + ' 1' }], { duration: 260, easing: 'cubic-bezier(.2,.8,.2,1)' });
      const sun = el.querySelector('.st-sun');
      if (sun) anim(sun, [{ opacity: 0 }, { opacity: 1 }], { duration: 200, delay: 180, easing: 'linear', fill: 'backwards' });
      const ck = el.querySelector('.st-check');
      if (ck) anim(ck, [{ strokeDasharray: '1 1', strokeDashoffset: 1 }, { strokeDasharray: '1 1', strokeDashoffset: 0 }], { duration: 300, delay: 160, easing: 'cubic-bezier(.3,0,.2,1)', fill: 'backwards' });
      if (now === 'applied' || now === 'failed') anim(el, [{ transform: 'scale(1)' }, { transform: 'scale(1.22)', offset: 0.4 }, { transform: 'scale(1)' }], { duration: 420, delay: now === 'applied' ? 240 : 0, easing: 'ease-out' });
    });
    const tabs = scope.querySelector('.tabs');
    const o = snap.tab;
    if (tabs && o) {
      const i1 = +tabs.dataset.i;
      const ind = tabs.querySelector('.tab-ind');
      if (o.i !== i1 && o.i >= 0 && i1 >= 0 && ind) {
        const dx = getComputedStyle(tabs).direction === 'rtl' ? -1 : 1;
        anim(ind, [{ transform: 'translateX(' + o.i * 100 * dx + '%)' }, { transform: 'translateX(' + i1 * 100 * dx + '%)' }], { spring: 'tab' });
        anim(ind, [{ scale: '1 1' }, { scale: '1.14 .9', offset: 0.35 }, { scale: '1 1' }], { duration: 440, easing: 'ease-out' });
      }
      const w = tabs.offsetWidth;
      if (o.w && Math.abs(o.w - w) > 1) anim(tabs, [{ flexBasis: o.w + 'px', flexGrow: 0 }, { flexBasis: w + 'px', flexGrow: 0 }], { spring: 'nav' });
      const fab = scope.querySelector('.fab');
      if (fab && !o.fab) anim(fab, [{ transform: 'scale(.4) rotate(-90deg)', opacity: 0 }, { transform: 'none', opacity: 1 }], { spring: 'pop', delay: 140, fill: 'backwards' });
    } else if (tabs && !o && nav && nav.kind !== 'load') {
      anim(tabs.closest('.tabbar'), [{ opacity: 0, transform: 'translateY(28px)' }, { opacity: 1, transform: 'none' }], { spring: 'nav', delay: 120, fill: 'backwards' });
    }
  };

  /* ---------- 목록 추가·삭제·재정렬(FLIP) ---------- */
  let listMem = null;
  const newIds = new Map();
  MO.list = function (scr, opts) {
    const cards = scr ? scr.querySelectorAll('.acard[data-id]') : [];
    const now = new Map();
    cards.forEach((c) => now.set(c.dataset.id, c.offsetTop));
    const tm = performance.now();
    if (listMem && !reduced()) {
      let k = 0;
      cards.forEach((c) => {
        const id = c.dataset.id;
        if (listMem.has(id)) {
          const dy = listMem.get(id) - now.get(id);
          if (Math.abs(dy) > 1) anim(c, [{ transform: 'translateY(' + dy + 'px)' }, { transform: 'none' }], { spring: 'morph' });
        } else {
          anim(c, [{ opacity: 0, transform: 'scale(.94)' }, { opacity: 1, transform: 'none' }], { spring: 'rise', delay: 140 + 40 * k++, fill: 'backwards' });
          if (opts && opts.glow) newIds.set(id, tm);
        }
      });
    }
    cards.forEach((c) => {
      const st = newIds.get(c.dataset.id);
      if (st == null) return;
      const age = (tm - st) * speed;
      if (age > 2000 || reduced()) { newIds.delete(c.dataset.id); return; }
      c.classList.add('is-new');
      c.style.setProperty('--new-delay', (-age / 1000) + 's');
    });
    listMem = now;
  };
  MO.markNew = function (id) { newIds.set(id, performance.now()); };

  /* ---------- 24시간 링 ---------- */
  /* 같은 화면을 다시 그려도(적용 상태 갱신 등) 진입 애니메이션은 경과 시간(실제 ms)부터 이어 간다 */
  const resume = (a, elapsed) => { if (a && elapsed > 0) { try { a.currentTime = elapsed; } catch (e) { /* noop */ } } return a; };
  MO.drawDials = function (scr, elapsed) {
    if (!scr || reduced()) return;
    scr.querySelectorAll('.dial svg').forEach((svg) => {
      const arc = svg.querySelector('.arc');
      const tgt = svg.querySelector('.target, .handle');
      if (arc && arc.getAttribute('d')) {
        arc.setAttribute('pathLength', '1');
        resume(anim(arc, [{ strokeDasharray: '1 1', strokeDashoffset: 1 }, { strokeDasharray: '1 1', strokeDashoffset: 0 }], { duration: 950, delay: 140, easing: 'cubic-bezier(.33,0,.15,1)', fill: 'backwards' }), elapsed);
      }
      if (tgt) resume(anim(tgt, [{ transform: 'scale(0)', opacity: 0 }, { transform: 'none', opacity: 1 }], { spring: 'pop', delay: arc && arc.getAttribute('d') ? 860 : 200, fill: 'backwards' }), elapsed);
    });
  };
  /* 저장 결과(“예약했어요”): 링이 그려진 뒤 가운데 체크가 톡 튀어나오고, 문장이 차례로 올라옴 */
  MO.resultIn = function (scr, elapsed) {
    if (!scr) return;
    if (reduced()) return;
    const mark = scr.querySelector('.res-mark');
    const ck = scr.querySelector('.res-check path');
    if (mark) resume(anim(mark, [{ transform: 'scale(.3)', opacity: 0 }, { transform: 'none', opacity: 1 }], { spring: 'status', delay: 700, fill: 'backwards' }), elapsed);
    if (ck) resume(anim(ck, [{ strokeDasharray: '1 1', strokeDashoffset: 1 }, { strokeDasharray: '1 1', strokeDashoffset: 0 }], { duration: 300, delay: 900, easing: 'cubic-bezier(.3,0,.2,1)', fill: 'backwards' }), elapsed);
    scr.querySelectorAll('.res-line').forEach((el, i) => resume(anim(el, [{ opacity: 0, transform: 'translateY(10px)' }, { opacity: 1, transform: 'none' }], { spring: 'rise', delay: 380 + i * 70, fill: 'backwards' }), elapsed));
  };
  MO.resultSpan = 2400; // 결과 화면 진입 모션 전체 길이(1× ms) 상한
  MO.tween = function (from, to, ms, onFrame) {
    if (reduced() || from === to) { onFrame(to); return null; }
    let raf = 0, t0 = null;
    const D = ms / speed;
    const ease = (p) => 1 - Math.pow(1 - p, 3);
    onFrame(from);
    const step = (now) => {
      if (t0 == null) t0 = now;
      const p = Math.min(1, (now - t0) / D);
      onFrame(from + (to - from) * ease(p));
      if (p < 1) raf = requestAnimationFrame(step);
    };
    raf = requestAnimationFrame(step);
    return { cancel() { cancelAnimationFrame(raf); } };
  };
  MO.decay = function (o) {
    const tau0 = o.tau || 325;
    const proj = Math.max(-o.max, Math.min(o.max, o.v * tau0));
    const target = o.snap(o.from + proj);
    const delta = target - o.from;
    let tau = Math.sign(delta) === Math.sign(o.v) && Math.abs(o.v) > 1e-4 ? delta / o.v : 180;
    tau = Math.max(120, Math.min(700, tau)) / speed;
    let raf = 0, t0 = null, stopped = false;
    const step = (now) => {
      if (stopped) return;
      if (t0 == null) t0 = now;
      const p = 1 - Math.exp(-(now - t0) / tau);
      if (Math.abs(delta) * (1 - p) < 0.25) { o.onFrame(target); o.onEnd(target); return; }
      o.onFrame(o.from + delta * p);
      raf = requestAnimationFrame(step);
    };
    raf = requestAnimationFrame(step);
    return { target, cancel() { stopped = true; cancelAnimationFrame(raf); } };
  };

  /* ---------- 울림 ---------- */
  MO.ringIn = function (scr, phone) {
    if (!scr) return;
    if (reduced()) { fadeIn(scr, 200); return; }
    const sky = phone.querySelector(':scope > .sky');
    MO.glow(sky, 'rise');
    const D = 1250, E = 'cubic-bezier(.3,.1,.1,1)', d0 = 150;
    const track = scr.querySelector('.ring-dial .track');
    const sweep = scr.querySelector('.ring-orbit-in');
    const halo = scr.querySelector('.ring-halo');
    if (track) anim(track, [{ strokeDasharray: '1 1', strokeDashoffset: 1 }, { strokeDasharray: '1 1', strokeDashoffset: 0 }], { duration: D, delay: d0, easing: E, fill: 'backwards' });
    if (sweep) anim(sweep, [{ transform: 'rotate(-360deg)', opacity: 0 }, { opacity: 1, offset: 0.06 }, { transform: 'rotate(0deg)', opacity: 1 }], { duration: D, delay: d0, easing: E, fill: 'backwards' });
    if (halo) halo.style.animationDelay = Math.round((D + d0) / speed) + 'ms';
    const up = (sel, dy, delay, sp) => scr.querySelectorAll(sel).forEach((el, i) =>
      anim(el, [{ opacity: 0, transform: 'translateY(' + dy + 'px)' }, { opacity: 1, transform: 'none' }], { spring: sp || 'rise', delay: delay + i * 60, fill: 'backwards' }));
    up('.ring-top', -8, 80);
    up('.ring-time .hh', 22, 180);
    up('.ring-time .mm', 22, 260);
    up('.ring-name, .ring-meta, .ring-note, .ring-others', 12, 320);
    up('.ring-actions > *', 26, 280);
  };
  MO.ringOut = function (fx, phone, fxLayer) {
    if (!fx || reduced()) return;
    const sky = phone.querySelector(':scope > .sky');
    if (fx.type === 'dismiss') { bloom(fxLayer, fx.at); MO.glow(sky, 'bright'); }
    else if (fx.type === 'snooze') MO.glow(sky, 'sink');
  };
  function bloom(layer, at) {
    if (!layer) return;
    const b = document.createElement('span');
    b.className = 'bloom';
    const W = layer.offsetWidth, H = layer.offsetHeight;
    const x = at ? at.x : W / 2, y = at ? at.y : H * 0.8;
    const R = Math.ceil(Math.hypot(Math.max(x, W - x), Math.max(y, H - y)));
    Object.assign(b.style, { left: x - R + 'px', top: y - R + 'px', width: 2 * R + 'px', height: 2 * R + 'px' });
    layer.append(b);
    anim(b, [{ transform: 'scale(.06)' }, { transform: 'scale(1)' }], { duration: 1100, easing: 'cubic-bezier(.2,.7,.2,1)' });
    const a = anim(b, [{ opacity: 0 }, { opacity: LA.store.s.settings.theme === 'dark' ? 0.14 : 0.92, offset: 0.26 }, { opacity: LA.store.s.settings.theme === 'dark' ? 0.10 : 0.82, offset: 0.44 }, { opacity: 0 }], { duration: 1100, easing: 'linear' });
    done(a, () => b.remove());
  }
  let mark = null;
  MO.mark = function (type, el) {
    const ph = el && el.closest('.phone');
    let at = null;
    if (ph) {
      const pr = ph.getBoundingClientRect(), r = el.getBoundingClientRect();
      const k = ph.offsetWidth / pr.width;
      at = { x: (r.left + r.width / 2 - pr.left) * k, y: (r.top + r.height / 2 - pr.top) * k };
    }
    mark = { type, at };
  };
  MO.takeMark = function () { const m = mark; mark = null; return m; };
  MO.watch = function (phone) {
    let seen = true;
    const set = () => { if (document.hidden || !seen) phone.setAttribute('data-idle', ''); else phone.removeAttribute('data-idle'); };
    if ('IntersectionObserver' in window) new IntersectionObserver((es) => { seen = es[es.length - 1].isIntersecting; set(); }).observe(phone);
    document.addEventListener('visibilitychange', set);
  };
})();
