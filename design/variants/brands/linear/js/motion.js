/* 모션 — Linear식 "빠르고 짧고 정밀한" 모션을 브라우저 기본 기능(WAAPI·View Transitions)으로 구현.
   Mobbin은 정지 이미지라 시간·이징 값은 이 시안이 정한 값이다(README 모션 스펙 표).
   M1 커맨드 메뉴  M2 적용 상태 링  M3 화면 전환·목록 순차 등장  M4 팝오버·시트  M5 울림 등장/정리
   모션 축소(prefers-reduced-motion 또는 뷰어 토글)면 이동·확대 없이 즉시 또는 80ms 페이드. */
'use strict';

const Motion = (() => {
  const mq = window.matchMedia ? window.matchMedia('(prefers-reduced-motion: reduce)') : { matches: false };
  const reduced = () => mq.matches || document.documentElement.classList.contains('reduce-motion');
  const EASE_OUT = 'cubic-bezier(.16,1,.3,1)';
  const EASE_STD = 'cubic-bezier(.2,.8,.2,1)';
  const EASE_SHEET = 'cubic-bezier(.32,.72,0,1)';
  const EASE_IN = 'cubic-bezier(.4,0,1,1)';

  function play(el, frames, opts) {
    if (!el || !el.animate) return Promise.resolve();
    const a = el.animate(frames, Object.assign({ fill: 'none' }, opts));
    return a.finished.catch(() => {});
  }
  function fadeOnly(el, dir) {
    return play(el, dir === 'in' ? [{ opacity: 0 }, { opacity: 1 }] : [{ opacity: 1 }, { opacity: 0 }], { duration: 80, easing: 'linear', fill: dir === 'out' ? 'forwards' : 'none' });
  }

  /* M1 커맨드 메뉴: 140ms 확대 .98→1 + 위 4px, 배경 100ms. 닫기 90ms */
  function cmdIn(panel, scrim) {
    if (reduced()) { fadeOnly(scrim, 'in'); return fadeOnly(panel, 'in'); }
    play(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 100, easing: 'linear' });
    return play(panel, [{ opacity: 0, transform: 'translateY(-4px) scale(.98)' }, { opacity: 1, transform: 'none' }], { duration: 140, easing: EASE_OUT });
  }
  function cmdOut(panel, scrim) {
    if (reduced()) { fadeOnly(scrim, 'out'); return fadeOnly(panel, 'out'); }
    play(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 90, easing: 'linear', fill: 'forwards' });
    return play(panel, [{ opacity: 1, transform: 'none' }, { opacity: 0, transform: 'scale(.985)' }], { duration: 90, easing: EASE_IN, fill: 'forwards' });
  }

  /* M2 적용 상태 링: 이전 상태 → 새 상태로 파이가 차오름(240ms), 적용됨이면 체크가 그려짐(160ms, 80ms 지연)
     + 한 번의 링 펄스(320ms). 키(data-key)별로 직전 상태를 기억한다. */
  const last = new Map();
  const P = { queued: 0, off: 0, ask: 0, saved: .25, sent: .5, limited: .5, applied: 1, local: 1, ok: 1 };
  function syncStatuses(root) {
    const seen = new Set();
    (root || document).querySelectorAll('svg.st[data-key]').forEach((el) => {
      const key = el.dataset.key; const st = el.dataset.st;
      seen.add(key);
      const prev = last.get(key);
      last.set(key, st);
      if (!prev || prev === st || reduced()) return;
      const pie = el.querySelector('.st-pie');
      const C = D.status.C;
      if (pie && P[prev] != null && P[st] != null) {
        const from = C * (1 - P[prev]); const to = C * (1 - P[st]);
        play(pie, [{ strokeDashoffset: from }, { strokeDashoffset: to }], { duration: 240, easing: EASE_STD });
      }
      const check = el.querySelector('.st-check');
      if (check) play(check, [{ strokeDashoffset: 10 }, { strokeDashoffset: 10, offset: .5 }, { strokeDashoffset: 0 }], { duration: 320, easing: EASE_STD });
      if (st === 'applied' || st === 'failed') play(el, [{ transform: 'scale(1)', filter: 'drop-shadow(0 0 0 transparent)' }, { transform: 'scale(1.18)', filter: 'drop-shadow(0 0 4px currentColor)', offset: .4 }, { transform: 'scale(1)', filter: 'drop-shadow(0 0 0 transparent)' }], { duration: 320, easing: EASE_OUT });
    });
    return seen;
  }

  /* M3 화면 전환: View Transitions(지원 시) — 푸시는 8px 밀림+페이드 160ms, 탭은 120ms 교차 페이드.
     목록 행은 140ms 페이드+위 4px, 행마다 14ms 지연(최대 10행). */
  function transition(kind, update) {
    const root = document.documentElement;
    if (reduced() || !document.startViewTransition) { update(); return; }
    root.dataset.nav = kind;
    try {
      const vt = document.startViewTransition(() => update());
      vt.finished.finally(() => { delete root.dataset.nav; });
    } catch (e) { update(); delete root.dataset.nav; }
  }
  function stagger(container) {
    if (reduced() || !container) return;
    const rows = container.querySelectorAll('[data-stagger]');
    rows.forEach((r, i) => {
      if (i > 10) return;
      play(r, [{ opacity: 0, transform: 'translateY(4px)' }, { opacity: 1, transform: 'none' }], { duration: 140, delay: 30 + i * 14, easing: EASE_OUT, fill: 'backwards' });
    });
  }

  /* M4 팝오버: 기준점에서 확대 .96→1 120ms / 닫기 80ms. 시트: 아래에서 220ms, 닫기 160ms */
  function popIn(el, origin) {
    if (reduced()) return fadeOnly(el, 'in');
    el.style.transformOrigin = origin || 'top right';
    return play(el, [{ opacity: 0, transform: 'scale(.96)' }, { opacity: 1, transform: 'none' }], { duration: 120, easing: EASE_OUT });
  }
  function popOut(el) {
    if (reduced()) return fadeOnly(el, 'out');
    return play(el, [{ opacity: 1 }, { opacity: 0, transform: 'scale(.98)' }], { duration: 80, easing: EASE_IN, fill: 'forwards' });
  }
  function sheetIn(panel, scrim) {
    if (reduced()) { fadeOnly(scrim, 'in'); return fadeOnly(panel, 'in'); }
    play(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 160, easing: 'linear' });
    return play(panel, [{ transform: 'translateY(100%)' }, { transform: 'none' }], { duration: 220, easing: EASE_SHEET });
  }
  function sheetOut(panel, scrim) {
    if (reduced()) { fadeOnly(scrim, 'out'); return fadeOnly(panel, 'out'); }
    play(scrim, [{ opacity: 1 }, { opacity: 0 }], { duration: 160, easing: 'linear', fill: 'forwards' });
    return play(panel, [{ transform: 'none' }, { transform: 'translateY(100%)' }], { duration: 160, easing: EASE_IN, fill: 'forwards' });
  }
  function dialogIn(el, scrim) {
    if (reduced()) { fadeOnly(scrim, 'in'); return fadeOnly(el, 'in'); }
    play(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 120, easing: 'linear' });
    return play(el, [{ opacity: 0, transform: 'scale(.97)' }, { opacity: 1, transform: 'none' }], { duration: 140, easing: EASE_OUT });
  }
  function toastIn(el) {
    if (reduced()) return fadeOnly(el, 'in');
    return play(el, [{ opacity: 0, transform: 'translateY(8px)' }, { opacity: 1, transform: 'none' }], { duration: 160, easing: EASE_OUT });
  }
  function toastOut(el) {
    if (reduced()) return fadeOnly(el, 'out');
    return play(el, [{ opacity: 1 }, { opacity: 0, transform: 'translateY(4px)' }], { duration: 120, easing: EASE_IN, fill: 'forwards' });
  }

  /* M5 울림: 등장 = 바탕 160ms 페이드 + 내용 220ms(아래 12px·확대 .98), 정리 = 내용 140ms 축소·페이드 후
     결과 줄이 상단에서 내려옴(토스트). 배경 광택은 4s 주기로 아주 약하게 호흡(모션 축소 시 정지). */
  function ringIn(overlay, content) {
    if (reduced()) { fadeOnly(overlay, 'in'); return Promise.resolve(); }
    play(overlay, [{ opacity: 0 }, { opacity: 1 }], { duration: 160, easing: 'linear' });
    return play(content, [{ opacity: 0, transform: 'translateY(12px) scale(.98)' }, { opacity: 1, transform: 'none' }], { duration: 220, delay: 40, easing: EASE_OUT, fill: 'backwards' });
  }
  function ringOut(overlay, content) {
    if (reduced()) return fadeOnly(overlay, 'out');
    play(content, [{ opacity: 1, transform: 'none' }, { opacity: 0, transform: 'scale(.97)' }], { duration: 140, easing: EASE_IN, fill: 'forwards' });
    return play(overlay, [{ opacity: 1 }, { opacity: 0 }], { duration: 180, delay: 60, easing: 'linear', fill: 'forwards' });
  }

  /* 선택 하이라이트(커맨드 메뉴·웹 목록)는 Linear처럼 지연 없이 즉시 이동 — 애니메이션 없음(의도) */

  return { reduced, play, cmdIn, cmdOut, syncStatuses, transition, stagger, popIn, popOut, sheetIn, sheetOut, dialogIn, toastIn, toastOut, ringIn, ringOut };
})();
