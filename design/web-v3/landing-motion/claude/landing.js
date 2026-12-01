/* Larmu landing motion prototype. One classic script, no library, no inline code (CSP script-src 'self', style-src 'self':
   styles change only through the CSSOM). Capture switches: ?t=<ms> freezes the hero at that point of its cycle, ?still
   settles every section, ?theme=light|dark, ?lang=en. */
(() => {
  'use strict';

  const root = document.documentElement;
  const params = new URLSearchParams(location.search);
  const reduceMQ = matchMedia('(prefers-reduced-motion: reduce)');
  const darkMQ = matchMedia('(prefers-color-scheme: dark)');
  const fineMQ = matchMedia('(hover: hover) and (pointer: fine)');
  const freezeAt = params.has('t') ? Math.max(0, Number(params.get('t')) || 0) : null;
  const still = params.has('still') || freezeAt !== null;
  const animated = () => !reduceMQ.matches && !still;

  /* ---------- Words (the production strings, ui-contract web.site.*) ---------- */
  const SITE = 'https://larmu.app';
  const WORDS = {
    ko: {
      title: 'Larmu - 그룹 알람', skip: '본문으로 건너뛰기', langSwitch: 'English', login: '로그인', dark: '어두운 화면',
      h1: ['그룹 알람 시간을', '함께', '정하세요'],
      lead: '웹에서 일정을 관리하고 Android에서 알람을 받아요.', start: '웹에서 일정 관리',
      webAlt: '그룹 알람의 이름, 시각, 다음 울림을 보여 주는 웹 일정 목록',
      joinTitle: '받을 알람만 켜세요', s1: 'Android에서 그룹을 만들고 초대 링크를 보내세요.', s2: '가입한 멤버는 받을 알람을 직접 켜요.',
      joinAlt: '가족 아침 식사 알람과 참여 스위치가 있는 그룹 화면',
      androidTitle: 'Android에서 알람 받기', androidShort: '비공개 테스트 중이에요.', support: '지원',
      footLabel: '사이트 안내', terms: '이용약관', privacy: '개인정보처리방침',
      status: { off: '꺼짐', saved: '서버 저장', delivered: '전달됨', applied: '적용됨' },
    },
    en: {
      title: 'Larmu - Group alarms', skip: 'Skip to main content', langSwitch: '한국어', login: 'Sign in', dark: 'Dark mode',
      h1: ['Set a', 'shared', 'alarm time'],
      lead: 'Manage schedules on the web and get alarms on Android.', start: 'Manage schedules',
      webAlt: 'Web schedule showing group alarm names, times and upcoming alarms',
      joinTitle: 'Choose which alarms to receive', s1: 'Create a group on Android and send an invite link.',
      s2: 'After joining, members turn on the alarms they want.',
      joinAlt: 'Group screen showing the Family breakfast alarm and its participation switch',
      androidTitle: 'Get alarms on Android', androidShort: 'The Android app is in closed testing.', support: 'Support',
      footLabel: 'Site links', terms: 'Terms', privacy: 'Privacy',
      status: { off: 'Off', saved: 'Saved', delivered: 'Delivered', applied: 'Applied' },
    },
  };
  let lang = params.get('lang') === 'en' ? 'en' : 'ko';
  const words = () => WORDS[lang];

  function href(key) {
    const prefix = lang === 'en' ? '/en' : '';
    if (key === 'login') return `${SITE}/login?lang=${lang}`;
    return `${SITE}${prefix}/${key}/`;
  }

  function setTitle() {
    const [a, b, c] = words().h1;
    const h1 = document.getElementById('hero-title');
    const line1 = document.createElement('span');
    line1.className = 'h-line';
    line1.textContent = a;
    const line2 = document.createElement('span');
    line2.className = 'h-line dawn';
    const liftWord = document.createElement('span');
    liftWord.className = 'lift';
    liftWord.textContent = b;
    const rest = document.createElement('span');
    rest.textContent = c;
    line2.append(liftWord, ' ', rest);
    h1.replaceChildren(line1, ' ', line2);
  }

  function applyLang(first) {
    const w = words();
    root.lang = lang;
    document.title = w.title;
    if (!first || lang !== 'ko') setTitle();
    document.querySelectorAll('[data-t]').forEach((el) => { el.textContent = w[el.dataset.t]; });
    document.querySelectorAll('[data-t-alt]').forEach((el) => { el.alt = w[el.dataset.tAlt]; });
    document.querySelectorAll('[data-t-label]').forEach((el) => { el.setAttribute('aria-label', w[el.dataset.tLabel]); });
    document.querySelectorAll('[data-href]').forEach((el) => { el.href = href(el.dataset.href); });
    const other = lang === 'ko' ? 'en' : 'ko';
    langBtn.lang = other;
    document.querySelectorAll('[data-img]').forEach((el) => {
      const name = el.dataset.img;
      const base = { sched: 640, schedm: 390, join: 300 }[name];
      const set = `assets/${name}-${lang}-${base}.webp 1x, assets/${name}-${lang}-${base * 2}.webp 2x`;
      el.srcset = set;
      if (el.tagName === 'IMG') el.src = `assets/${name}-${lang}-${base}.webp`;
      if (name === 'schedm') el.height = lang === 'en' ? 512 : 474;
    });
    demo.setState(demo.state, true);
    hero.relayout();
  }

  /* ---------- Theme: the system's until the header button picks one ---------- */
  let themePick = params.get('theme') === 'dark' || params.get('theme') === 'light' ? params.get('theme') : null;
  const isDark = () => (themePick ? themePick === 'dark' : darkMQ.matches);
  const themeBtn = document.querySelector('.theme-btn');
  const langBtn = document.querySelector('.lang-btn');

  function applyTheme() {
    if (themePick) root.dataset.theme = themePick; else delete root.dataset.theme;
    root.toggleAttribute('data-dark', isDark());
    themeBtn.setAttribute('aria-pressed', String(isDark()));
    hero.setTheme(isDark());
  }

  /* ---------- Hero: the dial, the members' lights, the sun ---------- */
  const hero = (() => {
    const section = document.querySelector('.hero');
    const canvas = section.querySelector('.field');
    const ctx = canvas.getContext('2d');
    const fig = section.querySelector('.shot-web');
    const textBox = section.querySelector('.hero-text');
    const sunWrap = section.querySelector('.sun-wrap');
    const flare = section.querySelector('.sun-flare');
    const ringRow = section.querySelector('.ring-row');

    // One cycle: the dial fills from 12 o'clock for FILL ms, everyone rings together, then the lights drift apart again.
    const CYCLE = 11000;
    const FILL = 7600;
    const TICKS = 60;
    const START = 4300; // the first ring comes 3.3 s after the page opens
    const STILL_T = FILL + 1700; // reduced motion: the calm moment after a ring

    const PALETTE = {
      light: { label: '122,55,16', tick: 'rgba(33,29,25,.13)', lit: [194, 103, 63], wave: [194, 103, 63], core: [226, 134, 92], coreA0: .18, coreA: .62, halo: [255, 190, 140], haloA: .5 },
      dark: { label: '255,211,176', tick: 'rgba(245,246,247,.13)', lit: [255, 211, 176], wave: [255, 211, 176], core: [255, 222, 196], coreA0: .25, coreA: .75, halo: [255, 178, 132], haloA: .5 },
    };
    let pal = PALETTE.light;
    let sprite = null;

    let boxTop = 0, boxH = 0;
    let W = 0, H = 0, dpr = 1, cx = 0, cy = 0, R = 0, narrow = false, textRect = null, cardRect = null;
    let dots = [];
    const ripples = [];
    let clock = 0; // ms of scene time; stops while paused
    let lastNow = null;
    let raf = 0;
    let visible = true;
    let pointer = null; // {x, y} inside the hero, fine pointers only
    let sunPX = 0, sunPY = 0;
    let lastWrites = { dawn: '', lift: '', row: '', flare: '', sun: '' };
    let dawnEl = null, liftEl = null;
    let labelFont = 'sans-serif';

    // Deterministic randomness: the same lights on every load, so captures repeat.
    function rng(seed) {
      return () => {
        seed |= 0; seed = (seed + 0x6D2B79F5) | 0;
        let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
        t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
        return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
      };
    }
    const clamp = (v, a = 0, b = 1) => Math.min(b, Math.max(a, v));
    const smooth = (a, b, v) => { const x = clamp((v - a) / (b - a)); return x * x * (3 - 2 * x); };
    const easeOut = (x) => 1 - Math.pow(1 - clamp(x), 3);

    function makeSprite() {
      const s = document.createElement('canvas');
      s.width = s.height = 64;
      const g = s.getContext('2d');
      const grad = g.createRadialGradient(32, 32, 0, 32, 32, 32);
      const [r, gg, b] = pal.halo;
      grad.addColorStop(0, `rgba(${r},${gg},${b},${pal.haloA})`);
      grad.addColorStop(.35, `rgba(${r},${gg},${b},${pal.haloA * .45})`);
      grad.addColorStop(1, `rgba(${r},${gg},${b},0)`);
      g.fillStyle = grad;
      g.fillRect(0, 0, 64, 64);
      sprite = s;
    }

    function layout() {
      const hr = section.getBoundingClientRect();
      W = hr.width; H = hr.height;
      if (!W || !H) return;
      narrow = W < 768;
      labelFont = getComputedStyle(document.body).fontFamily;
      dpr = Math.min(window.devicePixelRatio || 1, 2);
      const fr = fig.getBoundingClientRect();
      const tr = textBox.getBoundingClientRect();
      const fx = fr.left - hr.left, fy = fr.top - hr.top;
      cardRect = { l: fx - 6, t: fy - 6, r: fx + fr.width + 6, b: fy + fr.height + 6 };
      textRect = { l: tr.left - hr.left - 28, t: tr.top - hr.top - 28, r: tr.right - hr.left + 28, b: tr.bottom - hr.top + 20 };
      if (narrow) {
        // Phone width: the dial sits on the schedule's top edge; its upper arc fills the space above the schedule.
        cx = fx + fr.width / 2;
        cy = fy + fr.height * 0.2;
        R = Math.min(W * 0.45, 186);
      } else {
        cx = fx + fr.width / 2;
        cy = fy + fr.height / 2;
        R = Math.hypot(fr.width / 2, fr.height / 2) + 26;
        R = Math.max(Math.min(R, cy - 18, H - cy - 18), fr.width / 2 + 8);
      }
      // Phone width: the canvas covers only the band around the dial's upper arc (about half the hero), so fewer pixels
      // are cleared and composited each frame. Wide: the whole hero.
      boxTop = narrow ? Math.max(0, Math.floor(cy - R * 1.55)) : 0;
      boxH = (narrow ? Math.min(H, Math.ceil(cy + R + 24)) : H) - boxTop;
      canvas.style.top = `${boxTop}px`;
      canvas.style.height = `${boxH}px`;
      canvas.width = Math.round(W * dpr);
      canvas.height = Math.round(boxH * dpr);
      const sunSize = narrow ? Math.max(W * 1.5, 560) : R * 2.7;
      section.style.setProperty('--sun-x', `${cx}px`);
      section.style.setProperty('--sun-y', `${narrow ? cy + 30 : cy + R * 0.62}px`);
      section.style.setProperty('--sun-size', `${sunSize}px`);
      placeDots();
    }

    function placeDots() {
      const rand = rng(7301);
      const want = narrow ? 14 : 30;
      dots = [];
      const inside = (x, y, r) => x > r.l && x < r.r && y > r.t && y < r.b;
      for (let tries = 0; dots.length < want && tries < 2400; tries++) {
        const a = rand() * Math.PI * 2;
        const rr = R * (1.07 + rand() * (narrow ? 0.38 : 0.46));
        const x = cx + Math.cos(a) * rr, y = cy + Math.sin(a) * rr;
        const size = 1.3 + rand() * 1.4, w = 2 * Math.PI * (0.16 + rand() * 0.3), ph = rand() * Math.PI * 2;
        const da = 3 + rand() * 7, df = 0.04 + rand() * 0.07, dp = rand() * Math.PI * 2;
        if (x < 10 || x > W - 10 || y < boxTop + 10 || y > boxTop + boxH - 10) continue;
        if (inside(x, y, textRect) || inside(x, y, cardRect)) continue;
        if (dots.some((d) => Math.hypot(d.bx - x, d.by - y) < 34)) continue;
        dots.push({ a, rr, bx: x, by: y, size, w, ph, da, df, dp, ox: 0, oy: 0, kick: 0 });
      }
    }

    // The state of the scene at cycle time tc (ms) and scene clock c (ms): everything drawn and written comes from here.
    function state(tc) {
      const p = clamp(tc / FILL);
      const ra = tc >= FILL ? tc - FILL : -1; // time since the ring
      const sync = tc < FILL ? smooth(2600, FILL, tc) : 1 - smooth(FILL, FILL + 2600, tc);
      const warm = tc < FILL ? 0.08 + 0.92 * Math.pow(smooth(0, FILL, tc), 1.25) : 1 - 0.92 * smooth(FILL + 500, CYCLE, tc);
      const flash = ra >= 0 ? Math.exp(-ra / 420) : 0;
      return { tc, p, ra, sync, warm, flash };
    }

    function eraseRect(x0, y0, x1, y1, f) {
      ctx.save();
      ctx.globalCompositeOperation = 'destination-out';
      ctx.fillStyle = '#000';
      ctx.fillRect(x0, y0, x1 - x0, y1 - y0);
      const fade = (g) => { g.addColorStop(0, '#000'); g.addColorStop(1, 'rgba(0,0,0,0)'); return g; };
      const edge = (ax, ay, bx, by, x, y, w, h) => { ctx.fillStyle = fade(ctx.createLinearGradient(ax, ay, bx, by)); ctx.fillRect(x, y, w, h); };
      edge(x0, 0, x0 - f, 0, x0 - f, y0, f, y1 - y0);
      edge(x1, 0, x1 + f, 0, x1, y0, f, y1 - y0);
      edge(0, y0, 0, y0 - f, x0, y0 - f, x1 - x0, f);
      edge(0, y1, 0, y1 + f, x0, y1, x1 - x0, f);
      for (const [x, y, qx, qy] of [[x0, y0, x0 - f, y0 - f], [x1, y0, x1, y0 - f], [x0, y1, x0 - f, y1], [x1, y1, x1, y1]]) {
        ctx.fillStyle = fade(ctx.createRadialGradient(x, y, 0, x, y, f));
        ctx.fillRect(qx, qy, f, f);
      }
      ctx.restore();
    }

    function draw(s, c, dt) {
      ctx.setTransform(dpr, 0, 0, dpr, 0, -boxTop * dpr);
      ctx.clearRect(0, boxTop, W, boxH);

      // The ring: two thin waves leave the dial at the same moment.
      const [wr, wg, wb] = pal.wave;
      let waves = false;
      const reach = Math.max(W, H) * 0.95;
      for (const delay of [0, 240]) {
        const age = s.ra - delay;
        if (age < 0 || age > 1700) continue;
        waves = true;
        const k = age / 1700;
        ctx.strokeStyle = `rgba(${wr},${wg},${wb},${0.5 * Math.pow(1 - k, 2)})`;
        ctx.lineWidth = 1.6;
        ctx.beginPath();
        ctx.arc(cx, cy, R + easeOut(k) * (reach - R), 0, Math.PI * 2);
        ctx.stroke();
      }
      // Taps: a local wave that wakes each light it passes.
      for (let i = ripples.length - 1; i >= 0; i--) {
        const rp = ripples[i];
        const age = c - rp.t0;
        if (age > 1400) { ripples.splice(i, 1); continue; }
        waves = true;
        const k = age / 1400, rad = easeOut(k) * 420;
        ctx.strokeStyle = `rgba(${wr},${wg},${wb},${0.45 * Math.pow(1 - k, 2)})`;
        ctx.lineWidth = 1.4;
        ctx.beginPath();
        ctx.arc(rp.x, rp.y, rad, 0, Math.PI * 2);
        ctx.stroke();
        for (const d of dots) if (Math.abs(Math.hypot(d.bx - rp.x, d.by - rp.y) - rad) < 16) d.kick = 1;
      }
      // Waves fade out over the title, lead and button (a feathered erase), so the text never has a line through it.
      if (waves) eraseRect(textRect.l, textRect.t, textRect.r, textRect.b, 40);

      // The dial: 60 ticks, dim; the filled part lit, its head a small sun travelling round to 12 o'clock.
      const longT = narrow ? 11 : 14, shortT = narrow ? 6 : 7;
      ctx.lineCap = 'round';
      ctx.strokeStyle = pal.tick;
      ctx.lineWidth = 1.5;
      ctx.beginPath();
      for (let k = 0; k < TICKS; k++) {
        const th = -Math.PI / 2 + (k / TICKS) * Math.PI * 2, len = k % 5 === 0 ? longT : shortT;
        const co = Math.cos(th), si = Math.sin(th);
        ctx.moveTo(cx + co * (R - len), cy + si * (R - len));
        ctx.lineTo(cx + co * R, cy + si * R);
      }
      ctx.stroke();

      const [lr, lg, lb] = pal.lit;
      const head = s.p * TICKS;
      const settle = s.ra >= 0 ? 1 - smooth(900, 2600, s.ra) : 1;
      for (let k = 0; k < TICKS; k++) {
        let lit = s.ra >= 0 ? settle : clamp((head - k) / 2);
        if (s.ra < 0 && s.tc < 300) lit *= s.tc / 300;
        const boost = s.flash * 0.5;
        const alpha = clamp(lit * 0.78 + (lit > 0 ? boost : 0));
        if (alpha < 0.01) continue;
        const th = -Math.PI / 2 + (k / TICKS) * Math.PI * 2, len = k % 5 === 0 ? longT : shortT;
        const co = Math.cos(th), si = Math.sin(th);
        ctx.strokeStyle = `rgba(${lr},${lg},${lb},${alpha})`;
        ctx.lineWidth = k % 5 === 0 ? 2.2 : 1.7;
        ctx.beginPath();
        ctx.moveTo(cx + co * (R - len), cy + si * (R - len));
        ctx.lineTo(cx + co * R, cy + si * R);
        ctx.stroke();
      }
      // 07:30 under the 12 o'clock tick: the time the dial is counting to, brighter as it nears and when it rings.
      const near = s.ra >= 0 ? settle : smooth(0.6, 1, s.p);
      ctx.font = `600 ${narrow ? 12 : 13}px ${labelFont}`;
      ctx.textAlign = 'center';
      ctx.textBaseline = 'top';
      ctx.fillStyle = `rgba(${pal.label},${(0.42 + 0.5 * Math.max(near, s.flash)).toFixed(3)})`;
      ctx.fillText('07:30', cx, cy - R + longT + 8);
      if (s.ra < 0 && s.p > 0.002) {
        const th = -Math.PI / 2 + s.p * Math.PI * 2;
        const hx = cx + Math.cos(th) * (R - longT / 2), hy = cy + Math.sin(th) * (R - longT / 2);
        const hs = narrow ? 34 : 44;
        ctx.globalAlpha = 0.9 * clamp(s.tc / 400);
        ctx.drawImage(sprite, hx - hs / 2, hy - hs / 2, hs, hs);
        ctx.globalAlpha = 1;
      }


      // The members' lights: each twinkles on its own; as the ring nears they pulse together and gather to the dial.
      const [or, og, ob] = pal.core;
      const syncWave = 0.5 + 0.5 * Math.cos(((s.tc - FILL) / 1000) * Math.PI * 1.5);
      const spring = dt ? 1 - Math.exp(-dt / 110) : 1;
      for (const d of dots) {
        const free = 0.5 + 0.5 * Math.sin((c / 1000) * d.w + d.ph);
        const bFree = 0.22 + 0.6 * free * free;
        const bSync = 0.22 + 0.78 * Math.pow(syncWave, 3);
        d.kick = dt ? d.kick * Math.exp(-dt / 380) : 0;
        const b = Math.max(bFree + (bSync - bFree) * s.sync, s.flash, d.kick);
        const gather = s.sync * 0.55;
        const rr = d.rr + (R * 1.09 - d.rr) * gather;
        const t = (c / 1000) * d.df * Math.PI * 2 + d.dp;
        let x = cx + Math.cos(d.a) * rr + Math.sin(t) * d.da;
        let y = cy + Math.sin(d.a) * rr + Math.cos(t * 0.8) * d.da;
        let tx = 0, ty = 0;
        if (pointer) {
          const dx = x - pointer.x, dy = y - pointer.y, dist = Math.hypot(dx, dy);
          if (dist < 140 && dist > 0.1) { const f = Math.pow(1 - dist / 140, 2) * 34; tx = (dx / dist) * f; ty = (dy / dist) * f; }
        }
        d.ox += (tx - d.ox) * spring; d.oy += (ty - d.oy) * spring;
        x += d.ox; y += d.oy;
        const size = d.size * (1 + 0.75 * Math.max(s.flash, d.kick * 0.8));
        const hs = size * 7.5;
        ctx.globalAlpha = clamp(b);
        ctx.drawImage(sprite, x - hs / 2, y - hs / 2, hs, hs);
        ctx.fillStyle = `rgba(${or},${og},${ob},${clamp(pal.coreA0 + b * pal.coreA)})`;
        ctx.beginPath();
        ctx.arc(x, y, size, 0, Math.PI * 2);
        ctx.fill();
      }
      ctx.globalAlpha = 1;
    }

    // The page around the canvas, all transform or opacity, written only when it changes.
    function write(s, c) {
      const dawn = `${(8 + 92 * s.warm).toFixed(1)}%`;
      if (dawn !== lastWrites.dawn && dawnEl) { dawnEl.style.setProperty('--dawn', dawn); lastWrites.dawn = dawn; }
      let lift = 0;
      if (s.ra >= 0 && s.ra < 900) lift = -0.14 * Math.sin(Math.PI * Math.min(1, s.ra / 620)) * (1 - s.ra / 1800);
      const liftV = lift ? `translateY(${lift.toFixed(3)}em)` : 'none';
      if (liftV !== lastWrites.lift && liftEl) { liftEl.style.transform = liftV; lastWrites.lift = liftV; }
      let row = 0;
      if (s.ra >= 0) row = s.ra < 160 ? s.ra / 160 : Math.exp(-(s.ra - 160) / 900);
      const rowV = (0.85 * row).toFixed(3);
      if (rowV !== lastWrites.row) { ringRow.style.opacity = rowV; lastWrites.row = rowV; }
      const flareV = (0.22 + 0.5 * s.warm + 0.35 * s.flash).toFixed(3);
      if (flareV !== lastWrites.flare) { flare.style.opacity = flareV; lastWrites.flare = flareV; }
      const rise = 130 * (1 - easeOut(c / 2600));
      const scroll = -Math.min(window.scrollY, H) * 0.22;
      if (pointer) { sunPX += ((pointer.x - W / 2) / W * 28 - sunPX) * 0.08; sunPY += ((pointer.y - H / 2) / H * 18 - sunPY) * 0.08; }
      else { sunPX *= 0.92; sunPY *= 0.92; }
      const sunV = `translate3d(${sunPX.toFixed(1)}px, ${(rise + scroll + sunPY).toFixed(1)}px, 0)`;
      if (sunV !== lastWrites.sun) { sunWrap.style.transform = sunV; lastWrites.sun = sunV; }
    }

    function render(tc, c, dt) {
      const s = state(tc);
      draw(s, c, dt);
      write(s, c);
    }

    function frame(now) {
      raf = 0;
      const dt = lastNow === null ? 16 : Math.min(now - lastNow, 50);
      lastNow = now;
      clock += dt;
      render((START + clock) % CYCLE, clock, dt);
      schedule();
    }
    function schedule() {
      if (!raf && animated() && visible && !document.hidden && W) raf = requestAnimationFrame(frame);
    }
    function stop() { if (raf) cancelAnimationFrame(raf); raf = 0; lastNow = null; }
    function paintStill() {
      if (!W) return;
      const tc = freezeAt !== null ? freezeAt % CYCLE : STILL_T;
      const c = freezeAt !== null ? 10000 + freezeAt : 10000;
      render(tc, c, 0);
    }
    function refresh() {
      dawnEl = section.querySelector('.dawn');
      liftEl = section.querySelector('.lift');
      lastWrites = { dawn: '', lift: '', row: '', flare: '', sun: '' };
      if (animated()) schedule(); else { stop(); paintStill(); }
    }

    function relayout() { layout(); refresh(); }

    function setTheme(dark) {
      pal = dark ? PALETTE.dark : PALETTE.light;
      makeSprite();
      if (!raf) paintStill();
    }

    function start() {
      makeSprite();
      layout();
      refresh();
      canvas.classList.add('on');
      new ResizeObserver(() => { layout(); if (!raf) paintStill(); }).observe(section);
      new IntersectionObserver(([e]) => { visible = e.isIntersecting; if (visible) schedule(); else stop(); }).observe(section);
      document.addEventListener('visibilitychange', () => { if (document.hidden) stop(); else schedule(); });
      reduceMQ.addEventListener('change', refresh);
      section.addEventListener('pointermove', (e) => {
        if (!fineMQ.matches || e.pointerType !== 'mouse') return;
        const r = section.getBoundingClientRect();
        pointer = { x: e.clientX - r.left, y: e.clientY - r.top };
      });
      section.addEventListener('pointerleave', () => { pointer = null; });
      section.addEventListener('pointerdown', (e) => {
        if (!animated() || e.target.closest('a, button, img')) return;
        const r = section.getBoundingClientRect();
        ripples.push({ x: e.clientX - r.left, y: e.clientY - r.top, t0: clock });
        if (ripples.length > 4) ripples.shift();
      });
    }

    return { start, relayout, setTheme, refresh };
  })();

  /* ---------- Taking part: the 10:00 switch turns on, and its status walks to "applied" ---------- */
  const demo = (() => {
    const el = document.querySelector('.demo');
    const section = document.querySelector('.join');
    const sw = el.querySelector('.demo-switch');
    const text = el.querySelector('.st-text');
    const timers = [];
    const api = { state: 'off' };
    api.setState = (s, quiet) => {
      api.state = s;
      el.dataset.state = s;
      text.textContent = words().status[s];
      section.classList.toggle('lit', s !== 'off');
      if (!quiet) el.classList.add('on');
    };
    const clear = () => { while (timers.length) clearTimeout(timers.pop()); };
    api.play = () => {
      clear();
      el.classList.add('on');
      el.classList.remove('tapping');
      void el.offsetWidth;
      el.classList.add('tapping');
      timers.push(setTimeout(() => api.setState('saved'), 220));
      timers.push(setTimeout(() => api.setState('delivered'), 1500));
      timers.push(setTimeout(() => api.setState('applied'), 2600));
      timers.push(setTimeout(() => el.classList.remove('tapping'), 700));
    };
    sw.addEventListener('click', () => {
      if (!animated()) return;
      if (api.state === 'off') api.play(); else { clear(); api.setState('off'); }
    });
    return api;
  })();

  /* ---------- Entrances and the Android mark ---------- */
  function reveals() {
    const targets = document.querySelectorAll('.rise, .join, .android');
    const bell = document.querySelector('.bell');
    const ring = () => {
      if (!animated()) return;
      bell.classList.remove('ringing');
      void bell.offsetWidth;
      bell.classList.add('ringing');
    };
    bell.addEventListener('animationend', (e) => { if (e.animationName === 'ring') bell.classList.remove('ringing'); });
    bell.addEventListener('pointerenter', (e) => { if (e.pointerType === 'mouse') ring(); });
    bell.addEventListener('click', ring);

    if (!animated()) {
      targets.forEach((t) => t.classList.add('in'));
      const pick = params.get('demo');
      demo.setState(['off', 'saved', 'delivered', 'applied'].includes(pick) ? pick : 'applied');
      return;
    }
    root.classList.add('motion');
    const io = new IntersectionObserver((entries) => {
      for (const e of entries) {
        if (!e.isIntersecting) continue;
        e.target.classList.add('in');
        io.unobserve(e.target);
        if (e.target.classList.contains('join')) setTimeout(() => { if (demo.state === 'off') demo.play(); }, 1300);
      }
    }, { rootMargin: '0px 0px -12% 0px', threshold: 0.2 });
    targets.forEach((t) => io.observe(t));
    const bellIO = new IntersectionObserver(([e]) => {
      if (e.intersectionRatio >= 0.98) { setTimeout(ring, 650); bellIO.disconnect(); }
    }, { threshold: [0, 0.98], rootMargin: '0px 0px -18% 0px' });
    bellIO.observe(bell);
  }

  /* ---------- Start ---------- */
  themeBtn.hidden = false;
  langBtn.hidden = false;
  themeBtn.addEventListener('click', () => { themePick = isDark() ? 'light' : 'dark'; applyTheme(); });
  darkMQ.addEventListener('change', () => { if (!themePick) applyTheme(); });
  langBtn.addEventListener('click', () => { lang = lang === 'ko' ? 'en' : 'ko'; applyLang(false); });
  reduceMQ.addEventListener('change', () => { if (reduceMQ.matches) document.querySelectorAll('.rise, .join, .android').forEach((t) => t.classList.add('in')); });

  hero.start();
  applyTheme();
  applyLang(true);
  reveals();
  // Fonts change the title's box (and the lights avoid it): place again once they are in.
  if (document.fonts && document.fonts.ready) document.fonts.ready.then(() => hero.relayout());
  window.addEventListener('load', () => hero.relayout());
})();
