/* 모션 엔진 — 외부 라이브러리 없이 Web Animations API + CSS linear() 스프링.
   스프링 파라미터는 SwiftUI처럼 response(초) · dampingFraction으로 정의하고, 감쇠 진동 해석해를
   표본화해 CSS linear() 이징으로 바꾼다. 모션 축소(시스템 설정 또는 시안 토글)면 슬라이드·튕김을
   디졸브(투명도 전환)로 바꾼다 — Apple의 “동작 줄이기”와 같은 방식. */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const mq = window.matchMedia('(prefers-reduced-motion: reduce)');
  let simReduce = false;
  const reduced = () => mq.matches || simReduce;
  const hasLinear = CSS.supports('transition-timing-function', 'linear(0, 1)');

  /** spring(response, damping) → { easing: 'linear(...)', duration(ms) } */
  function spring(response, damping) {
    const w0 = (2 * Math.PI) / response;
    const z = Math.min(damping, 1);
    const f = t => {
      if (z < 1) {
        const wd = w0 * Math.sqrt(1 - z * z);
        return 1 - Math.exp(-z * w0 * t) * (Math.cos(wd * t) + (z * w0 / wd) * Math.sin(wd * t));
      }
      return 1 - Math.exp(-w0 * t) * (1 + w0 * t);
    };
    const dt = 1 / 240;
    let dur = 2.5, calm = 0;
    for (let t = 0; t < 2.5; t += dt) {
      if (Math.abs(1 - f(t)) < 0.002) { if (++calm > 30) { dur = t - 30 * dt; break; } } else calm = 0;
    }
    const n = Math.max(20, Math.round(dur * 50));
    const pts = [];
    for (let i = 0; i <= n; i++) pts.push(i === n ? 1 : +f(dur * i / n).toFixed(4));
    return {
      easing: hasLinear ? `linear(${pts.join(', ')})` : (z < 1 ? 'cubic-bezier(.3,1.25,.5,1)' : 'cubic-bezier(.2,.9,.3,1)'),
      duration: Math.round(dur * 1000),
      response, damping
    };
  }

  /* 이름 붙은 스프링 — README 모션 표와 같은 값 */
  const S = {
    nav: spring(0.42, 1.0),     // 푸시/팝(임계 감쇠, 튕김 없음)
    snap: spring(0.34, 1.0),    // 손을 뗀 뒤 제자리 복귀(스와이프·엣지 뒤로)
    sheet: spring(0.5, 0.86),   // 시트 detent(살짝 튕김)
    lens: spring(0.38, 0.7),    // 탭 바 선택 렌즈
    thumb: spring(0.3, 0.82),   // 세그먼트 선택 표시
    sw: spring(0.3, 0.72),      // 스위치 노브
    alert: spring(0.32, 0.84),  // 경고창 등장
    island: spring(0.55, 0.74), // 울림 화면 펼침(알림 위치 → 전체 화면)
    islandOut: spring(0.42, 0.92),
    menu: spring(0.34, 0.8)     // 풀다운 메뉴
  };

  function applyCssSprings() {
    const r = document.documentElement.style;
    r.setProperty('--ease-switch', reduced() ? 'linear' : S.sw.easing);
    r.setProperty('--dur-switch', (reduced() ? 120 : S.sw.duration) + 'ms');
  }

  /** 마지막 프레임을 inline style로 확정하고 애니메이션 정리 */
  function run(el, frames, opts) {
    const a = el.animate(frames, Object.assign({ fill: 'forwards' }, opts));
    return a.finished.then(() => {
      try { a.commitStyles(); } catch (e) { /* 분리된 요소 */ }
      a.cancel();
    }).catch(() => {});
  }
  function withSpring(spec, extra) { return Object.assign({ duration: spec.duration, easing: spec.easing }, extra); }
  function fadeSpec(ms = 200) { return { duration: ms, easing: 'ease' }; }

  /* ── 세그먼트 선택 표시 ── */
  function slideThumb(thumb, from, to) {
    const fromT = `translateX(${from * 100}%)`, toT = `translateX(${to * 100}%)`;
    thumb.style.transform = toT;
    if (reduced()) return Promise.resolve();
    const a = thumb.animate([{ transform: fromT }, { transform: toT }], withSpring(S.thumb));
    return a.finished.catch(() => {});
  }

  /* ── 탭 바 렌즈(Liquid Glass식): 미끄러지며 가로로 살짝 늘어난다 ── */
  function moveLens(lens, fromX, toX) {
    lens.style.transform = `translateX(${toX}px)`;
    if (reduced()) {
      return lens.animate([{ opacity: .4 }, { opacity: 1 }], fadeSpec(160)).finished.catch(() => {});
    }
    lens.animate([{ transform: `translateX(${fromX}px)` }, { transform: `translateX(${toX}px)` }], withSpring(S.lens));
    const inner = lens.firstElementChild;
    if (inner) {
      inner.animate([
        { transform: 'scale(1, 1)' },
        { transform: 'scale(1.18, .9)', offset: .3 },
        { transform: 'scale(1, 1)' }
      ], { duration: Math.min(S.lens.duration, 520), easing: 'cubic-bezier(.3,.7,.3,1)' });
    }
    return Promise.resolve();
  }

  /* ── 내비게이션 푸시/팝 ── */
  function push(next, prev) {
    next.classList.add('page-front');
    if (reduced()) {
      return run(next, [{ opacity: 0 }, { opacity: 1 }], fadeSpec(220));
    }
    const dim = prev && prev.querySelector(':scope > .page-dim');
    if (prev) run(prev, [{ transform: 'translateX(0)' }, { transform: 'translateX(-30%)' }], withSpring(S.nav));
    if (dim) run(dim, [{ opacity: 0 }, { opacity: 1 }], withSpring(S.nav));
    return run(next, [{ transform: 'translateX(100%)' }, { transform: 'translateX(0)' }], withSpring(S.nav));
  }
  function pop(top, below, fromPx) {
    if (reduced()) {
      if (below) { below.style.transform = 'translateX(0)'; const d = below.querySelector(':scope > .page-dim'); if (d) d.style.opacity = 0; }
      return run(top, [{ opacity: 1 }, { opacity: 0 }], fadeSpec(200));
    }
    const w = top.offsetWidth;
    const p = fromPx != null ? fromPx / w : 0;
    const spec = fromPx != null ? S.snap : S.nav;
    const dim = below && below.querySelector(':scope > .page-dim');
    if (below) run(below, [{ transform: `translateX(${-30 + 30 * p}%)` }, { transform: 'translateX(0)' }], withSpring(spec));
    if (dim) run(dim, [{ opacity: 1 - p }, { opacity: 0 }], withSpring(spec));
    return run(top, [{ transform: `translateX(${p * 100}%)` }, { transform: 'translateX(100%)' }], withSpring(spec));
  }
  function cancelPop(top, below, fromPx) {
    const w = top.offsetWidth, p = fromPx / w;
    const dim = below && below.querySelector(':scope > .page-dim');
    if (below) run(below, [{ transform: `translateX(${-30 + 30 * p}%)` }, { transform: 'translateX(-30%)' }], withSpring(S.snap));
    if (dim) run(dim, [{ opacity: 1 - p }, { opacity: 1 }], withSpring(S.snap));
    return run(top, [{ transform: `translateX(${p * 100}%)` }, { transform: 'translateX(0)' }], withSpring(S.snap));
  }

  /* ── 탭 전환: 짧은 디졸브 ── */
  function tabSwap(el) {
    return run(el, [{ opacity: 0 }, { opacity: 1 }], fadeSpec(reduced() ? 160 : 180));
  }

  /* ── 시트(detent) ── */
  function sheetTo(sheet, fromY, toY, spec) {
    sheet.style.transform = `translateY(${toY}px)`;
    if (reduced()) {
      if (fromY > toY && fromY >= sheet.offsetHeight - 1) return run(sheet, [{ opacity: 0 }, { opacity: 1 }], fadeSpec(200));
      if (toY >= sheet.offsetHeight - 1) return run(sheet, [{ opacity: 1, transform: `translateY(${fromY}px)` }, { opacity: 0, transform: `translateY(${fromY}px)` }], fadeSpec(180));
      return Promise.resolve();
    }
    return run(sheet, [{ transform: `translateY(${fromY}px)` }, { transform: `translateY(${toY}px)` }], withSpring(spec || S.sheet));
  }
  /** 큰 시트 뒤의 화면이 작아지며 모서리가 둥글어진다(0 = 원래, 1 = 뒤로 물러남) */
  function stageDepth(stage, from, to, spec) {
    const f = p => ({ transform: `translateY(${10 * p}px) scale(${1 - 0.07 * p})`, borderRadius: `${44 * p}px` });
    Object.assign(stage.style, f(to));
    if (reduced()) return Promise.resolve();
    return run(stage, [f(from), f(to)], withSpring(spec || S.sheet));
  }
  function fade(el, from, to, ms = 240) {
    el.style.opacity = to;
    return run(el, [{ opacity: from }, { opacity: to }], fadeSpec(ms));
  }

  /* ── 경고창: 약간 크게 시작해 제자리로(Apple 경고창 등장) ── */
  function alertIn(box) {
    if (reduced()) return run(box, [{ opacity: 0 }, { opacity: 1 }], fadeSpec(160));
    return run(box, [{ opacity: 0, transform: 'scale(1.14)' }, { opacity: 1, transform: 'scale(1)' }], withSpring(S.alert));
  }
  function alertOut(box) {
    return run(box, [{ opacity: 1 }, { opacity: 0, transform: reduced() ? 'none' : 'scale(.96)' }], fadeSpec(150));
  }

  /* ── 풀다운 메뉴: 누른 버튼 쪽에서 커지며 펼쳐짐 ── */
  function menuIn(menu) {
    if (reduced()) return run(menu, [{ opacity: 0 }, { opacity: 1 }], fadeSpec(140));
    return run(menu, [{ opacity: 0, transform: 'scale(.3)' }, { opacity: 1, transform: 'scale(1)' }], withSpring(S.menu));
  }
  function menuOut(menu) { return run(menu, [{ opacity: 1 }, { opacity: 0, transform: reduced() ? 'none' : 'scale(.9)' }], fadeSpec(130)); }

  /* ── 울림: 상단 알약(카메라·알림 위치)에서 전체 화면으로 펼쳐진다 ── */
  function pillInset(w, hgt) {
    const pw = 132, ph = 44, top = 2;
    const side = (w - pw) / 2;
    return `inset(${top}px ${side}px ${hgt - top - ph}px ${side}px round 22px)`;
  }
  function ringIn(ring, content) {
    const w = ring.offsetWidth, hgt = ring.offsetHeight;
    ring.style.clipPath = 'inset(0px 0px 0px 0px round 48px)';
    if (reduced()) { return run(ring, [{ opacity: 0 }, { opacity: 1 }], fadeSpec(240)); }
    run(content, [
      { opacity: 0, transform: 'scale(.92)', filter: 'blur(12px)' },
      { opacity: 1, transform: 'scale(1)', filter: 'blur(0px)' }
    ], { duration: 460, delay: 90, easing: 'cubic-bezier(.2,.8,.2,1)', fill: 'both' });
    return run(ring, [{ clipPath: pillInset(w, hgt) }, { clipPath: 'inset(0px 0px 0px 0px round 48px)' }], withSpring(S.island));
  }
  function ringOut(ring, content) {
    const w = ring.offsetWidth, hgt = ring.offsetHeight;
    if (reduced()) return run(ring, [{ opacity: 1 }, { opacity: 0 }], fadeSpec(200));
    run(content, [{ opacity: 1, transform: 'scale(1)' }, { opacity: 0, transform: 'scale(.9)' }], { duration: 180, easing: 'ease-in', fill: 'forwards' });
    return run(ring, [{ clipPath: 'inset(0px 0px 0px 0px round 48px)' }, { clipPath: pillInset(w, hgt) }],
      withSpring(S.islandOut, { delay: 60 }));
  }
  /** 상단 알약이 결과(해제함/스누즈)를 담고 옆으로 커졌다가 사라진다 */
  function islandShow(island) {
    island.hidden = false;
    if (reduced()) return run(island, [{ opacity: 0 }, { opacity: 1 }], fadeSpec(160));
    return run(island, [
      { transform: 'translateX(-50%) scaleX(.55)', opacity: .6 },
      { transform: 'translateX(-50%) scaleX(1)', opacity: 1 }
    ], withSpring(S.island));
  }
  function islandHide(island) {
    const p = reduced()
      ? run(island, [{ opacity: 1 }, { opacity: 0 }], fadeSpec(160))
      : run(island, [
        { transform: 'translateX(-50%) scale(1)', opacity: 1 },
        { transform: 'translateX(-50%) scale(.6)', opacity: 0 }
      ], { duration: 260, easing: 'cubic-bezier(.4,0,.6,1)' });
    return p.then(() => { island.hidden = true; island.style.opacity = ''; island.style.transform = ''; });
  }

  /* ── 행 접힘(삭제) ── */
  function collapse(el) {
    const hgt = el.offsetHeight;
    if (reduced()) return run(el, [{ opacity: 1 }, { opacity: 0 }], fadeSpec(160));
    return run(el, [{ height: hgt + 'px', opacity: 1 }, { height: '0px', opacity: 0 }], { duration: 300, easing: 'cubic-bezier(.3,0,.2,1)' });
  }

  /** 범위 밖으로 끌면 고무줄처럼 저항(UIScrollView 공식) */
  function rubber(x, dim, c = 0.55) { return (1 - 1 / ((x * c / dim) + 1)) * dim; }
  /** 손을 뗀 속도로 멈출 위치를 예측(px/ms, 감속률 0.99) */
  function project(v, rate = 0.99) { return v * rate / (1 - rate); }

  mq.addEventListener('change', applyCssSprings);
  LA.motion = {
    spring, S, reduced, applyCssSprings,
    setSimReduce(v) { simReduce = !!v; applyCssSprings(); document.documentElement.dataset.reduce = reduced() ? '1' : '0'; },
    run, withSpring, slideThumb, moveLens, push, pop, cancelPop, tabSwap,
    sheetTo, stageDepth, fade, alertIn, alertOut, menuIn, menuOut,
    ringIn, ringOut, islandShow, islandHide, collapse, rubber, project
  };
})(window.LA);
