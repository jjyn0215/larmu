// The public site (design/web-v2 공개 홈과 로그인 경로): the landing `/` · `/en/` and the policy pages `/privacy` · `/terms` ·
// `/support` (also under `/en/`). Plain HTML and CSS with one small script, no React: each entry file holds only a marker
// `<!--site:<page>:<lang>-->` and this Vite plugin writes the page from the UI contract's strings (web.site.*), the same in the
// dev server and the build. Vite then bundles its stylesheet and script like any page. Everything else is the app (app.html).
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

export const SITE_URL = 'https://larmu.app';
const STRINGS = fileURLToPath(new URL('../../ui-contract/i18n/strings.json', import.meta.url));
/**
 * The icons' version (src/iconVersion.json, also the app's logo and app.html): every icon and logo address carries it, since
 * Cloudflare gives static files a 4-hour browser cache — a new icon under the same address would wait that long.
 */
export const ICON_VERSION = JSON.parse(readFileSync(fileURLToPath(new URL('../src/iconVersion.json', import.meta.url)), 'utf8')).version;
/** The service's operator and contact (src/operator.json, also the account page). */
const OPERATOR = JSON.parse(readFileSync(fileURLToPath(new URL('../src/operator.json', import.meta.url)), 'utf8'));
/** The dawn bell's shapes (src/brandMark.json, also components/Logo.tsx): drawn inline so it follows light and dark. */
const MARK = JSON.parse(readFileSync(fileURLToPath(new URL('../src/brandMark.json', import.meta.url)), 'utf8'));
const logo = (size) => `<svg class="logo-mark" viewBox="${MARK.viewBox}" width="${size}" height="${size}" aria-hidden="true" focusable="false">` +
  `<path class="lm-ink" d="${MARK.bells}"/><path class="lm-legs" d="${MARK.legs}" fill="none" stroke-width="2.2" stroke-linecap="round"/>` +
  `<circle class="lm-ink" cx="${MARK.face.cx}" cy="${MARK.face.cy}" r="${MARK.face.r}"/><path class="lm-sun" d="${MARK.sun}"/>` +
  `<path class="lm-hands" d="${MARK.hands}" fill="none" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round"/></svg>`;
/** This browser's light/dark choice before the first paint (public/scheme.js; the CSP allows no inline script). */
export const SCHEME_SCRIPT = '/scheme.js?v=1';

/** The free plan's web sign-ins (web/src/session/plan.ts FREE_PLAN.webSessions; a unit test keeps them equal). */
export const FREE_WEB_SESSIONS = 1;

/** Site pages: path → entry file. The app answers every other path. */
export const SITE_PAGES = [
  { page: 'landing', lang: 'ko', path: '/', file: 'index.html' },
  { page: 'landing', lang: 'en', path: '/en/', file: 'en/index.html' },
  ...['privacy', 'terms', 'support'].flatMap((page) => [
    { page, lang: 'ko', path: `/${page}/`, file: `${page}/index.html` },
    { page, lang: 'en', path: `/en/${page}/`, file: `en/${page}/index.html` },
  ]),
];

const escape = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

function translator(lang) {
  const strings = JSON.parse(readFileSync(STRINGS, 'utf8'));
  return (key, params = {}) => {
    const plural = params.n === 1 && strings[`${key}.one`] ? `${key}.one` : key;
    const entry = strings[plural];
    if (!entry || typeof entry[lang] !== 'string') throw new Error(`site: no ${lang} string for ${key}`);
    return escape(entry[lang].replace(/\{app\}/g, 'Larmu').replace(/\{(\w+)\}/g, (_, name) => String(params[name] ?? `{${name}}`)));
  };
}

const other = (lang) => (lang === 'ko' ? 'en' : 'ko');
const pathFor = (page, lang) => SITE_PAGES.find((p) => p.page === page && p.lang === lang).path;

/**
 * Sample screens in each language (public/site, the web's development mock — no real account; English names in the English
 * captures): the schedule list with 07:30 Family breakfast (`sched`), and the same group's alarms with their participation
 * switches at phone width (`join`). Width × height of the 1x file; AVIF and WebP at 1x and 2x.
 */
