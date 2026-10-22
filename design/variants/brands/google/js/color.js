/* 동적 색(dynamic color) — 시드 하나에서 M3 tonal palette와 역할 색을 만든다.
 * 톤 T = CIELAB L*. WCAG 대비는 상대 휘도 Y로만 정해지고 Y는 L*의 함수이므로,
 * 채도만 줄여 sRGB 안으로 넣으면(명도 보존) 톤 차 50 → 4.5:1 이상, 40 → 3:1 이상이 유지된다.
 * HCT(CAM16) 대신 CIELCh를 써서 단순화했다(시안용). Google 브랜드 색은 시드로 쓰지 않는다. */
'use strict';

const Color = (() => {
  const W = [0.95047, 1, 1.08883]; // D65
  const e = 216 / 24389, k = 24389 / 27;

  function labToLinRgb(L, a, b) {
    const fy = (L + 16) / 116, fx = fy + a / 500, fz = fy - b / 200;
    const xr = fx ** 3 > e ? fx ** 3 : (116 * fx - 16) / k;
    const yr = L > k * e ? fy ** 3 : L / k;
    const zr = fz ** 3 > e ? fz ** 3 : (116 * fz - 16) / k;
    const x = xr * W[0], y = yr * W[1], z = zr * W[2];
    return [
      3.2404542 * x - 1.5371385 * y - 0.4985314 * z,
      -0.9692660 * x + 1.8760108 * y + 0.0415560 * z,
      0.0556434 * x - 0.2040259 * y + 1.0572252 * z,
    ];
  }
  const inGamut = (c) => c.every((v) => v >= -1e-5 && v <= 1 + 1e-5);
  const enc = (v) => { v = Math.min(1, Math.max(0, v)); return v <= 0.0031308 ? 12.92 * v : 1.055 * v ** (1 / 2.4) - 0.055; };

  /* 톤(L*)·채도·색상 → hex. 범위 밖이면 명도는 그대로 두고 채도만 이분 탐색으로 줄인다. */
  function tone(T, C, hue) {
    const hr = (hue * Math.PI) / 180;
    const at = (c) => labToLinRgb(T, c * Math.cos(hr), c * Math.sin(hr));
    let rgb = at(C);
    if (!inGamut(rgb)) {
      let lo = 0, hi = C;
      for (let i = 0; i < 22; i++) { const m = (lo + hi) / 2; if (inGamut(at(m))) lo = m; else hi = m; }
      rgb = at(lo);
    }
    return '#' + rgb.map((v) => Math.round(enc(v) * 255).toString(16).padStart(2, '0')).join('');
  }

  /* 자체 시드 4종 — 앱의 '아침' 주제. 배경화면 색 추출 대신 사용자가 고른다(시안). */
  const SEEDS = {
    apricot: { h: 62, c: 46, label: '살구 새벽' },
    moss: { h: 128, c: 38, label: '이끼 숲' },
    sea: { h: 222, c: 34, label: '새벽 바다' },
    orchid: { h: 338, c: 40, label: '난초 노을' },
  };

  function palettes(seed) {
    const s = SEEDS[seed] || SEEDS.apricot;
    return {
      p: (t) => tone(t, s.c, s.h),
      s: (t) => tone(t, Math.max(10, s.c / 3), s.h),
      t: (t) => tone(t, s.c * 0.72, (s.h + 60) % 360),
      n: (t) => tone(t, 3, s.h),
      nv: (t) => tone(t, 7, s.h),
      e: (t) => tone(t, 64, 32),
    };
  }

  function scheme(seed, dark) {
    const P = palettes(seed);
    const L = (light, darkT) => (dark ? darkT : light);
    const r = {
      primary: P.p(L(40, 80)), 'on-primary': P.p(L(100, 20)),
      'primary-container': P.p(L(90, 30)), 'on-primary-container': P.p(L(10, 90)),
      secondary: P.s(L(40, 80)), 'on-secondary': P.s(L(100, 20)),
      'secondary-container': P.s(L(90, 30)), 'on-secondary-container': P.s(L(10, 90)),
      tertiary: P.t(L(40, 80)), 'on-tertiary': P.t(L(100, 20)),
      'tertiary-container': P.t(L(90, 30)), 'on-tertiary-container': P.t(L(10, 90)),
      error: P.e(L(40, 80)), 'on-error': P.e(L(100, 20)),
      'error-container': P.e(L(90, 30)), 'on-error-container': P.e(L(10, 90)),
      surface: P.n(L(98, 6)), 'on-surface': P.n(L(10, 90)),
      'on-surface-variant': P.nv(L(30, 80)),
      'surface-container-lowest': P.n(L(100, 4)), 'surface-container-low': P.n(L(96, 10)),
      'surface-container': P.n(L(94, 12)), 'surface-container-high': P.n(L(92, 17)),
      'surface-container-highest': P.n(L(90, 22)),
      outline: P.nv(L(50, 60)), 'outline-variant': P.nv(L(80, 30)),
      'inverse-surface': P.n(L(20, 90)), 'inverse-on-surface': P.n(L(95, 20)), 'inverse-primary': P.p(L(80, 40)),
      /* 고정 역할 — 울림 화면은 테마와 무관하게 깊은 톤 바탕 */
      'primary-fixed': P.p(90), 'on-primary-fixed': P.p(10), 'primary-fixed-dim': P.p(80),
      'ring-bg': P.p(8), 'ring-bg-2': P.t(14), 'ring-shape': P.p(24), 'ring-shape-2': P.p(32),
      'ring-on': P.n(98), 'ring-on-variant': P.p(82), 'ring-snooze': P.s(24), 'ring-snooze-on': P.s(92), 'ring-outline': P.p(60),
    };
    return r;
  }

  /* 아바타 색: 이름 해시 색상 + 고정 톤(밝은 테마 90/10, 어두운 테마 30/90) */
  function avatarCss(hue, dark) { return { bg: tone(dark ? 30 : 88, 26, hue), fg: tone(dark ? 90 : 18, 30, hue) }; }

  function apply(el, seed, dark) {
    const r = scheme(seed, dark);
    for (const [k, v] of Object.entries(r)) el.style.setProperty('--md-' + k, v);
    el.style.setProperty('color-scheme', dark ? 'dark' : 'light');
  }

  /* WCAG 대비(검증·문서용) */
  function lum(hex) {
    const c = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255).map((v) => (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4));
    return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
  }
  function contrast(a, b) { const x = lum(a), y = lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); }

  return { SEEDS, scheme, apply, tone, avatarCss, contrast };
})();
