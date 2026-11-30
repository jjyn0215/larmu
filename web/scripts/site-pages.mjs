// The public site (design/web-v2 공개 홈과 로그인 경로): the landing `/` · `/en/` and the policy pages `/privacy` · `/terms` ·
// `/support` (also under `/en/`). Plain HTML and CSS with one small script, no React: each entry file holds only a marker
// `<!--site:<page>:<lang>-->` and this Vite plugin writes the page from the UI contract's strings (web.site.*), the same in the
// dev server and the build. Vite then bundles its stylesheet and script like any page. Everything else is the app (app.html).
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

export const SITE_URL = 'https://larmu.app';
const STRINGS = fileURLToPath(new URL('../../ui-contract/i18n/strings.json', import.meta.url));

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
 * Sample screens in each language (public/site, captured from design/final's demo data — no real account): the Android ring
 * screen and the web's weekly schedule. Width × height of the 1x file; AVIF and WebP at 1x and 2x.
 */
const IMAGES = {
  ring: { w: 300, h: 666 },
  week: { w: 720, h: 353 },
};
function picture(name, lang, alt, { eager = false } = {}) {
  const { w, h } = IMAGES[name];
  const file = (width, ext) => `/site/${name}-${lang}-${width}.${ext}`;
  const set = (ext) => `${file(w, ext)} 1x, ${file(w * 2, ext)} 2x`;
  return `<picture><source type="image/avif" srcset="${set('avif')}"><source type="image/webp" srcset="${set('webp')}">` +
    `<img src="${file(w, 'webp')}" width="${w}" height="${h}" alt="${alt}" ` +
    `${eager ? 'fetchpriority="high"' : 'loading="lazy" decoding="async"'}></picture>`;
}

function head(t, lang, page, title, description) {
  const url = SITE_URL + pathFor(page, lang);
  const alternates = ['ko', 'en'].map((l) => `<link rel="alternate" hreflang="${l}" href="${SITE_URL}${pathFor(page, l)}">`).join('') +
    `<link rel="alternate" hreflang="x-default" href="${SITE_URL}${pathFor(page, 'ko')}">`;
  return `<meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="color-scheme" content="dark">` +
    `<meta name="referrer" content="no-referrer"><title>${title}</title><meta name="description" content="${description}">` +
    `<link rel="canonical" href="${url}">${alternates}` +
    `<meta property="og:type" content="website"><meta property="og:site_name" content="Larmu"><meta property="og:title" content="${title}">` +
    `<meta property="og:description" content="${description}"><meta property="og:url" content="${url}">` +
    `<meta property="og:image" content="${SITE_URL}/site/og-${lang}.jpg"><meta property="og:image:width" content="1200"><meta property="og:image:height" content="630">` +
    `<meta property="og:locale" content="${lang === 'ko' ? 'ko_KR' : 'en_US'}"><meta name="twitter:card" content="summary_large_image">` +
    `<link rel="stylesheet" href="/src/site/site.css"><script type="module" src="/src/site/site.ts"></script>`;
}

function top(t, lang, page, { anchors }) {
  const home = pathFor('landing', lang);
  return `<a class="skip-link" href="#main">${t('web.skipToMain')}</a>` +
    `<header class="site-top"><div class="site-top-in"><a class="site-brand" href="${home}"><img src="/site/logo.svg" width="28" height="28" alt=""><span>Larmu</span></a>` +
    (anchors ? `<nav class="site-anchors" aria-label="${t('web.site.nav.label')}"><a href="#features">${t('web.site.nav.features')}</a><a href="#faq">${t('web.site.nav.faq')}</a></nav>` : '<span class="site-gap"></span>') +
    `<a class="site-lang" href="${pathFor(page, other(lang))}" hreflang="${other(lang)}" lang="${other(lang)}" data-lang="${other(lang)}">${t('web.site.langSwitch')}</a>` +
    `<a class="btn btn-glass btn-sm" href="/login?lang=${lang}">${t('web.site.login')}</a></div></header>`;
}

function footer(t, lang, page) {
  return `<footer class="site-foot"><nav aria-label="${t('web.site.footer.label')}">` +
    `<a href="${pathFor('terms', lang)}">${t('web.site.footer.terms')}</a><a href="${pathFor('privacy', lang)}">${t('web.site.footer.privacy')}</a>` +
    `<a href="${pathFor('support', lang)}">${t('web.site.footer.support')}</a>` +
    `<a href="${pathFor(page, other(lang))}" hreflang="${other(lang)}" lang="${other(lang)}" data-lang="${other(lang)}">${t('web.site.langSwitch')}</a>` +
    `</nav><p>© Larmu</p></footer>`;
}

function landing(t, lang) {
  const features = [1, 2, 3, 4].map((i) => `<li class="site-feature"><h3>${t(`web.site.f${i}.title`)}</h3><p>${t(`web.site.f${i}.body`)}</p></li>`).join('');
  const faq = [1, 2, 3, 4].map((i) =>
    `<details class="site-faq-item"><summary>${t(`web.site.faq.q${i}`)}</summary><p>${t(`web.site.faq.a${i}`, { n: FREE_WEB_SESSIONS })}</p></details>`).join('');
  return `<!doctype html><html lang="${lang}" data-sky="dawn" data-theme="dark" data-site="landing"><head>` +
    head(t, lang, 'landing', t('web.site.meta.title'), t('web.site.meta.description')) + `</head><body>` +
    `<div class="sky sky-page" aria-hidden="true"></div>` + top(t, lang, 'landing', { anchors: true }) +
    `<main id="main" tabindex="-1">` +
    `<section class="site-hero" aria-labelledby="hero-title"><div class="site-hero-text">` +
    `<h1 id="hero-title">${t('web.site.hero.title')}</h1><p class="site-lead">${t('web.site.hero.body')}</p>` +
    `<div class="site-acts"><a class="btn btn-primary btn-lg" href="/login?lang=${lang}">${t('web.site.start')}</a>` +
    `<a class="btn btn-glass btn-lg" href="#android">${t('web.site.android.title')}</a></div>` +
    `<p class="site-note">${t('web.site.hero.androidNote')}</p></div>` +
    `<figure class="site-hero-shot">${picture('ring', lang, t('web.site.hero.sampleAlt'), { eager: true })}` +
    `<figcaption>${t('web.site.hero.sampleCaption')}</figcaption></figure></section>` +
    `<section id="features" class="site-section" aria-labelledby="features-title"><h2 id="features-title">${t('web.site.features.title')}</h2>` +
    `<ul class="site-features">${features}</ul></section>` +
    `<section id="how" class="site-section" aria-labelledby="how-title"><h2 id="how-title">${t('web.site.how.title')}</h2>` +
    `<ol class="site-steps"><li>${t('web.site.how.s1')}</li><li>${t('web.site.how.s2')}</li><li>${t('web.site.how.s3')}</li></ol>` +
    `<p class="site-note">${t('web.site.how.note')}</p><div class="site-shots">` +
    `<figure class="site-shot-phone">${picture('ring', lang, t('web.site.hero.sampleAlt'))}<figcaption>${t('web.site.how.androidCaption')}</figcaption></figure>` +
    `<figure class="site-shot-web">${picture('week', lang, t('web.site.how.webAlt'))}<figcaption>${t('web.site.how.webCaption')}</figcaption></figure>` +
    `</div></section>` +
    `<section id="android" class="site-section site-android" aria-labelledby="android-title"><h2 id="android-title">${t('web.site.android.title')}</h2>` +
    `<p>${t('web.site.android.body')}</p><a class="btn btn-glass" href="${pathFor('support', lang)}">${t('web.site.android.link')}</a></section>` +
    `<section id="faq" class="site-section" aria-labelledby="faq-title"><h2 id="faq-title">${t('web.site.faq.title')}</h2><div class="site-faq">${faq}</div></section>` +
    `</main>` + footer(t, lang, 'landing') + `</body></html>`;
}

function doc(t, lang, page) {
  const title = t(`web.site.${page}.title`);
  const body = page === 'support' ? `<p>${t('web.site.support.body')}</p>` : `<p>${t('web.site.doc.pending')}</p><p>${t('web.site.doc.contact')}</p>`;
  return `<!doctype html><html lang="${lang}" data-sky="dawn" data-theme="dark" data-site="${page}"><head>` +
    head(t, lang, page, `${title} · Larmu`, title) + `</head><body>` +
    `<div class="sky sky-page" aria-hidden="true"></div>` + top(t, lang, page, { anchors: false }) +
    `<main id="main" tabindex="-1" class="site-doc"><h1>${title}</h1>${body}` +
    `<p><a href="${pathFor('landing', lang)}">${t('web.site.doc.home')}</a></p></main>` + footer(t, lang, page) + `</body></html>`;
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
    if (html && !/\.[a-z0-9]+$/i.test(path) && !path.startsWith('/@') && !path.startsWith('/api/')) {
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
