/* 모션 5종 — 외부 라이브러리 없이 Web Animations API + View Transitions API + CSS transition.
   Notion식 원칙: 짧고(120~260ms) 튕김 없이, 위치 이동은 작게(4~32px) + 투명도. 내용이 ‘나타나는’ 느낌이지
   ‘날아오는’ 느낌이 아니다. Mobbin은 정지 이미지라 속도·곡선 값은 이 시안이 정한 값이다(README 모션 표).
   모션 축소(시스템 설정 또는 뷰어 토글)면 이동을 없애고 짧은 투명도 전환만 남기거나 즉시 바꾼다. */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const mq = window.matchMedia('(prefers-reduced-motion: reduce)');
  let sim = false;
  const reduced = () => mq.matches || sim;

  const EASE_OUT = 'cubic-bezier(.2, .8, .2, 1)';
  const EASE_STD = 'cubic-bezier(.4, 0, .2, 1)';
  const SPEC = {
    page: { d: 220, out: 160, dx: 24 },       // ① 페이지 열림 · 사이드 피크
    peek: { d: 220, out: 160, dx: 32 },
    menu: { d: 120, out: 90, dy: 4, s: .97 },  // ② 메뉴·팝오버·시트
    sheet: { d: 260, out: 180 },
    toggle: { d: 180 },                        // ③ 토글 펼침
    view: { d: 160 },                          // ④ 데이터베이스 뷰 전환
    toast: { d: 180, out: 140, dy: 8 },        // ⑤ 토스트 · 상태 태그
    tag: { d: 180, draw: 260 }
  };

  function anim(el, frames, opts) {
    if (!el || !el.animate) return Promise.resolve();
    const a = el.animate(frames, Object.assign({ fill: 'none' }, opts));
    return a.finished.catch(() => {});
  }
  const fade = (el, from, to, ms) => anim(el, [{ opacity: from }, { opacity: to }], { duration: ms, easing: 'linear', fill: 'forwards' });

  /* ① 페이지(앱) — 새 문서가 오른쪽 24px에서 제자리로, 뒤로 가기는 왼쪽 -16px에서 */
  function pageIn(el, back) {
    if (reduced()) return fade(el, 0, 1, 120);
    const dx = back ? -16 : SPEC.page.dx;
    return anim(el, [{ opacity: 0, transform: `translateX(${dx}px)` }, { opacity: 1, transform: 'none' }], { duration: SPEC.page.d, easing: EASE_OUT });
  }
  /* ① 사이드 피크(웹) — 오른쪽 패널이 32px 미끄러지며 나타남, 표는 그대로(어둡게 하지 않음) */
  function peekIn(el) {
    if (reduced()) return fade(el, 0, 1, 120);
    return anim(el, [{ opacity: 0, transform: `translateX(${SPEC.peek.dx}px)` }, { opacity: 1, transform: 'none' }], { duration: SPEC.peek.d, easing: EASE_OUT });
  }
  function peekOut(el) {
    if (reduced()) return fade(el, 1, 0, 100);
    return anim(el, [{ opacity: 1, transform: 'none' }, { opacity: 0, transform: `translateX(${SPEC.peek.dx / 2}px)` }], { duration: SPEC.peek.out, easing: EASE_STD, fill: 'forwards' });
  }

  /* ② 메뉴·팝오버 — 단추 쪽 모서리를 기준으로 97% → 100% + 4px 내려오며 */
  function menuIn(el, above) {
    el.style.transformOrigin = above ? 'bottom left' : 'top left';
    if (reduced()) return fade(el, 0, 1, 100);
    const dy = above ? SPEC.menu.dy : -SPEC.menu.dy;
    return anim(el, [
      { opacity: 0, transform: `translateY(${dy}px) scale(${SPEC.menu.s})` },
      { opacity: 1, transform: 'none' }
    ], { duration: SPEC.menu.d, easing: EASE_OUT });
  }
  function menuOut(el) {
    if (reduced()) return Promise.resolve();
    return anim(el, [{ opacity: 1 }, { opacity: 0 }], { duration: SPEC.menu.out, easing: 'linear', fill: 'forwards' });
  }
  /* ② 바텀 시트 — 아래에서 올라옴(튕김 없음), 뒤 화면 scrim 페이드 */
  function sheetIn(sheet, scrim) {
    if (reduced()) { fade(scrim, 0, 1, 100); return fade(sheet, 0, 1, 120); }
    fade(scrim, 0, 1, 200);
    return anim(sheet, [{ transform: 'translateY(100%)' }, { transform: 'none' }], { duration: SPEC.sheet.d, easing: EASE_OUT });
  }
  function sheetOut(sheet, scrim) {
    if (reduced()) { fade(scrim, 1, 0, 100); return fade(sheet, 1, 0, 100); }
    fade(scrim, 1, 0, SPEC.sheet.out);
    return anim(sheet, [{ transform: 'none' }, { transform: 'translateY(100%)' }], { duration: SPEC.sheet.out, easing: EASE_STD, fill: 'forwards' });
  }
  /* 가운데 대화상자 — 메뉴와 같은 원리(98% → 100%) */
  function dialogIn(box, scrim) {
    fade(scrim, 0, 1, reduced() ? 100 : 160);
    if (reduced()) return fade(box, 0, 1, 120);
    return anim(box, [{ opacity: 0, transform: 'translateY(6px) scale(.98)' }, { opacity: 1, transform: 'none' }], { duration: 180, easing: EASE_OUT });
  }

  /* ③ 토글 블록 — ▸가 90° 돌고(CSS transition) 내용 높이가 0 ↔ 실제 높이 */
  function toggle(content, open) {
    if (reduced()) { content.hidden = !open; return Promise.resolve(); }
    if (open) {
      content.hidden = false;
      const hgt = content.scrollHeight;
      return anim(content, [{ height: '0px', opacity: 0, overflow: 'hidden' }, { height: hgt + 'px', opacity: 1, overflow: 'hidden' }], { duration: SPEC.toggle.d, easing: EASE_STD });
    }
    const hgt = content.scrollHeight;
    return anim(content, [{ height: hgt + 'px', opacity: 1, overflow: 'hidden' }, { height: '0px', opacity: 0, overflow: 'hidden' }], { duration: SPEC.toggle.d - 30, easing: EASE_STD })
      .then(() => { content.hidden = true; });
  }

  /* ④ 뷰 전환 — 표/보드/캘린더/목록. View Transitions가 있으면 교차 페이드, 없으면 새 뷰만 페이드 인 */
  function viewSwap(update, container) {
    if (reduced()) { update(); return Promise.resolve(); }
    if (document.startViewTransition) {
      try {
        const vt = document.startViewTransition(update);
        return vt.finished.catch(() => {});
      } catch (e) { /* 아래 대체 */ }
    }
    update();
    const el = container && container();
    return el ? fade(el, 0, 1, SPEC.view.d) : Promise.resolve();
  }

  /* ⑤ 토스트 — 8px 올라오며 나타나고, 사라질 때는 투명도만 */
  function toastIn(el) {
    if (reduced()) return fade(el, 0, 1, 100);
    return anim(el, [{ opacity: 0, transform: `translateY(${SPEC.toast.dy}px)` }, { opacity: 1, transform: 'none' }], { duration: SPEC.toast.d, easing: EASE_OUT });
  }
  function toastOut(el) { return fade(el, 1, 0, reduced() ? 80 : SPEC.toast.out); }
  /* ⑤ 상태 태그 — ‘적용 대기 → 적용됨’처럼 값이 바뀌면 살짝 커지며 색이 바뀌고 체크가 그려진다 */
  function tagMorph(el) {
    if (!el) return Promise.resolve();
    if (reduced()) return fade(el, .4, 1, 120);
    const chk = el.querySelector('svg path');
    if (chk && chk.getTotalLength) {
      const len = chk.getTotalLength();
      anim(chk, [{ strokeDasharray: len, strokeDashoffset: len }, { strokeDasharray: len, strokeDashoffset: 0 }], { duration: SPEC.tag.draw, easing: EASE_OUT, delay: 60 });
    }
    return anim(el, [{ transform: 'scale(.92)', opacity: .5 }, { transform: 'none', opacity: 1 }], { duration: SPEC.tag.d, easing: EASE_OUT });
  }

  function setSim(v) {
    sim = !!v;
    document.documentElement.toggleAttribute('data-reduce', reduced());
  }
  mq.addEventListener && mq.addEventListener('change', () => setSim(sim));

  LA.motion = { reduced, setSim, SPEC, pageIn, peekIn, peekOut, menuIn, menuOut, sheetIn, sheetOut, dialogIn, toggle, viewSwap, toastIn, toastOut, tagMorph };
})(window.LA);
