/* 시안 C 모션 연출 — “사람이 움직이는 잡지”.
   app.js의 render()가 DOM을 통째로 다시 만들기 때문에, 렌더 직전 화면을 capture()로 적어 두고
   렌더 직후 after()가 차이(화면·시트·울림·스위치·선택·목록·멤버 응답)를 찾아 그 부분만 움직인다.

   원칙
   - 공개된 것만 움직인다: 멤버 카드·트랙 핀의 서명(data-sig)은 화면에 보이는 값으로만 만들고,
     data-private 요소는 등장·갱신 어떤 모션도 하지 않는다. 지연(stagger)도 “움직이는 요소들” 안에서만 센다.
   - 트랙 핀은 거리와 무관한 같은 시간(정착 스프링, 넘침 0)으로 직선 이동하고 동시에 출발한다 — 속도·순서 비교가 생기지 않게.
   - 모션 줄이기면 엔진이 이동·튐을 버리고 140ms 페이드만 남긴다. */
(function () {
  'use strict';

  const M = window.LAMotion;
  const C = {};
  let api = null;
  const seen = new Map();   // data-mk → {sig, pos}
  let primed = false;
  let pending = null;       // 진행할 화면 전환 {kind, info, vt}
  let active = null;        // 진행 중인 View Transition
  let quiet = false;

  const frame = () => document.getElementById('frame');
  M.setScope(() => frame() || document);
  const rect = (el) => (el ? el.getBoundingClientRect() : null);
  const css = (name) => getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  const sigOf = (el) => (el.dataset.sig != null ? el.dataset.sig : el.textContent);

  C.init = function (a) { api = a; };
  C.quietOnce = function () { quiet = true; };

  function routeKeyIn(f) {
    if (!f) return null;
    const sc = f.querySelector('.screen');
    return sc ? 'app:' + sc.dataset.route : 'web';
  }

  /* ---------- 렌더 직전 기록 ---------- */
  C.capture = function () {
    const f = frame();
    const b = { routeKey: routeKeyIn(f), k: M.scaleOf(f), sw: {}, seg: {}, press: {}, flips: {}, sheet: null, sheetH: 0, ring: null, ringTime: null };
    if (!f) return b;
    f.querySelectorAll('.sw[data-k]').forEach((el) => {
      const cs = getComputedStyle(el.firstChild);
      b.sw[el.dataset.k] = { on: el.getAttribute('aria-checked'), bg: cs.backgroundColor, bd: cs.borderColor };
    });
    f.querySelectorAll('.seg[data-seg]').forEach((el) => {
      const c = el.querySelector('[aria-checked="true"]');
      if (c) b.seg[el.dataset.seg] = { k: c.dataset.k, r: rect(c), on: getComputedStyle(c).color, off: (el.querySelector('[aria-checked="false"]:not(:disabled)') ? getComputedStyle(el.querySelector('[aria-checked="false"]:not(:disabled)')).color : null) };
    });
    f.querySelectorAll('.chip[data-k], .day[data-k]').forEach((el) => { b.press[el.dataset.k] = isOn(el); });
    f.querySelectorAll('[data-flip]').forEach((el) => { b.flips[el.dataset.flip] = rect(el); });
    const sh = f.querySelector('.sheet');
    if (sh) { b.sheet = sh.dataset.sheet; b.sheetH = sh.offsetHeight; }
    const rg = f.querySelector('.ring');
    if (rg) b.ring = rg.dataset.ring;
    const rt = f.querySelector('[data-mk="ring-time"]');
    if (rt) { b.ringTime = rect(rt); b.ringTimeFs = parseFloat(getComputedStyle(rt).fontSize); }
    return b;
  };
  const isOn = (el) => el.getAttribute('aria-pressed') === 'true' || el.getAttribute('aria-checked') === 'true';

  /* ---------- 화면 전환 ----------
     kind: push | pop | tab | up | down | share | share-back | invite | invite-back | none */
  C.nav = function (kind, info, mutate, render) {
    info = info || {};
    const f = frame();
    if (f && kind === 'share') {
      const card = f.querySelector('[data-k="gc-' + info.gid + '"]');
      if (card) { info.card = rect(card); info.name = rect(card.querySelector('.gcard-name')); } else kind = 'push';
    }
    if (f && kind === 'invite') {
      const th = f.querySelector('[data-inv="' + info.id + '"] .req-thumb');
      if (th) info.thumb = rect(th); else kind = 'push';
    }
    if (f && kind === 'share-back' && !f.querySelector('.gd-head')) kind = 'pop';
    if (f && kind === 'invite-back' && !f.querySelector('.inv-hero')) kind = 'pop';
    const vt = kind !== 'none' && !!f && api.ui.view === 'app' && !M.reduced() && M.vtSupported();
    pending = { kind, info, vt };
    if (!vt) { mutate(); render(); return; }
    nameOld(kind, info, f);
    const job = pending;
    active = job;
    M.transition(kind, () => { pending = job; mutate(); render(); }, {
      vars: info.color ? { '--vt-c': info.color } : null,
      done: () => { if (active === job) active = null; clearNames(); }
    });
  };

  function setName(el, n) { if (el) el.style.setProperty('view-transition-name', n); }
  function clearNames() {
    document.querySelectorAll('#frame [style*="view-transition-name"]').forEach((el) => el.style.removeProperty('view-transition-name'));
  }
  function nameCard(f, gid) {
    const card = f.querySelector('[data-k="gc-' + gid + '"]');
    if (!card) return;
    setName(card, 'g-band');
    setName(card.querySelector('.gcard-name'), 'g-title');
    setName(card.querySelector('.gcard-top'), 'g-ctop');
    setName(card.querySelector('.gcard-bot'), 'g-cbot');
  }
  function nameHead(f) { setName(f.querySelector('.gd-head'), 'g-band'); setName(f.querySelector('.gd-title'), 'g-title'); }
  function nameOld(kind, info, f) {
    if (kind === 'share') nameCard(f, info.gid);
    if (kind === 'share-back') nameHead(f);
    if (kind === 'invite') setName(f.querySelector('[data-inv="' + info.id + '"] .req-thumb'), 'inv-art');
    if (kind === 'invite-back') setName(f.querySelector('.inv-hero'), 'inv-art');
  }
  function nameNew(job, f) {
    if (job.kind === 'share') nameHead(f);
    if (job.kind === 'share-back') nameCard(f, job.info.gid);
    if (job.kind === 'invite') setName(f.querySelector('.inv-hero'), 'inv-art');
    if (job.kind === 'invite-back') setName(f.querySelector('[data-inv="' + job.info.id + '"] .req-thumb'), 'inv-art');
  }

  /* View Transitions가 없거나(구형 브라우저) 쓰지 않을 때의 대체 경로(WAAPI) */
  function fallbackScreen(f, nav, k) {
    const sc = f.querySelector('.screen');
    if (!sc) return;
    if (M.reduced()) { M.once(sc, [{ opacity: 0 }, { opacity: 1 }], { duration: 140 }); return; }
    const sp = { spring: 'page' };
    switch (nav.kind) {
      case 'push': M.once(sc, [{ opacity: 0, transform: 'translateX(32px)' }, { opacity: 1, transform: 'none' }], sp); break;
      case 'pop': M.once(sc, [{ opacity: 0, transform: 'translateX(-32px)' }, { opacity: 1, transform: 'none' }], sp); break;
      case 'up': M.once(sc, [{ opacity: 0, transform: 'translateY(56px)' }, { opacity: 1, transform: 'none' }], { spring: 'sheet' }); break;
      case 'down': case 'tab': case 'share-back': case 'invite-back':
        M.once(sc, [{ opacity: 0 }, { opacity: 1 }], { duration: 220, easing: 'linear' }); break;
      case 'share': {
        const head = f.querySelector('.gd-head'), c = nav.info.card;
        if (head && c) {
          const h = rect(head);
          const ins = [(c.top - h.top) / k, (h.right - c.right) / k, Math.max(0, (h.bottom - c.bottom) / k), (c.left - h.left) / k].map((v) => Math.max(0, v).toFixed(1) + 'px');
          M.once(head, [{ clipPath: 'inset(' + ins.join(' ') + ' round 32px)' }, { clipPath: 'inset(0px 0px 0px 0px round 0px)' }], { spring: 'morph' });
        }
        flipFrom(f.querySelector('.gd-title'), nav.info.name, k, 'morph');
        const body = f.querySelector('.gd-body');
        if (body) M.once(body, [{ opacity: 0, transform: 'translateY(24px)' }, { opacity: 1, transform: 'none' }], { duration: 420, delay: 160 });
        break;
      }
      case 'invite': {
        const hero = f.querySelector('.inv-hero'), t = nav.info.thumb;
        if (hero && t) {
          const h = rect(hero);
          const ins = [(t.top - h.top) / k, (h.right - t.right) / k, (h.bottom - t.bottom) / k, (t.left - h.left) / k].map((v) => Math.max(0, v).toFixed(1) + 'px');
          M.once(hero, [{ clipPath: 'inset(' + ins.join(' ') + ' round 20px)' }, { clipPath: 'inset(0px 0px 0px 0px round 0px)' }], { spring: 'morph' });
        }
        const body = f.querySelector('.inv-body');
        if (body) M.once(body, [{ opacity: 0 }, { opacity: 1 }], { duration: 300, delay: 200 });
        break;
      }
      default: break;
    }
  }

  /* 이전 사각형(old, 화면 좌표)에서 현재 위치로 — 위치·크기 FLIP */
  function flipFrom(el, old, k, spring) {
    if (!el || !old) return null;
    const n = rect(el);
    if (!n.width || !n.height) return null;
    const s = old.height / n.height;
    const dx = (old.left - n.left) / k, dy = (old.top - n.top) / k;
    return M.once(el, [{ transformOrigin: '0 0', transform: 'translate(' + dx + 'px, ' + dy + 'px) scale(' + s + ')' }, { transformOrigin: '0 0', transform: 'none' }], { spring: spring || 'morph', reduce: 'none' });
  }

  /* ---------- 렌더 직후 ---------- */
  C.after = function (b) {
    const f = frame();
    const nav = pending; pending = null;
    M.resume();
    if (active && f) nameNew(active, f);
    if (!f || api.ui.view !== 'app') { quiet = false; return; }
    const k = M.scaleOf(f);
    const rk = routeKeyIn(f);
    const routeChanged = rk !== b.routeKey;
    const handled = new Set();
    if (routeChanged) entry(f, nav, k, handled);
    sheetMotion(f, b);
    ringMotion(f, b, k, handled);
    if (!routeChanged) { controls(f, b, k); flips(f, b, k); }
    sigs(f, routeChanged ? (nav && nav.vt ? 380 : 220) : 0, handled);
    const live = f.querySelector('.ring:not(.done)');
    if (live) M.watchLoop(live);
    quiet = false;
  };

  /* 새 화면 등장: 세리프 헤드라인은 줄 단위로, 시각 숫자만 글자 단위로(절제) */
  function entry(f, nav, k, handled) {
    const kind = nav ? nav.kind : 'none';
    const vt = nav && nav.vt;
    if (nav && !vt && kind !== 'none') fallbackScreen(f, nav, k);
    const d0 = vt ? (kind === 'tab' ? 70 : 150) : (kind === 'none' ? 0 : 60);
    if (kind === 'share' || kind === 'share-back' || kind === 'invite' || kind === 'invite-back') {
      if (kind === 'share') pinsIn(f, vt ? 420 : 300);
      return;
    }
    const title = f.querySelector('.scroll [data-title]');
    if (title) M.reveal(title, { mode: 'line', delay: d0, duration: 560 });
    const kick = f.querySelector('.scroll .top .kicker');
    if (kick) M.once(kick, [{ opacity: 0 }, { opacity: 1 }], { duration: 320, delay: d0 });
    const ht = f.querySelector('[data-mk="hero"] .hero-time');
    if (ht) { M.reveal('[data-mk="hero"] .hero-time', { delay: d0 + 120 }); handled.add('hero'); }
    const lists = f.querySelectorAll('.scroll .req-card, .scroll .gcards > li, .scroll .hday');
    Array.from(lists).slice(0, 4).forEach((el, i) => {
      M.once(el, [{ opacity: 0, transform: 'translateY(18px)' }, { opacity: 1, transform: 'none' }], { duration: 460, delay: d0 + 100 + i * 60 });
    });
    if (f.querySelector('.gd-head')) pinsIn(f, d0 + 200);
  }

  /* 트랙 핀: 제자리에서 동시에 나타남(이동 없음, 순서 없음) */
  function pinsIn(f, d) {
    f.querySelectorAll('.pins .pin').forEach((p) => {
      M.once(p, [{ opacity: 0, transform: 'translate(-50%, -20px) scale(.88)' }, { opacity: 1, transform: 'translate(-50%, -20px)' }], { spring: 'settle', delay: d });
    });
  }

  /* ---------- 시트 ---------- */
  function sheetMotion(f, b) {
    const sh = f.querySelector('.sheet');
    if (!sh) return;
    if (!b.sheet) {
      M.play('.sheet', [{ transform: 'translateY(100%)' }, { transform: 'none' }], { spring: 'sheet', reduce: [{ opacity: 0 }, { opacity: 1 }] });
      M.play('.sheet-layer .scrim', [{ opacity: 0 }, { opacity: 1 }], { duration: 260, easing: 'linear' });
      const t = sh.querySelector('.sheet-t');
      if (t) M.reveal(t, { mode: 'line', delay: 140, duration: 480 });
    } else if (b.sheet !== sh.dataset.sheet) {
      const dh = sh.offsetHeight - b.sheetH;
      if (dh > 4) M.play('.sheet', [{ transform: 'translateY(' + dh + 'px)' }, { transform: 'none' }], { spring: 'sheet', reduce: 'none' });
      Array.from(sh.children).forEach((c, i) => {
        if (i) M.once(c, [{ opacity: 0, transform: 'translateY(10px)' }, { opacity: 1, transform: 'none' }], { duration: 320, delay: 30 + i * 24 });
      });
    }
  }

  /* ---------- 울림 ---------- */
  function ringMotion(f, b, k, handled) {
    const rg = f.querySelector('.ring');
    if (!rg) return;
    const cur = rg.dataset.ring;
    if (cur === b.ring) return;
    rg.querySelectorAll('[data-mk]').forEach((el) => handled.add(el.dataset.mk));
    if (cur.indexOf('ring') === 0) ringIn(rg);
    else if (b.ring && b.ring.indexOf('ring') === 0) ringDone(rg, b, k, cur.split(':')[1]);
    else ringDone(rg, b, k, cur.split(':')[1]);
  }

  /* 그룹 색이 아래에서 차오르며 화면을 채우고(조수), 그 위로 시각·이름·사람·버튼이 차례로 앉는다 */
  function ringIn(rg) {
    M.play('.ring', [{ clipPath: 'circle(0% at 50% 100%)' }, { clipPath: 'circle(150% at 50% 100%)' }],
      { duration: 760, easing: M.EASE.tide, reduce: [{ opacity: 0 }, { opacity: 1 }] });
    const up = (sel, d, extra) => M.play(sel, [{ opacity: 0, transform: 'translateY(' + (extra || 14) + 'px)' }, { opacity: 1, transform: 'none' }], { duration: 520, delay: d });
    up('.ring .ring-top', 240, 6);
    M.reveal('.ring [data-mk="ring-time"]', { delay: 300, stagger: 52, duration: 700 });
    M.reveal('.ring .ring-name', { mode: 'line', delay: 440, duration: 560 });
    up('.ring .ring-desc', 500, 8);
    rg.querySelectorAll('.rs-i').forEach((el, i) => {
      M.play('.ring [data-mk="' + el.dataset.mk + '"]', [{ opacity: 0, transform: 'translateY(10px) scale(.92)' }, { opacity: 1, transform: 'none' }], { spring: 'settle', delay: 540 + i * 70 });
    });
    up('.ring .ring-social', 500, 10);
    up('.ring .ring-off', 520, 8);
    Array.from(rg.querySelectorAll('.ring-actions > *')).forEach((el, i) => {
      M.play('.ring .ring-actions > :nth-child(' + (i + 1) + ')', [{ opacity: 0, transform: 'translateY(28px)' }, { opacity: 1, transform: 'none' }], { spring: 'sheet', delay: 560 + i * 70 });
    });
  }

  /* 해제: 울리던 큰 시각이 그대로 줄어들어 결과 문장의 첫 단어가 된다. 스누즈: 다시 울릴 시각이 새로 올라온다. */
  function ringDone(rg, b, k, kind) {
    const dt = rg.querySelector('[data-mk="done-time"]');
    if (dt && b.ringTime && (kind === 'dismiss' || kind === 'test') && !M.reduced()) {
      const n = rect(dt);
      const s = b.ringTimeFs / parseFloat(getComputedStyle(dt).fontSize);
      const dx = (b.ringTime.left - n.left) / k;
      const dy = (b.ringTime.top + b.ringTime.height / 2 - n.top - (n.height * s) / 2) / k;
      M.play('[data-mk="done-time"]', [{ transformOrigin: '0 0', transform: 'translate(' + dx + 'px, ' + dy + 'px) scale(' + s + ')' }, { transformOrigin: '0 0', transform: 'none' }], { spring: 'morph', reduce: 'none' });
    } else if (dt) {
      M.reveal('[data-mk="done-time"]', { delay: 80, stagger: 52, duration: 700 });
    }
    M.reveal('.ring .done-rest', { mode: 'line', delay: 200, duration: 520 });
    rg.querySelectorAll('.done-lines [data-mk]').forEach((el, i) => {
      M.play('.ring [data-mk="' + el.dataset.mk + '"]', [{ opacity: 0, transform: 'translateY(10px)' }, { opacity: 1, transform: 'none' }], { duration: 460, delay: 300 + i * 80 });
    });
    Array.from(rg.querySelectorAll('.ring-actions > *')).forEach((el, i) => {
      M.play('.ring .ring-actions > :nth-child(' + (i + 1) + ')', [{ opacity: 0, transform: 'translateY(22px)' }, { opacity: 1, transform: 'none' }], { spring: 'sheet', delay: 380 + i * 70 });
    });
  }

  /* 울림 닫기: 그룹 색이 아래로 빠져나간다(등장의 역방향). 고스트라 바로 다음 화면이 동작한다. */
  C.ringOut = function (radius) {
    const rg = document.querySelector('#frame .ring');
    if (!rg) return;
    M.ghost(rg, (g) => [M.animate(g, [{ clipPath: 'circle(150% at 50% 100%)' }, { clipPath: 'circle(0% at 50% 100%)' }],
      { duration: 560, easing: 'cubic-bezier(.55, 0, .35, 1)', fill: 'forwards', reduce: [{ opacity: 1 }, { opacity: 0 }] })], { clip: radius });
  };

  C.sheetOut = function (radius) {
    const layer = document.querySelector('#frame .sheet-layer');
    if (!layer) return;
    M.ghost(layer, (g) => [
      M.animate(g.querySelector('.scrim'), [{ opacity: 1 }, { opacity: 0 }], { duration: 240, easing: 'linear', fill: 'forwards' }),
      M.animate(g.querySelector('.sheet'), [{ transform: 'none' }, { transform: 'translateY(100%)' }], { duration: 280, easing: M.EASE.in, fill: 'forwards', reduce: [{ opacity: 1 }, { opacity: 0 }] })
    ], { clip: radius });
  };

  /* 목록에서 빠지는 카드(받은 초대 “나중에”): 고스트가 왼쪽으로 물러나고, 아래 카드는 FLIP으로 올라온다 */
  C.cardOut = function (el) {
    M.ghost(el, (g) => [M.animate(g, [{ opacity: 1, transform: 'none' }, { opacity: 0, transform: 'translateX(-32px) scale(.97)' }], { duration: 300, easing: M.EASE.in, fill: 'forwards' })]);
  };

  /* ---------- 스위치·세그먼트·칩 ---------- */
  function controls(f, b, k) {
    f.querySelectorAll('.sw[data-k]').forEach((el) => {
      const o = b.sw[el.dataset.k];
      if (!o || o.on === el.getAttribute('aria-checked')) return;
      const on = el.getAttribute('aria-checked') === 'true';
      const tr = el.firstChild, th = tr.firstChild;
      M.once(th, [{ transform: on ? 'translateX(-20px) scale(.84)' : 'translateX(20px) scale(1.2)' }, { transform: 'none' }], { spring: 'toggle', reduce: 'none' });
      const cs = getComputedStyle(tr);
      const fr = [{ backgroundColor: o.bg, borderColor: o.bd }, { backgroundColor: cs.backgroundColor, borderColor: cs.borderColor }];
      M.once(tr, fr, { duration: 220, easing: 'linear', reduce: fr });
    });
    f.querySelectorAll('.seg[data-seg]').forEach((sg) => {
      const o = b.seg[sg.dataset.seg];
      const c = sg.querySelector('[aria-checked="true"]');
      if (!o || !c || o.k === c.dataset.k || !o.r) return;
      if (M.reduced()) { M.once(c, [{ opacity: 0.4 }, { opacity: 1 }], { duration: 140 }); return; }
      const n = rect(c);
      const ind = document.createElement('span');
      ind.className = 'seg-ind';
      ind.setAttribute('aria-hidden', 'true');
      ind.style.cssText = 'left:' + c.offsetLeft + 'px;top:' + c.offsetTop + 'px;width:' + c.offsetWidth + 'px;height:' + c.offsetHeight + 'px;border-radius:' + getComputedStyle(c).borderRadius;
      sg.prepend(ind);
      sg.classList.add('seg-moving');
      const a = M.animate(ind, [{ transform: 'translateX(' + ((o.r.left - n.left) / k) + 'px) scaleX(' + (o.r.width / n.width) + ')' }, { transform: 'none' }], { spring: 'toggle', fill: 'none' });
      const prev = sg.querySelector('[data-k="' + CSS.escape(o.k) + '"]');
      if (o.off) M.once(c, [{ color: o.off }, { color: getComputedStyle(c).color }], { spring: 'toggle' });
      if (prev && o.on) M.once(prev, [{ color: o.on }, { color: getComputedStyle(prev).color }], { spring: 'toggle' });
      const done = () => { ind.remove(); sg.classList.remove('seg-moving'); };
      if (a) a.finished.then(done, done); else done();
    });
    f.querySelectorAll('.chip[data-k], .day[data-k]').forEach((el) => {
      if (b.press[el.dataset.k] === false && isOn(el)) {
        M.once(el.querySelector('.chip-p') || el, [{ transform: 'scale(.86)' }, { transform: 'none' }], { spring: 'ink', reduce: 'none' });
      }
    });
  }

  /* ---------- 같은 화면 안 위치 변화(FLIP) ---------- */
  function flips(f, b, k) {
    if (M.vtRunning()) return;
    f.querySelectorAll('[data-flip]').forEach((el) => {
      const o = b.flips[el.dataset.flip];
      if (!o) return;
      const n = rect(el);
      const dx = (o.left - n.left) / k, dy = (o.top - n.top) / k;
      if (Math.abs(dx) < 1 && Math.abs(dy) < 1) return;
      M.once(el, [{ transform: 'translate(' + dx + 'px, ' + dy + 'px)' }, { transform: 'none' }], { spring: 'page', reduce: 'none' });
    });
  }

  /* ---------- 공개된 응답·목록 변화 ---------- */
  const STAGGER = { card: 90, pin: 0, rs: 60, line: 60, badge: 0, row: 50, hist: 70, hero: 0 };

  const UPD = {
    /* 문장형 멤버 카드: 질감 사진이 번져 들어오고, 상태 문장은 왼쪽부터 써 내려가고, 아바타는 제자리에 내려앉는다 */
    card(el, prev, d) {
      if (M.reduced()) { M.once(el, [{ opacity: 0.35 }, { opacity: 1 }], { duration: 140 }); return; }
      const img = el.querySelector('.mcard-img'), scrim = el.querySelector('.mcard-scrim');
      if (img) M.once(img, [{ opacity: 0, transform: 'scale(1.08)' }, { opacity: 0.92, transform: 'none' }], { duration: 1100, delay: d });
      if (scrim) M.once(scrim, [{ opacity: 0 }, { opacity: 1 }], { duration: 500, delay: d });
      const kick = el.querySelector('.mcard-kick');
      if (kick) M.once(kick, [{ opacity: 0, transform: 'translateY(4px)' }, { opacity: 1, transform: 'none' }], { duration: 360, delay: d + 60 });
      const st = el.querySelector('.mcard-state');
      if (st) M.once(st, [{ clipPath: 'inset(-12% 100% -12% 0)', opacity: 0.2 }, { clipPath: 'inset(-12% -6% -12% 0)', opacity: 1 }], { duration: 720, delay: d + 140, easing: M.EASE.write });
      const av = el.querySelector(':scope > .av');
      if (av) M.once(av, [{ opacity: 0.5, transform: 'translateY(-10px) scale(.9)' }, { opacity: 1, transform: 'none' }], { spring: 'settle', delay: d + 80 });
    },
    /* 트랙 핀: 이전 자리에서 새 자리로 직선 이동. 거리와 무관하게 같은 시간, 넘침 없음, 이름표는 도착 뒤에 */
    pin(el, prev, d) {
      if (M.reduced()) { M.once(el, [{ opacity: 0.3 }, { opacity: 1 }], { duration: 140 }); return; }
      const box = el.parentElement;
      const p0 = (prev.pos || '').split(','), p1 = (el.dataset.pos || '').split(',');
      const dx = (+p0[0] - +p1[0]) / 100 * box.offsetWidth, dy = (+p0[1] - +p1[1]) / 100 * box.offsetHeight;
      const label = el.querySelector('.pin-l'), av = el.querySelector('.av');
      if (!prev.pos || isNaN(dx) || (Math.abs(dx) < 1 && Math.abs(dy) < 1)) {
        if (av) M.once(av, [{ transform: 'scale(.9)' }, { transform: 'none' }], { spring: 'settle', delay: d });
        if (label) M.once(label, [{ opacity: 0 }, { opacity: 1 }], { duration: 360, delay: d });
        return;
      }
      M.once(el, [{ transform: 'translate(calc(-50% + ' + dx + 'px), calc(-20px + ' + dy + 'px))' }, { transform: 'translate(-50%, -20px)' }], { spring: 'settle', delay: d });
      if (label) M.once(label, [{ opacity: 0 }, { opacity: 0, offset: 0.55 }, { opacity: 1 }], { duration: M.SPR.settle.duration, delay: d, easing: 'linear' });
    },
    rs(el, prev, d) {
      const av = el.querySelector('.av'), w = el.querySelector('.rs-w');
      if (av) M.once(av, [{ opacity: 0.5, transform: 'scale(.9)' }, { opacity: 1, transform: 'none' }], { spring: 'settle', delay: d });
      if (w) M.once(w, [{ opacity: 0, transform: 'translateY(6px)' }, { opacity: 1, transform: 'none' }], { duration: 360, delay: d + 80 });
    },
    line(el, prev, d) { M.once(el, [{ opacity: 0, transform: 'translateY(6px)' }, { opacity: 1, transform: 'none' }], { duration: 420, delay: d }); },
    badge(el, prev, d) {
      el.querySelectorAll('.badge').forEach((x, i) => M.once(x, [{ opacity: 0, transform: 'scale(.82)' }, { opacity: 1, transform: 'none' }], { spring: 'ink', delay: d + i * 40 }));
    },
    hero(el, prev, d) {
      M.reveal('[data-mk="hero"] .hero-time', { delay: d });
      const ln = el.querySelector('.hero-line');
      if (ln) M.once(ln, [{ opacity: 0, transform: 'translateY(8px)' }, { opacity: 1, transform: 'none' }], { duration: 420, delay: d + 160 });
    }
  };
  const ENTER = {
    /* 새 알람 행: 올라오며 잠깐 종이색으로 표시되고 시각 숫자가 올라온다 */
    row(el, d) {
      M.once(el, [{ opacity: 0, transform: 'translateY(14px)' }, { opacity: 1, transform: 'none' }], { duration: 480, delay: d });
      const row = el.querySelector('.arow');
      const bg = css('--surface-2');
      if (row && bg) M.once(row, [{ backgroundColor: bg }, { backgroundColor: 'rgba(0,0,0,0)' }], { duration: 1600, delay: d + 300, easing: 'linear', reduce: 'none' });
      const t = el.querySelector('.arow-time');
      if (t) M.reveal(t, { delay: d + 80 });
    },
    /* 새 기록: 위에서 내려앉고 상태 띠가 그어진 뒤 문장이 써진다 */
    hist(el, d) {
      M.once(el, [{ opacity: 0, transform: 'translateY(-12px)' }, { opacity: 1, transform: 'none' }], { duration: 480, delay: d });
      const it = el.querySelector('.hitem');
      if (it && !M.reduced()) {
        try { it.animate([{ transform: 'scaleY(0)' }, { transform: 'none' }], { duration: 520 / M.rate, delay: (d + 120) / M.rate, easing: M.EASE.out, fill: 'backwards', pseudoElement: '::before' }); } catch (e) { /* 의사 요소 미지원 */ }
        const ln = it.querySelector('.hitem-line');
        if (ln) M.once(ln, [{ clipPath: 'inset(-10% 100% -10% 0)' }, { clipPath: 'inset(-10% -4% -10% 0)' }], { duration: 760, delay: d + 200, easing: M.EASE.write, reduce: 'none' });
      }
    },
    pin(el, d) { M.once(el, [{ opacity: 0, transform: 'translate(-50%, -20px) scale(.86)' }, { opacity: 1, transform: 'translate(-50%, -20px)' }], { spring: 'settle', delay: d }); },
    line(el, d) { UPD.line(el, null, d); },
    badge(el, d) { UPD.badge(el, null, d); }
  };

  function sigs(f, delay, handled) {
    const count = {};
    f.querySelectorAll('[data-mk]').forEach((el) => {
      const key = el.dataset.mk;
      const sig = sigOf(el);
      const prev = seen.get(key);
      seen.set(key, { sig, pos: el.dataset.pos || null });
      if (quiet || !primed || handled.has(key) || el.hasAttribute('data-private')) return;
      const mu = el.dataset.mu;
      if (!mu) return;
      const n = count[mu] || 0;
      const d = delay + Math.min(n, 4) * (STAGGER[mu] || 0);
      if (prev && prev.sig !== sig && UPD[mu]) { UPD[mu](el, prev, d); count[mu] = n + 1; }
      else if (!prev && ENTER[mu]) { ENTER[mu](el, d); count[mu] = n + 1; }
    });
  }

  /* 화면에 그려 본 적 없는 화면(예: 아직 안 연 그룹 상세)도 “본 것”으로 시작하도록, 분리된 DOM에서 서명을 미리 거둔다 */
  C.prime = function (els) {
    seen.clear();
    els.forEach((el) => { if (el) el.querySelectorAll('[data-mk]').forEach((x) => seen.set(x.dataset.mk, { sig: sigOf(x), pos: x.dataset.pos || null })); });
    primed = true;
  };

  C.debug = () => ({ seen: seen.size, primed, active: !!active });
  window.LAChoreo = C;
})();
