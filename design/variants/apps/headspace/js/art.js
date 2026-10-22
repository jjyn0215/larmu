/* 직접 그린 벡터 일러스트(해·구름·언덕·창문·기지개·세 개의 해). 캐릭터·마스코트 없음, 얼굴 없음.
   색은 모두 CSS 변수 클래스(.a-*)로 칠해 라이트(아침)/다크(밤)에서 자동으로 바뀐다(밤에는 해 → 달). */
(function () {
  'use strict';
  const { s } = window.Dom;
  let seq = 0;
  const uid = (p) => p + '-' + (++seq);

  function svg(viewBox, cls, label, par) {
    const el = s('svg', { viewBox, class: 'art ' + (cls || ''), preserveAspectRatio: par || 'xMidYMid meet', focusable: 'false' });
    if (label) { el.setAttribute('role', 'img'); el.setAttribute('aria-label', label); }
    else el.setAttribute('aria-hidden', 'true');
    return el;
  }
  function skyGrad(id) {
    return s('linearGradient', { id, x1: 0, y1: 0, x2: 0, y2: 1 },
      s('stop', { offset: '0', class: 'st-a' }),
      s('stop', { offset: '.55', class: 'st-b' }),
      s('stop', { offset: '1', class: 'st-c' }));
  }
  // 바닥이 평평한 구름(가로 약 104, 세로 40)
  const CLOUD = 'M14 40C4 40 0 32 4 26c4-6 12-6 16-4 2-10 12-16 22-14 8-8 24-6 28 4 8-4 20 0 22 10 8 0 12 8 8 14-2 4-6 4-10 4z';
  function cloud(x, y, k, cls) {
    return s('g', { transform: `translate(${x} ${y}) scale(${k})` }, s('path', { d: CLOUD, class: 'a-cloud ' + (cls || '') }));
  }
  function spark(x, y, r, cls, delay) {
    const q = r * 0.14;
    const d = `M${x} ${y - r}Q${x + q} ${y - q} ${x + r} ${y}Q${x + q} ${y + q} ${x} ${y + r}Q${x - q} ${y + q} ${x - r} ${y}Q${x - q} ${y - q} ${x} ${y - r}Z`;
    return s('path', { d, class: 'a-spark ' + (cls || ''), style: delay ? `animation-delay:${delay}s` : null });
  }
  // 해(밤에는 달: .a-bite가 다크에서만 보여 초승달을 만든다)
  function sun(cx, cy, r, opts = {}) {
    const g = s('g', { class: 'a-sun-g' + (opts.rise ? ' rise' : '') });
    if (opts.halo !== false) {
      g.appendChild(s('circle', { cx, cy, r: r * 2.55, class: 'a-halo h3' }));
      g.appendChild(s('circle', { cx, cy, r: r * 1.9, class: 'a-halo h2' }));
      g.appendChild(s('circle', { cx, cy, r: r * 1.4, class: 'a-halo h1' }));
    }
    // 다크(밤)에서만 마스크의 검은 원이 해를 파내 초승달이 된다(라이트에서는 흰 원 = 그대로)
    const mid = uid('moon');
    g.appendChild(s('mask', { id: mid, maskUnits: 'userSpaceOnUse', x: cx - r * 2, y: cy - r * 2, width: r * 4, height: r * 4 },
      s('rect', { x: cx - r * 2, y: cy - r * 2, width: r * 4, height: r * 4, fill: '#fff' }),
      s('circle', { cx: cx + r * 0.42, cy: cy - r * 0.28, r: r * 0.86, class: 'a-bitem' })));
    const body = s('g', { mask: `url(#${mid})` },
      s('circle', { cx, cy, r, class: 'a-sun' }),
      s('circle', { cx: cx - r * 0.28, cy: cy - r * 0.3, r: r * 0.42, class: 'a-sun-core' }));
    g.appendChild(body);
    return g;
  }

  /** 해돋이 풍경(오늘 히어로·첫 시작·해제 후). */
  function sunrise(opts = {}) {
    const id = uid('sky');
    const el = svg('0 0 400 300', 'art-sunrise ' + (opts.cls || ''), opts.label, opts.par || 'xMidYMax slice');
    el.appendChild(s('defs', null, skyGrad(id)));
    el.appendChild(s('rect', { x: 0, y: 0, width: 400, height: 300, fill: `url(#${id})` }));
    const sx = opts.sunX ?? 296, sy = opts.sunY ?? 196;
    // 밤 별(다크에서만)
    [[40, 40, 2.2], [120, 22, 1.6], [232, 70, 1.8], [350, 30, 2], [372, 96, 1.4], [300, 122, 1.5], [262, 20, 1.3]]
      .forEach(([x, y, r], i) => el.appendChild(s('circle', { cx: x, cy: y, r, class: 'a-star', style: `animation-delay:${(i * 0.7) % 3}s` })));
    el.appendChild(sun(sx, sy, opts.sunR ?? 40, { rise: opts.rise }));
    (opts.clouds || [[34, 58, 0.82], [214, 30, 0.56], [196, 132, 0.42]]).forEach(([x, y, k], i) => el.appendChild(cloud(x, y, k, 'c' + (i + 1))));
    el.appendChild(spark(364, 58, 9, 's1', 0));
    el.appendChild(spark(244, 104, 6, 's2', 1.2));
    el.appendChild(spark(386, 168, 5, 's3', 2.1));
    // 겹친 언덕(멀리 → 가까이). 맨 앞 언덕은 화면 바탕색으로 녹아든다.
    el.appendChild(s('path', { class: 'a-hill1', d: 'M0 214C60 186 122 186 186 206S310 196 400 178V300H0Z' }));
    el.appendChild(s('path', { class: 'a-hill2', d: 'M0 236C70 210 150 214 214 236S336 232 400 216V300H0Z' }));
    el.appendChild(s('path', { class: 'a-hill3', d: 'M0 262C80 240 170 244 248 262S354 260 400 250V300H0Z' }));
    if (opts.ground !== false) el.appendChild(s('path', { class: 'a-ground', d: 'M0 286C90 270 200 272 290 284S370 286 400 280V300H0Z' }));
    return el;
  }

  /** 창문 너머 해(권한·준비 상태). */
  function windowScene(opts = {}) {
    const id = uid('wsky'), clip = uid('wclip');
    const el = svg('0 0 320 240', 'art-window ' + (opts.cls || ''), opts.label);
    el.appendChild(s('defs', null, skyGrad(id),
      s('clipPath', { id: clip }, s('path', { d: 'M108 214V116a52 52 0 0 1 104 0v98z' }))));
    el.appendChild(s('circle', { cx: 160, cy: 128, r: 118, class: 'a-wall' }));
    el.appendChild(s('path', { class: 'a-frame', d: 'M94 222V114a66 66 0 0 1 132 0v108z' }));
    const glass = s('g', { 'clip-path': `url(#${clip})` },
      s('rect', { x: 100, y: 40, width: 120, height: 180, fill: `url(#${id})` }),
      sun(174, 150, 20, { rise: opts.rise, halo: true }),
      cloud(110, 84, 0.42, 'c2'),
      s('path', { class: 'a-hill2', d: 'M100 186c30-16 60-14 86-2s30 6 40 0v40H100z' }),
      s('path', { class: 'a-hill3', d: 'M100 204c40-12 80-10 120 0v20H100z' }));
    el.appendChild(glass);
    el.appendChild(s('path', { class: 'a-mullion', d: 'M160 62v152M108 160h104' }));
    el.appendChild(s('rect', { x: 52, y: 30, width: 216, height: 7, rx: 3.5, class: 'a-rod' }));
    el.appendChild(s('path', { class: 'a-curtain', d: 'M58 36h40c-8 58-2 124 14 188H66C54 162 52 96 58 36z' }));
    el.appendChild(s('path', { class: 'a-curtain', d: 'M262 36h-40c8 58 2 124-14 188h46c12-62 14-128 8-188z' }));
    el.appendChild(s('rect', { x: 80, y: 218, width: 160, height: 12, rx: 6, class: 'a-sill' }));
    // 작은 화분
    el.appendChild(s('ellipse', { cx: 124, cy: 194, rx: 7, ry: 14, class: 'a-leaf', transform: 'rotate(-28 124 194)' }));
    el.appendChild(s('ellipse', { cx: 136, cy: 192, rx: 7, ry: 15, class: 'a-leaf2', transform: 'rotate(22 136 192)' }));
    el.appendChild(s('path', { class: 'a-pot', d: 'M116 204h28l-4 15h-20z' }));
    el.appendChild(spark(282, 70, 8, 's1', 0));
    el.appendChild(spark(38, 120, 6, 's2', 1.4));
    return el;
  }

  /** 기지개(첫 알람). 얼굴 없는 추상 형태. */
  function stretch(opts = {}) {
    const el = svg('0 0 320 230', 'art-stretch ' + (opts.cls || ''), opts.label);
    el.appendChild(s('circle', { cx: 160, cy: 118, r: 108, class: 'a-wall' }));
    el.appendChild(sun(236, 70, 26, { rise: opts.rise }));
    el.appendChild(cloud(36, 54, 0.55, 'c1'));
    el.appendChild(s('rect', { x: 100, y: 120, width: 120, height: 34, rx: 17, class: 'a-pillow' }));
    const arms = s('g', { class: 'a-arms' },
      s('path', { class: 'a-arm', d: 'M140 152C128 124 118 100 108 76' }),
      s('path', { class: 'a-arm', d: 'M180 152C192 124 202 100 212 76' }),
      s('circle', { cx: 107, cy: 72, r: 9, class: 'a-skin' }),
      s('circle', { cx: 213, cy: 72, r: 9, class: 'a-skin' }));
    el.appendChild(arms);
    el.appendChild(s('circle', { cx: 160, cy: 128, r: 23, class: 'a-skin' }));
    el.appendChild(s('path', { class: 'a-hair', d: 'M137 126a23 23 0 0 1 46 0c-7-9-15-12-23-12s-16 3-23 12z' }));
    el.appendChild(s('path', { class: 'a-blanket', d: 'M18 212c0-34 62-56 142-56s142 20 142 52c0 12-8 18-22 18H40c-14 0-22-4-22-14z' }));
    el.appendChild(s('path', { class: 'a-fold', d: 'M56 192c30-12 64-14 98-12M174 182c34-2 64 2 96 14M96 212c40-6 84-6 128 0' }));
    el.appendChild(spark(92, 50, 7, 's1', 0));
    el.appendChild(spark(232, 128, 5, 's2', 1));
    el.appendChild(spark(270, 30, 6, 's3', 2));
    return el;
  }

  /** 세 개의 해(함께·초대). 겹친 원 = 각자의 아침이 겹치는 곳. */
  function together(opts = {}) {
    const el = svg('0 0 320 220', 'art-together ' + (opts.cls || ''), opts.label);
    el.appendChild(s('circle', { cx: 160, cy: 116, r: 104, class: 'a-wall' }));
    el.appendChild(s('path', { class: 'a-arc', d: 'M52 112a108 108 0 0 1 216 0' }));
    el.appendChild(s('path', { class: 'a-arc a-arc2', d: 'M76 112a84 84 0 0 1 168 0' }));
    const g = s('g', { class: 'a-orbs' + (opts.rise ? ' rise' : '') },
      s('circle', { cx: 128, cy: 118, r: 44, class: 'a-orb o1' }),
      s('circle', { cx: 192, cy: 118, r: 44, class: 'a-orb o2' }),
      s('circle', { cx: 160, cy: 92, r: 40, class: 'a-orb o3' }));
    el.appendChild(g);
    el.appendChild(s('path', { class: 'a-hill2', d: 'M24 196c44-26 92-30 136-14s92 12 136-6v44H24z' }));
    el.appendChild(s('path', { class: 'a-hill3', d: 'M10 212c60-18 120-18 170-6s90 8 130-2v16H10z' }));
    el.appendChild(spark(270, 54, 9, 's1', 0));
    el.appendChild(spark(46, 70, 6, 's2', 1.1));
    el.appendChild(spark(238, 178, 5, 's3', 2));
    return el;
  }

  /** 종(알림 권한). */
  function bell(opts = {}) {
    const el = svg('0 0 120 120', 'art-bell ' + (opts.cls || ''), opts.label);
    el.appendChild(s('circle', { cx: 60, cy: 60, r: 56, class: 'a-wall' }));
    el.appendChild(s('path', { class: 'a-wave', d: 'M24 46c-6 10-6 22 0 32M96 46c6 10 6 22 0 32M16 38c-10 15-10 33 0 48M104 38c10 15 10 33 0 48' }));
    el.appendChild(s('path', { class: 'a-sun', d: 'M38 78V58a22 22 0 0 1 44 0v20l6 8H32z' }));
    el.appendChild(s('circle', { cx: 60, cy: 92, r: 7, class: 'a-hill3' }));
    el.appendChild(s('circle', { cx: 52, cy: 54, r: 6, class: 'a-sun-core' }));
    return el;
  }

  // 작은 상징 타일(알람·그룹). 64 격자.
  const EMBLEMS = {
    sunhill(g) {
      g.appendChild(sun(40, 28, 11, { halo: false }));
      g.appendChild(s('path', { class: 'a-hill2', d: 'M0 46c16-10 32-10 46-2s14 4 18 2v20H0z' }));
      g.appendChild(s('path', { class: 'a-hill3', d: 'M0 54c20-6 44-6 64 0v10H0z' }));
    },
    cloud(g) {
      g.appendChild(sun(38, 26, 12, { halo: false }));
      g.appendChild(s('path', { d: CLOUD, class: 'a-cloud', transform: 'translate(8 30) scale(.42)' }));
      g.appendChild(s('path', { class: 'a-hill3', d: 'M0 54c20-6 44-6 64 0v10H0z' }));
    },
    moon(g) {
      g.appendChild(s('path', { class: 'a-sun', d: 'M40 14a18 18 0 1 0 12 30 15 15 0 0 1-12-30z' }));
      g.appendChild(spark(18, 20, 5, 's1'));
      g.appendChild(spark(50, 50, 3.5, 's2', 1));
      g.appendChild(s('path', { class: 'a-hill3', d: 'M0 56c20-6 44-6 64 0v8H0z' }));
    },
    cup(g) {
      g.appendChild(s('path', { class: 'a-steam', d: 'M26 14c-4 4 4 6 0 11M34 12c-4 4 4 6 0 11' }));
      g.appendChild(s('path', { class: 'a-hill3', d: 'M16 28h30v14a12 12 0 0 1-12 12h-6a12 12 0 0 1-12-12z' }));
      g.appendChild(s('path', { class: 'a-handle', d: 'M46 32h3a6 6 0 0 1 0 12h-4' }));
      g.appendChild(s('rect', { x: 10, y: 54, width: 44, height: 4, rx: 2, class: 'a-hill2' }));
      g.appendChild(s('circle', { cx: 50, cy: 16, r: 6, class: 'a-sun' }));
    },
    book(g) {
      g.appendChild(sun(44, 20, 9, { halo: false }));
      g.appendChild(s('path', { class: 'a-cloud', d: 'M8 30c8-3 16-3 24 2v24c-8-5-16-5-24-2z' }));
      g.appendChild(s('path', { class: 'a-cloud2', d: 'M56 30c-8-3-16-3-24 2v24c8-5 16-5 24-2z' }));
      g.appendChild(s('path', { class: 'a-line', d: 'M13 38c5-1 9-1 13 1M13 44c5-1 9-1 13 1M38 39c4-2 8-2 13-1M38 45c4-2 8-2 13-1' }));
    },
    road(g) {
      g.appendChild(sun(42, 20, 10, { halo: false }));
      g.appendChild(s('path', { class: 'a-hill2', d: 'M0 40c18-10 40-10 64-2v26H0z' }));
      g.appendChild(s('path', { class: 'a-road', d: 'M30 64c-6-8 14-12 6-20s6-8 4-12' }));
    },
    sprout(g) {
      g.appendChild(s('circle', { cx: 46, cy: 18, r: 8, class: 'a-sun' }));
      g.appendChild(s('ellipse', { cx: 25, cy: 30, rx: 7, ry: 13, class: 'a-leaf', transform: 'rotate(-34 25 30)' }));
      g.appendChild(s('ellipse', { cx: 38, cy: 30, rx: 7, ry: 13, class: 'a-leaf2', transform: 'rotate(30 38 30)' }));
      g.appendChild(s('path', { class: 'a-hill3', d: 'M18 42h28l-4 16H22z' }));
    },
    window(g) {
      g.appendChild(s('path', { class: 'a-frame', d: 'M14 58V30a18 18 0 0 1 36 0v28z' }));
      g.appendChild(s('path', { class: 'a-glass', d: 'M19 54V31a13 13 0 0 1 26 0v23z' }));
      g.appendChild(s('circle', { cx: 37, cy: 38, r: 6, class: 'a-sun' }));
      g.appendChild(s('path', { class: 'a-mullion thin', d: 'M32 18v36M19 40h26' }));
    },
  };
  const EMBLEM_TINT = { sunhill: 'honey', cloud: 'sky', moon: 'lilac', cup: 'peach', book: 'sage', road: 'peach', sprout: 'sage', window: 'honey' };

  function emblem(kind, size = 56, label) {
    const k = EMBLEMS[kind] ? kind : 'sunhill';
    const el = svg('0 0 64 64', 'art-emblem', label);
    el.setAttribute('width', size); el.setAttribute('height', size);
    const g = s('g'); EMBLEMS[k](g); el.appendChild(g);
    const box = document.createElement('span');
    box.className = 'emblem tint-' + EMBLEM_TINT[k];
    box.style.setProperty('--em', size + 'px');
    box.appendChild(el);
    return box;
  }

  /** 울림 배경 띠(뒤/앞 두 장). 해 버튼은 HTML로 두 장 사이에 놓인다. */
  function bands(part) {
    const el = svg('0 0 400 400', 'art-bands ' + part, null, 'none');
    const rows = part === 'back'
      ? [['b1', 'M-24 124C56 88 140 92 200 112S336 130 424 94V400H-24Z'],
         ['b2', 'M-24 182C70 146 150 150 214 170S346 184 424 152V400H-24Z'],
         ['b3', 'M-24 242C60 212 150 214 220 232S350 240 424 214V400H-24Z']]
      : [['b4', 'M-24 64C70 34 160 38 230 58S356 70 424 42V400H-24Z'],
         ['b5', 'M-24 154C80 126 180 130 250 148S366 156 424 132V400H-24Z']];
    rows.forEach(([c, d]) => el.appendChild(s('g', { class: 'band ' + c }, s('path', { d, class: 'a-' + c }))));
    return el;
  }

  /** 프로필 머리 동심원(해 무늬). */
  function arcs() {
    const el = svg('0 0 400 200', 'art-arcs', null, 'xMidYMax slice');
    [[250, 'a-b1'], [206, 'a-b2'], [164, 'a-b3'], [124, 'a-b4']]
      .forEach(([r, c]) => el.appendChild(s('circle', { cx: 200, cy: 230, r, class: c })));
    el.appendChild(spark(60, 50, 8, 's1', 0));
    el.appendChild(spark(340, 70, 6, 's2', 1.2));
    return el;
  }

  /** 웹 구석의 큰 해. */
  function cornerSun() {
    const el = svg('0 0 300 260', 'art-corner');
    el.appendChild(sun(190, 190, 96, { halo: true }));
    el.appendChild(cloud(40, 150, 1.1, 'c1'));
    el.appendChild(cloud(150, 228, 0.7, 'c3'));
    el.appendChild(spark(80, 60, 12, 's1', 0));
    el.appendChild(spark(270, 40, 8, 's2', 1.5));
    return el;
  }

  /** 아래에서 피어오르는 구름 띠(전달 중·저장 중). */
  function cloudBank() {
    const el = svg('0 0 400 120', 'art-cloudbank', null, 'xMidYMax slice');
    el.appendChild(s('path', { class: 'a-cloud', d: 'M0 120V70c20-24 56-26 76-6 14-26 58-30 76-4 16-22 56-22 72 2 16-20 52-22 70 0 20-18 54-14 66 8 14-8 30-6 40 2v48z' }));
    return el;
  }

  /** 울림 화면 스누즈 때 해를 덮는 구름 한 조각. */
  function cloudShape(cls) {
    const el = svg('0 0 104 42', 'art-cloudpiece ' + (cls || ''));
    el.appendChild(s('path', { d: CLOUD, class: 'a-cloud' }));
    return el;
  }

  window.Art = { cloudShape, sunrise, windowScene, stretch, together, bell, emblem, bands, arcs, cornerSun, cloudBank, EMBLEMS: Object.keys(EMBLEMS) };
})();