const IMAGES = {
  sched: { w: 640, h: 284 },
  // The same three alarms as a phone shows them (time, name, switch): the wide table would be too small to read there.
  schedm: { w: 390, h: { ko: 474, en: 512 } },
  join: { w: 300, h: 400 },
};
// The same captures of the dark pages (theme/web.css dark set), same sizes.
for (const n of ['sched', 'schedm', 'join']) IMAGES[`${n}-dark`] = IMAGES[n];
/** Below 768px the landing's layout is one column: a picture with a [narrow] variant uses it there. */
const NARROW = '(max-width: 767px)';
const DARK = '(prefers-color-scheme: dark)';
/**
 * A sample screen below the fold in the page's light or dark (user decision 2026-12-01): both pictures are in the page and
 * site.css shows the one that matches — the system's choice or the one this browser pinned (`data-scheme`), which a `media`
 * query could not see. Both are lazy, so only the shown one is fetched; the hidden one is not in the accessibility tree.
 */
function shot(name, lang, alt, opts = {}) {
  return `<span class="shot-l">${picture(name, lang, alt, opts)}</span>` +
    `<span class="shot-d">${picture(`${name}-dark`, lang, alt, opts)}</span>`;
}
/**
 * [dark]: the same picture's dark capture for the system's dark, in one <picture> (the hero: one image fetched, at once). A
 * choice pinned in this browser rewrites those sources as the page starts (site/heroScheme.ts): `data-dark` marks them.
 */
function picture(name, lang, alt, { eager = false, narrow, dark = false } = {}) {
  const size = (n) => ({ w: IMAGES[n].w, h: typeof IMAGES[n].h === 'number' ? IMAGES[n].h : IMAGES[n].h[lang] });
  const file = (n, width, ext) => `/site/${n}-${lang}-${width}.${ext}`;
  const set = (n, ext) => `${file(n, size(n).w, ext)} 1x, ${file(n, size(n).w * 2, ext)} 2x`;
  const sources = (n, media, isDark = false) => ['avif', 'webp'].map((ext) => {
    const { w, h } = size(n);
    return `<source${isDark ? ' data-dark' : ''}${media ? ` media="${media}" width="${w}" height="${h}"` : ''} type="image/${ext}" srcset="${set(n, ext)}">`;
  }).join('');
  const { w, h } = size(name);
  return `<picture>${narrow && dark ? sources(`${narrow}-dark`, `${DARK} and ${NARROW}`, true) : ''}${narrow ? sources(narrow, NARROW) : ''}` +
    `${dark ? sources(`${name}-dark`, DARK, true) : ''}${sources(name)}` +
    `<img src="${file(name, w, 'webp')}" width="${w}" height="${h}" alt="${alt}" ` +
    `${eager ? 'fetchpriority="high"' : 'loading="lazy" decoding="async"'}></picture>`;
}

function head(t, lang, page, title, description) {
  const url = SITE_URL + pathFor(page, lang);
  const alternates = ['ko', 'en'].map((l) => `<link rel="alternate" hreflang="${l}" href="${SITE_URL}${pathFor(page, l)}">`).join('') +
    `<link rel="alternate" hreflang="x-default" href="${SITE_URL}${pathFor(page, 'ko')}">`;
  return `<meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="color-scheme" content="light dark"><script src="${SCHEME_SCRIPT}"></script>` +
    `<meta name="referrer" content="no-referrer"><title>${title}</title><meta name="description" content="${description}">` +
    `<link rel="icon" type="image/png" sizes="32x32" href="/favicon-32.png?v=${ICON_VERSION}">` +
    `<link rel="icon" type="image/svg+xml" sizes="any" href="/favicon.svg?v=${ICON_VERSION}">` +
    `<link rel="apple-touch-icon" sizes="180x180" href="/apple-touch-icon.png?v=${ICON_VERSION}">` +
    `<link rel="canonical" href="${url}">${alternates}` +
    `<meta property="og:type" content="website"><meta property="og:site_name" content="Larmu"><meta property="og:title" content="${title}">` +
    `<meta property="og:description" content="${description}"><meta property="og:url" content="${url}">` +
    `<meta property="og:image" content="${SITE_URL}/site/og-${lang}.jpg?v=${ICON_VERSION}"><meta property="og:image:width" content="1200"><meta property="og:image:height" content="630">` +
    `<meta property="og:locale" content="${lang === 'ko' ? 'ko_KR' : 'en_US'}"><meta name="twitter:card" content="summary_large_image">` +
    `<link rel="stylesheet" href="/src/site/site.css"><script type="module" src="/src/site/site.ts"></script>`;
}

