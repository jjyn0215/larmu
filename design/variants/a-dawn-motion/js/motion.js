/* Let's alarm — 시안 A 모션판 “Dawn motion”: 모션 엔진(외부 라이브러리 없음).
   - 스프링(response 초 · 감쇠비)을 감쇠 진동 해석해로 표본화해 CSS linear() 이징으로 바꾼다(미지원이면 cubic-bezier 근사).
   - 화면 전환은 View Transitions API, 미지원이면 Web Animations API로 새 화면만 들어오게 한다.
   - 하늘은 등록 색 속성(@property)을 WAAPI로 시계 방향 경로(밤→새벽→아침→황혼)를 따라 보간한다.
     정지 상태는 언제나 대비를 계산한 4단계 토큰이고, 중간색은 전환 중에만 보인다.
   - 모션 줄이기(prefers-reduced-motion 또는 뷰어 토글): 이동·튐·반복을 끄고 짧은 페이드만 쓴다.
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
    nav: [0.46, 1],       // 화면 들어옴(튕김 없음)
    sheet: [0.52, 0.82],  // 시트 등장
    morph: [0.42, 0.9],   // 시트→시트 높이 이어짐, 목록 재배치
    shared: [0.42, 0.9],  // 공유 요소(구슬·시각·FAB→다이얼)
    tab: [0.4, 0.78],     // 탭 바 indicator
    seg: [0.34, 0.86],    // 세그먼트 thumb
    knob: [0.3, 0.68],    // 스위치 노브
    rise: [0.5, 0.86],    // 울림 숫자·버튼 상승
    pop: [0.36, 0.64],    // 다이얼 목표점·FAB 등장
    press: [0.28, 0.6]    // 눌렀다 뗄 때 복귀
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

  /* WAAPI 래퍼: 이름 스프링·재생 속도 적용 */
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

  /* ---------- 하늘: 시계 방향 경로 보간 ---------- */
  const SKY = ['--s1', '--s2', '--s3', '--s4', '--glow', '--stars'];
  const INK = ['--ink', '--ink-2', '--ink-3', '--glass', '--line'];
  const ALL = SKY.concat(INK);
  const ORDER = ['night', 'dawn', 'day', 'dusk']; // 밤(21–4) → 새벽(4–8) → 아침(8–17) → 황혼(17–21)
  const tokCache = {};
  /* 토큰은 CSS에서 읽는다(값의 원본은 dawn.css 하나) */
  function tokens(phase) {
    if (tokCache[phase]) return tokCache[phase];
    const p = document.createElement('div');
    p.className = 'skyhost';
    p.dataset.sky = phase;
    p.dataset.theme = LA.themeOf(phase);
    p.style.cssText = 'position:absolute;left:-9999px;width:1px;height:1px;visibility:hidden';
    document.body.append(p);
    const cs = getComputedStyle(p);
    const t = {};
    ALL.forEach((k) => { t[k] = cs.getPropertyValue(k).trim(); });
    p.remove();
    return (tokCache[phase] = t);
  }
  function current(el) { const cs = getComputedStyle(el); const t = {}; ALL.forEach((k) => { t[k] = cs.getPropertyValue(k).trim(); }); return t; }
  function parseC(s) { const m = String(s).match(/-?[\d.]+/g) || [0, 0, 0]; return [+m[0] || 0, +m[1] || 0, +m[2] || 0, m[3] == null ? 1 : +m[3]]; }
  function mixC(a, b, t) {
    const x = parseC(a), y = parseC(b);
    const r = x.map((v, i) => v + (y[i] - v) * t);
    return 'rgba(' + r.slice(0, 3).map((v) => Math.round(v)).join(', ') + ', ' + r[3].toFixed(3) + ')';
  }
  function mixTok(a, b, t, keys) {
    const o = Object.assign({}, a);
    keys.forEach((k) => { o[k] = k === '--stars' ? String(+a[k] + (+b[k] - +a[k]) * t) : mixC(a[k], b[k], t); });
    return o;
  }
  const pick = (t, keys) => { const o = {}; keys.forEach((k) => { o[k] = t[k]; }); return o; };
  /* 스누즈 때 잠깐 내려앉는 깊은 밤 */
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
  /* el의 data-sky는 이미 to로 바뀐 상태여야 한다. 애니메이션이 끝나면 CSS 값(= to 토큰)으로 돌아간다. */
  MO.sky = function (el, from, to, hint) {
    if (!el || !from || !to) return null;
    hint = hint || {};
    const prev = skyRun.get(el);
    const live = prev && prev.playState === 'running';
    if (from === to && !hint.kind && !live) return null;
    const start = live ? current(el) : tokens(from);
    if (prev) prev.cancel();
    const end = tokens(to);
    let frames, dur, easing = 'cubic-bezier(.45,.05,.25,1)';
    if (reduced()) { frames = [start, end]; dur = 200; easing = 'linear'; }
    else if (hint.kind === 'dismiss') {
      // 빛이 퍼지며 하늘이 아침 쪽으로 밝아졌다가 목적 화면의 하늘로 내려앉음(글자색은 바로 목적 테마로)
      const peak = Object.assign(mixTok(start, tokens('day'), 0.78, SKY), pick(end, INK));
      frames = [Object.assign({}, start, { easing: 'cubic-bezier(.2,.7,.25,1)' }), Object.assign({ offset: 0.34, easing: 'cubic-bezier(.5,0,.25,1)' }, peak), end];
      dur = 1800; easing = 'linear';
    } else if (hint.kind === 'snooze') {
      // 하늘이 잠깐 깊은 밤 쪽으로 어두워졌다가 돌아옴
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

  /* 하늘 아래쪽 글로(.sky::after): 해가 떠오름 / 빛이 번짐 / 가라앉음 — transform·opacity만 */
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
  /* nav: {kind, dir, fx, share} · scope: 휴대폰 요소 · update: 새 상태를 그리는 함수 */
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
    let t;
    try {
      t = document.startViewTransition(() => {
        update();
        if (shared) {
          const el = scope.querySelector(shareSel(nav.share));
          if (el && inView(el, scope)) nameEl(el, 'vt-' + nav.share.type);
        }
      });
    } catch (e) { delete html.dataset.vt; update(); return null; }
    vt = t;
    const fin = () => { if (vt === t) { vt = null; delete html.dataset.vt; delete html.dataset.vtFx; clearNames(); } };
    t.finished.then(fin, fin);
    t.ready.catch(() => { /* 건너뜀은 정상 */ });
    return t;
  };

  /* 새 화면 등장은 View Transitions 안이 아니라 실제 DOM에서 WAAPI로 한다.
     Chrome은 전환이 도는 동안 입력을 막으므로, 전환은 이전 화면이 빠지는 짧은 구간(150–240ms)과 공유 요소에만 쓴다.
     View Transitions가 없으면 이 함수만으로 같은 이동이 된다(대체 경로). */
  MO.enter = function (scr, nav) {
    if (!scr) return;
    if (reduced()) { fadeIn(scr, 160); return; }
    const k = nav.kind;
    const move = (from, delay) => anim(scr, [{ opacity: 0, transform: from }, { opacity: 1, transform: 'none' }], { spring: 'nav', delay, fill: 'backwards' });
    if (k === 'tab') move('translateX(' + (nav.dir || 1) * 24 + 'px)', 60);
    else if (k === 'pop') move('translateY(-12px)', 60);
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
    // 시트 → 시트: 같은 유리판이 높이만 바꾸는 것처럼 위 가장자리를 이어 준다(TIDE 설정 시트)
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
  /* 닫히는 시트는 별도 층(.layer-out)에서 내려간다. swap이면 새 시트 뒤에서 짧게 사라진다 */
  MO.sheetOut = function (sheet, scrim, host, swap) {
    strip(sheet);
    host.append(sheet);
    if (scrim) { strip(scrim); host.prepend(scrim); }
    const rm = () => { sheet.remove(); if (scrim) scrim.remove(); };
    if (reduced() || swap) {
      const a = anim(sheet, [{ opacity: 1 }, { opacity: 0 }], { duration: swap ? 180 : 140, easing: 'linear', fill: 'forwards' });
      if (scrim) anim(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 140, easing: 'linear', fill: 'forwards' });
      done(a, rm);
      return;
    }
    const a = anim(sheet, [{ transform: 'none' }, { transform: 'translateY(calc(100% + 16px))' }], { duration: 280, easing: 'cubic-bezier(.4,0,1,1)', fill: 'forwards' });
    if (scrim) anim(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 260, easing: 'linear', fill: 'forwards' });
    done(a, rm);
  };

  /* ---------- 선택 표시(스위치·세그먼트·탭 바) ----------
     화면은 렌더마다 새로 만들어지므로, 그리기 전 상태를 찍어 두고 그린 뒤 차이만큼 움직인다. */
  MO.snapshot = function (scope) {
    if (!scope || reduced()) return null;
    const sw = new Map();
    scope.querySelectorAll('.sw[data-k]').forEach((el) => {
      const a = getComputedStyle(el, '::after'), b = getComputedStyle(el, '::before');
      // 같은 틱에 두 번 그려지면(저장 + 토스트) 돌던 애니메이션을 새 요소로 넘겨 이어 간다
      const run = el.getAnimations({ subtree: true }).filter((x) => x.playState === 'running')
        .map((x) => ({ kf: x.effect.getKeyframes(), t: x.effect.getTiming(), pe: x.effect.pseudoElement, ct: x.currentTime }));
      sw.set(el.dataset.k, { on: el.getAttribute('aria-checked'), t: a.transform, kb: a.backgroundColor, tb: b.backgroundColor, bc: b.borderColor, run });
    });
    const seg = new Map();
    scope.querySelectorAll('.seg[data-seg]').forEach((el) => seg.set(el.dataset.seg, +el.dataset.i));
    const tabs = scope.querySelector('.tabs');
    return { sw, seg, tab: tabs ? { i: +tabs.dataset.i, w: tabs.offsetWidth, fab: !!scope.querySelector('.fab') } : null };
  };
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
      const T = (i) => 'translateX(calc(' + i + ' * (100% + 4px)))';
      anim(th, [{ transform: T(i0) }, { transform: T(i1) }], { spring: 'seg' });
    });
    const tabs = scope.querySelector('.tabs');
    const o = snap.tab;
    if (tabs && o) {
      const i1 = +tabs.dataset.i;
      const ind = tabs.querySelector('.tab-ind');
      if (o.i !== i1 && o.i >= 0 && i1 >= 0 && ind) {
        anim(ind, [{ transform: 'translateX(' + o.i * 100 + '%)' }, { transform: 'translateX(' + i1 * 100 + '%)' }], { spring: 'tab' });
        anim(ind, [{ scale: '1 1' }, { scale: '1.14 .9', offset: 0.35 }, { scale: '1 1' }], { duration: 440, easing: 'ease-out' });
      }
      const w = tabs.offsetWidth;
      if (o.w && Math.abs(o.w - w) > 1) anim(tabs, [{ flexBasis: o.w + 'px', flexGrow: 0 }, { flexBasis: w + 'px', flexGrow: 0 }], { spring: 'nav' });
      const fab = scope.querySelector('.fab');
      // FAB 등장은 실제 DOM에서(퇴장만 View Transitions의 이전 그림이 맡음)
      if (fab && !o.fab) anim(fab, [{ transform: 'scale(.4) rotate(-90deg)', opacity: 0 }, { transform: 'none', opacity: 1 }], { spring: 'pop', delay: 140, fill: 'backwards' });
    } else if (tabs && !o && nav && nav.kind !== 'load') {
      // 하위 화면 → 탭 화면: 떠 있는 탭 바가 아래에서 올라옴
      anim(tabs.closest('.tabbar'), [{ opacity: 0, transform: 'translateY(28px)' }, { opacity: 1, transform: 'none' }], { spring: 'nav', delay: 120, fill: 'backwards' });
    }
  };

  /* ---------- 목록 추가·삭제·재정렬(FLIP, transform·opacity만) ---------- */
  let listMem = null;
  const newIds = new Map(); // id → 추가 강조 시작 시각
  MO.list = function (scr, opts) {
    const cards = scr ? scr.querySelectorAll('.acard[data-id]') : [];
    const now = new Map();
    cards.forEach((c) => now.set(c.dataset.id, c.offsetTop));
    const t = performance.now();
    if (listMem && !reduced()) {
      let k = 0;
      cards.forEach((c) => {
        const id = c.dataset.id;
        if (listMem.has(id)) {
          const dy = listMem.get(id) - now.get(id);
          if (Math.abs(dy) > 1) anim(c, [{ transform: 'translateY(' + dy + 'px)' }, { transform: 'none' }], { spring: 'morph' });
        } else {
          anim(c, [{ opacity: 0, transform: 'scale(.94)' }, { opacity: 1, transform: 'none' }], { spring: 'rise', delay: 140 + 40 * k++, fill: 'backwards' });
          if (opts && opts.glow) newIds.set(id, t);
        }
      });
    }
    cards.forEach((c) => {
      const s = newIds.get(c.dataset.id);
      if (s == null) return;
      const age = (t - s) * speed;
      if (age > 2000 || reduced()) { newIds.delete(c.dataset.id); return; }
      c.classList.add('is-new');
      c.style.setProperty('--new-delay', (-age / 1000) + 's');
    });
    listMem = now;
  };

  /* ---------- 24시간 링: 호 그리기·목표점·손잡이 ---------- */
  MO.drawDials = function (scr) {
    if (!scr || reduced()) return;
    scr.querySelectorAll('.dial svg').forEach((svg) => {
      const arc = svg.querySelector('.arc');
      const tgt = svg.querySelector('.target, .handle');
      if (arc && arc.getAttribute('d')) {
        arc.setAttribute('pathLength', '1');
        anim(arc, [{ strokeDasharray: '1 1', strokeDashoffset: 1 }, { strokeDasharray: '1 1', strokeDashoffset: 0 }], { duration: 950, delay: 140, easing: 'cubic-bezier(.33,0,.15,1)', fill: 'backwards' });
      }
      if (tgt) anim(tgt, [{ transform: 'scale(0)', opacity: 0 }, { transform: 'none', opacity: 1 }], { spring: 'pop', delay: arc && arc.getAttribute('d') ? 860 : 200, fill: 'backwards' });
    });
  };
  /* 값 보간(rAF): 키보드·▲▼로 시각이 바뀌면 손잡이·호가 따라 돈다 */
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
  /* 관성: 손을 뗀 속도 v(단위/ms)로 지수 감속하다 snap() 위치에 멈춘다.
     x(t) = from + Δ·(1 − e^(−t/τ)), τ = Δ/v 이라 시작 속도가 손가락 속도와 같다. */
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

  /* ---------- 울림 등장 ---------- */
  MO.ringIn = function (scr, phone) {
    if (!scr) return;
    if (reduced()) { fadeIn(scr, 200); return; }
    const sky = phone.querySelector(':scope > .sky');
    MO.glow(sky, 'rise'); // 해가 떠오르며 아래쪽 하늘이 밝아짐
    const D = 1250, E = 'cubic-bezier(.3,.1,.1,1)', d0 = 150;
    const track = scr.querySelector('.ring-dial .track');
    const sweep = scr.querySelector('.ring-orbit-in');
    const halo = scr.querySelector('.ring-halo');
    // 궤도 점(해)이 12시에서 한 바퀴 돌며 링을 그리고, 자동 종료 진행 위치에 멈춘다
    if (track) anim(track, [{ strokeDasharray: '1 1', strokeDashoffset: 1 }, { strokeDasharray: '1 1', strokeDashoffset: 0 }], { duration: D, delay: d0, easing: E, fill: 'backwards' });
    if (sweep) anim(sweep, [{ transform: 'rotate(-360deg)', opacity: 0 }, { opacity: 1, offset: 0.06 }, { transform: 'rotate(0deg)', opacity: 1 }], { duration: D, delay: d0, easing: E, fill: 'backwards' });
    if (halo) halo.style.animationDelay = Math.round((D + d0) / speed) + 'ms';
    const up = (sel, dy, delay, sp) => scr.querySelectorAll(sel).forEach((el, i) =>
      anim(el, [{ opacity: 0, transform: 'translateY(' + dy + 'px)' }, { opacity: 1, transform: 'none' }], { spring: sp || 'rise', delay: delay + i * 60, fill: 'backwards' }));
    up('.ring-top', -8, 80);
    up('.ring-time .hh', 22, 180);
    up('.ring-time .mm', 22, 260);
    up('.ring-name, .ring-meta, .ring-note', 12, 320);
    up('.ring-actions > *', 26, 280);
  };
  /* 해제·스누즈 결과(하늘 색 경로는 main.js가 MO.sky로 함께 건다) */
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
    // 크기는 감속하며 퍼지고, 밝기는 0.3초쯤 화면을 덮을 만큼 차올라(화면이 바뀌는 순간을 가림) 천천히 걷힌다
    anim(b, [{ transform: 'scale(.06)' }, { transform: 'scale(1)' }], { duration: 1100, easing: 'cubic-bezier(.2,.7,.2,1)' });
    const a = anim(b, [{ opacity: 0 }, { opacity: 0.92, offset: 0.26 }, { opacity: 0.82, offset: 0.44 }, { opacity: 0 }], { duration: 1100, easing: 'linear' });
    done(a, () => b.remove());
  }
  /* 눌린 버튼 위치(휴대폰 좌표)를 기록해 결과 연출의 시작점으로 쓴다 */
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

  /* 무한 반복(울림 링 호흡)은 휴대폰이 보일 때만 */
  MO.watch = function (phone) {
    let seen = true;
    const set = () => { if (document.hidden || !seen) phone.setAttribute('data-idle', ''); else phone.removeAttribute('data-idle'); };
    if ('IntersectionObserver' in window) new IntersectionObserver((es) => { seen = es[es.length - 1].isIntersecting; set(); }).observe(phone);
    document.addEventListener('visibilitychange', set);
  };
})();