function top(t, lang, page) {
  const home = pathFor('landing', lang);
  return `<a class="skip-link" href="#main">${t('web.skipToMain')}</a>` +
    `<header class="site-top"><div class="site-top-in"><a class="site-brand" href="${home}">${logo(28)}<span>Larmu</span></a>` +
    `<a class="site-lang" href="${pathFor(page, other(lang))}" hreflang="${other(lang)}" lang="${other(lang)}" data-lang="${other(lang)}">${t('web.site.langSwitch')}</a>` +
    `<a class="btn btn-secondary btn-sm" href="/login?lang=${lang}">${t('web.site.login')}</a></div></header>`;
}

function footer(t, lang) {
  return `<footer class="site-foot"><div class="site-foot-in"><nav aria-label="${t('web.site.footer.label')}">` +
    `<a href="${pathFor('terms', lang)}">${t('web.site.footer.terms')}</a><a href="${pathFor('privacy', lang)}">${t('web.site.footer.privacy')}</a>` +
    `<a href="${pathFor('support', lang)}">${t('web.site.footer.support')}</a></nav><p>© Larmu</p></div></footer>`;
}

/** The page frame both kinds share: light, no sky (design/web-v3 1안). */
const page = (t, lang, name, title, description, main) =>
  `<!doctype html><html lang="${lang}" data-site="${name}"><head>` + head(t, lang, name, title, description) + `</head><body>` +
  top(t, lang, name) + main + footer(t, lang) + `</body></html>`;

function landing(t, lang) {
  // Web v3 (design/web-v3 랜딩 와이어): three blocks — the hero with the one web action and the screen it leads to, how to take
  // part (text first, the phone beside it), and the Android app's state. Narrow, each block reads text, action, then picture.
  return page(t, lang, 'landing', t('web.site.meta.title'), t('web.site.meta.description'), `<main id="main" tabindex="-1">` +
    `<section class="site-hero" aria-labelledby="hero-title"><div class="site-hero-text">` +
    `<h1 id="hero-title">${t('web.site.hero.title')}</h1><p class="site-lead">${t('web.site.hero.body')}</p>` +
    `<a class="btn btn-primary btn-lg" href="/login?lang=${lang}">${t('web.site.start')}</a></div>` +
    `<figure class="site-shot site-shot-web">${picture('sched', lang, t('web.site.hero.webAlt'), { eager: true, narrow: 'schedm', dark: true })}</figure></section>` +
    `<section id="join" class="site-section site-join" aria-labelledby="join-title"><div class="site-join-text">` +
    `<h2 id="join-title">${t('web.site.join.title')}</h2>` +
    `<ol class="site-steps"><li>${t('web.site.join.s1')}</li><li>${t('web.site.join.s2')}</li></ol></div>` +
    `<figure class="site-shot site-shot-phone">${shot('join', lang, t('web.site.join.alt'))}</figure></section>` +
    `<section id="android" class="site-section site-android" aria-labelledby="android-title"><div>` +
    `<h2 id="android-title">${t('web.site.android.title')}</h2><p>${t('web.site.android.short')}</p></div>` +
    `<a class="btn btn-secondary" href="${pathFor('support', lang)}">${t('web.site.android.link')}</a></section></main>`);
}

/** Who runs the service and how to reach them (user decision 2026-12-01: published on purpose). */
const mailto = `<a href="mailto:${OPERATOR.email}">${OPERATOR.email}</a>`;
const operatorFacts = (t) => `<dl class="site-facts"><div><dt>${t('web.site.op.label')}</dt><dd>${OPERATOR.name}</dd></div>` +
  `<div><dt>${t('web.site.op.contact')}</dt><dd>${mailto}</dd></div></dl>`;

/**
 * The privacy policy, short: what Google sign-in and the service give us, what for, how long, who handles it, and whom to ask
 * (Google's brand verification asks the policy on the app's own domain to say how Google user data is used).
 */
function privacy(t) {
  const section = (key, body) => `<section aria-labelledby="pv-${key}"><h2 id="pv-${key}">${t(`web.site.privacy.${key}T`)}</h2>${body}</section>`;
  return section('collect', `<ul><li>${t('web.site.privacy.collect1')}</li><li>${t('web.site.privacy.collect2')}</li><li>${t('web.site.privacy.deviceId')}</li></ul>`) +
    section('use', `<p>${t('web.site.privacy.use')}</p>`) + section('keep', `<p>${t('web.site.privacy.keep')}</p><p>${t('web.site.privacy.rights')}</p>`) +
    section('share', `<p>${t('web.site.privacy.share')}</p>`) +
    section('officer', `<p>${t('web.site.privacy.officer')}, ${mailto}</p>`) +
    `<p class="site-effective">${t('web.site.privacy.effective')}</p>`;
}

/** The terms, short: what the service is, the account, what we ask, alarms and liability, free use, changes, contact. */
function terms(t) {
  const section = (key, body) => `<section aria-labelledby="tm-${key}"><h2 id="tm-${key}">${t(`web.site.terms.${key}T`)}</h2>${body}</section>`;
  return section('service', `<p>${t('web.site.terms.service')}</p>`) + section('account', `<p>${t('web.site.terms.account')}</p>`) +
    section('duty', `<p>${t('web.site.terms.duty')}</p>`) +
    section('alarm', `<p>${t('web.site.terms.alarm')}</p><p>${t('web.site.terms.liability')}</p>`) +
    section('free', `<p>${t('web.site.terms.free')}</p>`) + section('change', `<p>${t('web.site.terms.change')}</p>`) +
    section('contact', operatorFacts(t)) + `<p class="site-effective">${t('web.site.terms.effective')}</p>`;
}

function doc(t, lang, name) {
  const title = t(`web.site.${name}.title`);
  const body = name === 'privacy' ? privacy(t) : name === 'terms' ? terms(t) : `<p>${t('web.site.support.body')}</p>${operatorFacts(t)}`;
  return page(t, lang, name, `${title} - Larmu`, title, `<main id="main" tabindex="-1" class="site-doc"><h1>${title}</h1>${body}` +
    `<p><a href="${pathFor('landing', lang)}">${t('web.site.doc.home')}</a></p></main>`);
}

/** The HTML of [page] in [lang] (exported for tests). */
export function renderSitePage(page, lang) {
  const t = translator(lang);
  return page === 'landing' ? landing(t, lang) : doc(t, lang, page);
}

/** Vite plugin: fills the site's entry files, and in the dev server sends every non-site page address to the app (app.html). */
export function sitePages() {
  const pagePaths = new Set(SITE_PAGES.map((p) => p.path));
  const route = (req, _res, next) => {
    const url = new URL(req.url, 'http://localhost');
    const path = url.pathname;
    const html = req.method === 'GET' && (req.headers.accept ?? '').includes('text/html');
    // `/__/` is Firebase's sign-in handler, proxied when the auth domain is this server (vite.config.ts): never the app page.
    if (html && !/\.[a-z0-9]+$/i.test(path) && !path.startsWith('/@') && !path.startsWith('/api/') && !path.startsWith('/__/')) {
      const dir = path.endsWith('/') ? path : `${path}/`;
      req.url = (pagePaths.has(dir) ? `${dir}index.html` : '/app.html') + url.search;
    }
    next();
  };
  return {
    name: 'larmu-site-pages',
    transformIndexHtml: {
      order: 'pre',
      handler(html) {
        const marker = /<!--site:(\w+):(ko|en)-->/.exec(html);
        return marker ? renderSitePage(marker[1], marker[2]) : html;
      },
    },
    configureServer(server) { server.middlewares.use(route); },
    configurePreviewServer(server) { server.middlewares.use(route); },
  };
}
