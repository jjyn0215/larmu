// The public site (design/web-v2 공개 홈과 로그인 경로): the landing `/` · `/en/` and the policy pages `/privacy` · `/terms` ·
// `/support` (also under `/en/`). Plain HTML and CSS with one small script, no React: each entry file holds only a marker
// `<!--site:<page>:<lang>-->` and this Vite plugin writes the page from the UI contract's strings (web.site.*) — the terms and
// privacy policy from docs/legal (scripts/legal.mjs) — the same in the dev server and the build. Vite then bundles its
// stylesheet and script like any page. Everything else is the app (app.html).
// Languages (docs/i18n-plan.md 2.1, user decisions 2026-12-02): every shipped language of ui-contract/i18n/languages.json has
// its landing and support page under its path (`/ja/`…, ko at the root); the terms and privacy policy stay ko and en, and
// other languages link to en. hreflang lists every language a page has, x-default is en. A new language needs its entry
// files (`<id>/index.html`, `<id>/support/index.html`, a test checks them).
import { existsSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dictionaries } from './gen-strings.mjs';
import { legalPage, legalReleaseProblems } from './legal.mjs';
import { NOTICES_FILE } from './third-party.mjs';

export const SITE_URL = 'https://larmu.app';
const STRINGS = fileURLToPath(new URL('../../ui-contract/i18n/strings.json', import.meta.url));
/** ui-contract/i18n/languages.json: the site is in the shipped ones. */
export const LANGUAGES = JSON.parse(readFileSync(fileURLToPath(new URL('../../ui-contract/i18n/languages.json', import.meta.url)), 'utf8'));
export const SITE_LANGS = LANGUAGES.filter((l) => l.status === 'shipped').map((l) => l.id);
const languageOf = (id) => LANGUAGES.find((l) => l.id === id);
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

/** The terms and privacy policy: ko (the original) and en only (user decision 2026-12-02: not translated). */
export const POLICY_PAGES = ['privacy', 'terms'];
const hasPage = (page, lang) => !POLICY_PAGES.includes(page) || lang === 'ko' || lang === 'en';
const dir = (lang) => (languageOf(lang).site ? `${languageOf(lang).site}/` : '');

/** Site pages: path → entry file. The app answers every other path. */
export const SITE_PAGES = [
  ...SITE_LANGS.map((lang) => ({ page: 'landing', lang, path: `/${dir(lang)}`, file: `${dir(lang)}index.html` })),
  ...['privacy', 'terms', 'support'].flatMap((page) => SITE_LANGS.filter((lang) => hasPage(page, lang))
    .map((lang) => ({ page, lang, path: `/${dir(lang)}${page}/`, file: `${dir(lang)}${page}/index.html` }))),
];

const escape = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

function translator(lang) {
  const strings = JSON.parse(readFileSync(STRINGS, 'utf8'));
  // ko and en from strings.json (a missing string is an error); another language its dictionary, en filled in key by key.
  const dictionary = lang === 'ko' || lang === 'en' ? null : dictionaries({ drafts: true })[lang];
  const one = new Intl.PluralRules(lang);
  /** The text as written, parameters filled in, not escaped: for a parameter of another text (escaped once, by that one). */
  const text = (key, params = {}) => {
    const plural = typeof params.n === 'number' && strings[`${key}.one`] && (params.n === 1 && lang === 'ko' || one.select(params.n) === 'one') ? `${key}.one` : key;
    const found = dictionary ? dictionary[plural] : strings[plural]?.[lang];
    if (typeof found !== 'string') throw new Error(`site: no ${lang} string for ${key}`);
    return found.replace(/\{app\}/g, 'Larmu').replace(/\{(\w+)\}/g, (_, name) => String(params[name] ?? `{${name}}`));
  };
  return Object.assign((key, params = {}) => escape(text(key, params)), { text });
}

/** [page] in [lang]; a page the language does not have (the policies) is en's. */
const pathFor = (page, lang) => (SITE_PAGES.find((p) => p.page === page && p.lang === lang) ?? SITE_PAGES.find((p) => p.page === page && p.lang === 'en')).path;
/** The languages [page] exists in. */
const pageLangs = (page) => SITE_PAGES.filter((p) => p.page === page).map((p) => p.lang);
/** A picture made per language (Open Graph image, Play badge): [lang]'s when the file exists, else en's. */
const assetLang = (file) => (lang) => (existsSync(fileURLToPath(new URL(file(lang), import.meta.url))) ? lang : 'en');
const ogLang = assetLang((l) => `../public/site/og-${l}.jpg`);
const badgeLang = assetLang((l) => `../src/site/landing/badges/google-play-${l}.png`);

/**
 * The language switch of [page] in [lang]: with two languages a link to the other, named in its own language (as before);
 * with more, B2's select (design/landing-v4, user decision 2026-12-09): a button showing this page's language that opens a
 * listbox of every language the page has, each in its own name — a popover from 600 px up, a bottom sheet under that, keys as
 * in B2 (site/b2ui.ts). Choosing one goes to that language's page. Without script the button is hidden and the other languages
 * are plain links (<noscript>).
 */
export function langSwitch(cls, page, lang, langs = pageLangs(page), t = translator(lang)) {
  const link = (id, extra = '') => `<a${extra} href="${pathFor(page, id)}" hreflang="${id}" lang="${id}" data-lang="${id}">${escape(languageOf(id).native)}</a>`;
  const others = langs.filter((id) => id !== lang);
  if (others.length === 1) return link(others[0], ` class="${cls}"`);
  // Named as the language switch with the language shown (review 2026-12-02). Escaped once, by the outer text: its parameters
  // go in as written (review 2026-12-02: set.lang was escaped twice).
  const name = t('app.days.join', { a: t.text('set.lang'), b: languageOf(lang).native });
  const option = (id, i) => `<li class="opt" role="option" id="lang-o${i}" lang="${id}" aria-selected="${id === lang}" data-href="${pathFor(page, id)}" data-lang="${id}">` +
    `<span>${escape(languageOf(id).native)}</span>${CHECK}</li>`;
  return `<div class="${cls} site-langs" data-lang-picker><button type="button" class="pick" aria-haspopup="listbox" aria-expanded="false" aria-controls="lang-lb" ` +
    `aria-label="${name}" data-title="${t('set.lang')}" data-close="${t('common.close')}"><span class="pv" lang="${lang}">${escape(languageOf(lang).native)}</span>${CHEVRON}</button>` +
    `<ul class="listbox" id="lang-lb" role="listbox" tabindex="-1" aria-label="${t('set.lang')}" hidden>${langs.map(option).join('')}</ul>` +
    `<noscript><span class="site-langs-plain">${others.map((id) => link(id)).join('')}</span></noscript></div>`;
}
/** B2's icons (design/web-v4/shared/core.js: a 24 grid, 1.75 strokes; drawn by .ic in site/b2.css). */
const icon = (d, size = 20, cls = '') => `<svg class="ic${cls ? ` ${cls}` : ''}" viewBox="0 0 24 24" width="${size}" height="${size}" aria-hidden="true" focusable="false"><path d="${d}"/></svg>`;
const CHEVRON = icon('M5 9l7 7 7-7', 16, 'chev');
const CHECK = icon('M5 12.5l4.5 4.5L19 7.5', 16, 'ok-ic');

/**
 * Where the download buttons go (user decision 2026-12-02: the buttons stay as they look while a link does not exist yet).
 * Without an address a button is a placeholder link (`<a>` without `href`, HTML's own placeholder): it looks the same, is not
 * focusable and goes nowhere — no `#` jump. Fill these in when the store page and the files are published.
 */
export const DOWNLOADS = { play: null, deb: null, appimage: null };
/** The free plan's alarm devices and ringing browsers (src/session/plan.ts FREE_PLAN; a unit test keeps them equal). */
export const FREE_ALARM_DEVICES = 3;
export const FREE_WEB_RINGERS = 1;

function head(t, lang, page, title, description, assets, landingGis = false) {
  const url = SITE_URL + pathFor(page, lang);
  // x-default: en, for a visitor in a language the site does not have (user decision 2026-12-02); ko stays the root.
  const alternates = pageLangs(page).map((l) => `<link rel="alternate" hreflang="${l}" href="${SITE_URL}${pathFor(page, l)}">`).join('') +
    `<link rel="alternate" hreflang="x-default" href="${SITE_URL}${pathFor(page, 'en')}">`;
  // With Google's sign-in button (a build with VITE_LANDING_GIS=1) the landing hands Google its origin, never a path
  // (strict-origin): the button checks the page's origin from the referrer and refuses without it (gis.ts). Otherwise, and on
  // the other pages, nothing is sent (Caddy's no-referrer).
  const referrer = page === 'landing' && landingGis ? 'strict-origin' : 'no-referrer';
  return `<meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="color-scheme" content="light dark"><script src="${SCHEME_SCRIPT}"></script>` +
    `<meta name="referrer" content="${referrer}"><title>${title}</title><meta name="description" content="${description}">` +
    `<link rel="icon" type="image/png" sizes="32x32" href="/favicon-32.png?v=${ICON_VERSION}">` +
    `<link rel="icon" type="image/svg+xml" sizes="any" href="/favicon.svg?v=${ICON_VERSION}">` +
    `<link rel="apple-touch-icon" sizes="180x180" href="/apple-touch-icon.png?v=${ICON_VERSION}">` +
    `<link rel="canonical" href="${url}">${alternates}` +
    `<meta property="og:type" content="website"><meta property="og:site_name" content="Larmu"><meta property="og:title" content="${title}">` +
    `<meta property="og:description" content="${description}"><meta property="og:url" content="${url}">` +
    `<meta property="og:image" content="${SITE_URL}/site/og-${ogLang(lang)}.jpg?v=${ICON_VERSION}"><meta property="og:image:width" content="1200"><meta property="og:image:height" content="630">` +
    `<meta property="og:locale" content="${languageOf(lang).og}"><meta name="twitter:card" content="summary_large_image">` +
    `<link rel="stylesheet" href="${assets.css}"><script type="module" src="${assets.js}"></script>`;
}
const SITE_ASSETS = { css: '/src/site/site.css', js: '/src/site/site.ts' };
const LANDING_ASSETS = { css: '/src/site/landing/landing.css', js: '/src/site/landing/landing.ts' };

function top(t, lang, page) {
  const home = pathFor('landing', lang);
  return `<a class="skip-link" href="#main">${t('web.skipToMain')}</a>` +
    `<header class="site-top"><div class="site-top-in"><a class="site-brand" href="${home}">${logo(28)}<span>Larmu</span></a>` +
    langSwitch('site-lang', page, lang, undefined, t) +
    `<a class="btn" href="/login?lang=${lang}">${t('web.site.login')}</a></div></header>`;
}

function footer(t, lang) {
  return `<footer class="site-foot"><div class="site-foot-in"><nav aria-label="${t('web.site.footer.label')}">` +
    `<a href="${pathFor('terms', lang)}">${t('web.site.footer.terms')}</a><a href="${pathFor('privacy', lang)}">${t('web.site.footer.privacy')}</a>` +
    `<a href="${pathFor('support', lang)}">${t('web.site.footer.support')}</a>${licenses(t)}</nav><p>© Larmu</p></div></footer>`;
}
/** The licences of the software and fonts the site ships (scripts/third-party.mjs writes the file at build). */
const licenses = (t) => `<a href="/${NOTICES_FILE}" type="text/plain">${t('web.site.footer.licenses')}</a>`;

/** The policy pages' frame: light, no sky (design/web-v3 1안). The landing has its own (landing()). */
const page = (t, lang, name, title, description, main) =>
  `<!doctype html><html lang="${lang}" data-site="${name}"><head>` + head(t, lang, name, title, description, SITE_ASSETS) + `</head><body>` +
  top(t, lang, name) + main + footer(t, lang) + `</body></html>`;

/** A download button: with an address a link, without one HTML's placeholder link (no `href`: not focusable, goes nowhere). */
const download = (cls, url, inner) => `<a class="${cls}"${url ? ` href="${escape(url)}"` : ''}>${inner}</a>`;
const DL_ICON = icon('M12 4v11m0 0l-4.5-4.5M12 15l4.5-4.5M5 19.5h14', 18);
const OUT_ICON = icon('M7 17L17 7m0 0H9m8 0v8', 18);
const NEXT_ICON = icon('M9 5l7 7-7 7', 18);
/** The moon button's two states (B2's sun and moon): the one shown is the page's light or dark now. */
const MOON_ICON = icon('M12 8a4 4 0 1 1 0 8 4 4 0 0 1 0-8zM12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4', 20, 'i-sun') +
  icon('M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z', 20, 'i-moon');
const L = '/src/site/landing';
/** Google Play's badge files as published (their own transparent margin included: not cropped, not redrawn). */
const play = (t, lang) => download('lp-play', DOWNLOADS.play,
  `<img src="${L}/badges/google-play-${badgeLang(lang)}.png" width="646" height="250" alt="${t('web.landing.play')}">`);

/**
 * The hero title's key word in each language (user decision 2026-12-09, design/landing-text-fx `grad`): wrapped as written (the
 * text does not change) for its two-ink gradient (landing.css .lp-em). A language without its word here shows the title plain.
 */
export const KEY_WORD = { ko: '함께', en: 'shared', ja: '一緒に' };
const emphasize = (title, lang) => (KEY_WORD[lang] && title.includes(KEY_WORD[lang]) ? title.replace(KEY_WORD[lang], `<span class="lp-em">${KEY_WORD[lang]}</span>`) : title);

/** The words the landing's Google button may need after the page is built (site/landing/signIn.ts reads them by key). */
const GSI_WORDS = ['web.signingIn', 'web.signInFailed', 'offline.login', 'web.deletionPending', 'web.signInUnavailable', 'web.popupBlocked',
  'web.signup.expired', 'web.signup.nameRule', 'inv.needName', 'web.signup.create', 'web.signup.creating'];

/**
 * Google's sign-in button on the landing (user decision 2026-12-09), under the hero's title — only in a build with
 * `VITE_LANDING_GIS=1` (the release build has it since the privacy policy names what Google receives then, user decision
 * 2026-12-09, deploy/README; the dev server always has the markup, for the mock). Unseen until the script knows this browser is not signed in and Google drew
 * its button (site/landing/signIn.ts, session/gis.ts) — without a client ID, a script, or Google's answer it never shows, and the
 * page's sign-in links stay as they are. Its place is laid out from the first paint (`data-wait`: transparent, out of reach and
 * unannounced — `aria-hidden`, `inert` — never gone or `visibility: hidden`, as Google sizes its button only where it can be
 * seen) and kept when the button never comes, so the hero never moves for it (landing.css, release 0.2.4). The free plan's sign-in limit comes right before the button, as on the sign-in page
 * (FR-031). A Google account without a Larmu account gets the sign-up step here, in a dialog (the same fields and words as the
 * app's, web.signup.*).
 */
function gsi(t, lang) {
  const doc = (page) => pathFor(page, lang);
  const signup = `<dialog class="lp-signup dlg" aria-labelledby="lp-signup-title"><form method="dialog" novalidate>` +
    `<h2 id="lp-signup-title" tabindex="-1">${t('web.signup.head')}</h2><label for="lp-signup-name">${t('web.signup.nameLabel')}</label>` +
    `<input id="lp-signup-name" class="input" name="name" autocomplete="name" maxlength="80" placeholder="${t('inv.displayPh')}" aria-describedby="lp-signup-hint">` +
    `<p id="lp-signup-hint" class="lp-signup-small">${t('web.signup.nameHint')}</p><p class="lp-signup-error" role="alert" hidden></p>` +
    `<p class="lp-signup-small">${t('web.signup.policy')}</p><p class="lp-signup-links">` +
    `<a href="${doc('terms')}" target="_blank" rel="noopener noreferrer">${t('web.site.footer.terms')}</a>` +
    `<a href="${doc('privacy')}" target="_blank" rel="noopener noreferrer">${t('web.site.footer.privacy')}</a></p>` +
    `<div class="lp-signup-acts dlg-a"><button type="button" class="btn lp-signup-cancel">${t('common.cancel')}</button>` +
    `<button type="submit" class="btn primary lp-signup-create">${t('web.signup.create')}</button></div></form></dialog>`;
  return `<div class="lp-gsi" data-wait aria-hidden="true" inert><p class="lp-gsi-limit">${t('web.login.limit', { n: FREE_WEB_SESSIONS })}</p>` +
    `<div class="lp-gsi-slot"></div><p class="lp-gsi-note" aria-live="polite"></p>` +
    `<template class="lp-gsi-words">${GSI_WORDS.map((k) => `<p data-key="${k}">${t(k)}</p>`).join('')}</template>` +
    `<template class="lp-gsi-signup">${signup}</template></div>`;
}

/**
 * The landing (design/web-v3/landing-motion/claude3, user decision 2026-12-02; B2 and the morning sky, design/landing-v4,
 * 2026-12-09): one screen per chapter on a sky, a sticky WebGL stage of phones under the text (site/landing/stage.ts), the
 * hero's still painted at once. Chapters: the hero, five features (same time, choose, dismiss your own, offline, the web), three
 * steps, scenes, getting Larmu — then questions. Each section names its stage of the story (`data-sky`); light shows the morning
 * sky's bright side of it, dark the night sky everywhere (scripts/landing-sky.mjs). Controls and text are B2's (site/b2.css).
 * Without 3D a section shows its still (`lp-still`) beside the text, the one for light or dark (`<picture>`, landing.ts follows
 * a pinned choice). Download buttons wait for their addresses (DOWNLOADS).
 */
function landing(t, lang, landingGis) {
  const home = pathFor('landing', lang);
  const login = `/login?lang=${lang}`;
  const head_ = head(t, lang, 'landing', t('web.site.meta.title'), t('web.site.meta.description'), LANDING_ASSETS, landingGis);
  // A still: light by default, dark under the system's dark (landing.ts rewrites the source's media for a pinned choice). The
  // last chapter's is the phone's back: the same in both.
  const still = (n, both = true) => both
    ? `<picture class="lp-pic"><source media="(prefers-color-scheme: dark)" srcset="${L}/posters/${n}.webp" data-scheme="dark">` +
      `<img class="lp-still" src="${L}/posters/${n}-light.webp" alt="" loading="lazy" decoding="async"></picture>`
    : `<img class="lp-still" src="${L}/posters/${n}.webp" alt="" loading="lazy" decoding="async">`;
  const sr = (key) => `<p class="lp-sr">${t(key)}</p>`;
  const chapter = (id, sky, title, body, extra = '') =>
    `<section class="lp-section lp-chapter${id.cls ? ` ${id.cls}` : ''}"${id.id ? ` id="${id.id}"` : ''} data-sky="${sky}" aria-labelledby="${id.h}">` +
    `<div class="lp-copy"><h2 id="${id.h}" class="lp-rise">${title}</h2>${body}</div>${extra}</section>`;
  const bar = `<header class="lp-bar"><div class="lp-bar-in">` +
    `<a class="lp-brand" href="${home}">${logo(28)}<span>Larmu</span></a>` +
    `<nav class="lp-nav" aria-label="${t('web.landing.nav.label')}"><a href="#features">${t('web.landing.nav.features')}</a>` +
    `<a href="#start">${t('web.landing.nav.start')}</a><a href="#download">${t('web.landing.nav.download')}</a><a href="#faq">${t('web.landing.nav.faq')}</a></nav>` +
    `<div class="lp-tools"><button class="icon-btn lp-moon" type="button" aria-pressed="false" aria-label="${t('web.landing.dark')}" data-tip="${t('web.landing.dark')}" hidden>${MOON_ICON}</button>` +
    langSwitch('lp-lang', 'landing', lang, undefined, t) +
    `<a class="btn primary lp-login" href="${login}">${t('web.site.login')}</a></div></div></header>`;
  // The hero's still in the screen's shape and the page's light or dark; the first paint (LCP): one of the four, at once.
  const NARROW = '(max-aspect-ratio: 11/10)', DARK = '(prefers-color-scheme: dark)';
  const hero = `<section class="lp-section lp-hero" id="top" data-sky="dawn" aria-labelledby="hero-title">` +
    `<div class="lp-frame" aria-hidden="true"><p class="lp-giant"><span>07</span><span>:</span><span>00</span></p>` +
    `<picture class="lp-hero-still"><source media="${NARROW} and ${DARK}" srcset="${L}/posters/hero-narrow.webp" data-scheme="dark" data-media="${NARROW}">` +
    `<source media="${NARROW}" srcset="${L}/posters/hero-narrow-light.webp"><source media="${DARK}" srcset="${L}/posters/hero-wide.webp" data-scheme="dark">` +
    `<img src="${L}/posters/hero-wide-light.webp" alt="" fetchpriority="high" decoding="async"></picture></div>` +
    `<div class="lp-copy"><h1 id="hero-title">${emphasize(t('web.site.hero.title'), lang)}</h1><div class="lp-hero-side"><p class="lp-lead">${t('web.landing.hero.lead')}</p>` +
    `<div class="lp-actions">${play(t, lang)}<a class="btn text lp-text-link" href="${login}">${t('web.site.start')}${NEXT_ICON}</a></div></div>${landingGis ? gsi(t, lang) : ''}` +
    `${sr('web.landing.alt.hero')}</div></section>`;
  const steps = `<ol class="lp-steps">${[1, 2, 3].map((n) => `<li><strong>${t(`web.landing.steps.s${n}`)}</strong><span>${t(`web.landing.steps.s${n}Body`)}</span></li>`).join('')}</ol>`;
  const scene = (key, time) => `<li><p class="lp-time">${time}</p><h3>${t(`web.landing.scenes.${key}`)}</h3>` +
    `<p class="lp-when">${t(`web.landing.scenes.${key}When`)}</p><p>${t(`web.landing.scenes.${key}Body`)}</p></li>`;
  const platform = (name, actions, note) => `<div class="lp-pf"><dt>${name}</dt><dd class="lp-pf-actions">${actions}</dd><dd class="lp-pf-note">${note}</dd></div>`;
  const get = `<dl class="lp-platforms">` +
    platform('Android', play(t, lang), t('web.landing.get.android')) +
    platform('Linux', download('btn lg lp-dl', DOWNLOADS.deb, `${DL_ICON}<span>.deb</span>`) + download('btn lg lp-dl', DOWNLOADS.appimage, `${DL_ICON}<span>AppImage</span>`), t('web.landing.get.linux')) +
    platform(t('web.landing.get.webName'), `<a class="btn lg lp-dl" href="${login}"><span>${t('web.site.start')}</span>${OUT_ICON}</a>`, t('web.landing.get.web')) +
    `</dl><ul class="lp-plan"><li><strong>${t('web.landing.plan.name')}</strong></li><li>${t('web.landing.plan.devices', { n: FREE_ALARM_DEVICES })}</li>` +
    `<li>${t('web.landing.plan.browsers', { n: FREE_WEB_RINGERS })}</li><li>${t('web.landing.plan.sessions', { n: FREE_WEB_SESSIONS })}</li></ul>`;
  const faq = `<section class="lp-section lp-faq" id="faq" data-sky="night" aria-labelledby="faq-title"><div class="lp-copy">` +
    `<h2 id="faq-title" class="lp-rise">${t('web.landing.faq.title')}</h2><div class="lp-qa">` +
    [1, 2, 3, 4, 5].map((n) => `<details${n === 1 ? ' open' : ''}><summary><span>${t(`web.landing.faq.q${n}`)}</span>${icon('M5 9l7 7 7-7', 20, 'chev')}</summary>` +
      `<p>${t(`web.landing.faq.a${n}`)}</p></details>`).join('') +
    `</div></div></section>`;
  const foot = `<footer class="lp-section lp-foot" data-sky="night"><div class="lp-foot-in"><nav aria-label="${t('web.site.footer.label')}">` +
    `<a href="${pathFor('terms', lang)}">${t('web.site.footer.terms')}</a><a href="${pathFor('privacy', lang)}">${t('web.site.footer.privacy')}</a>` +
    `<a href="${pathFor('support', lang)}">${t('web.site.footer.support')}</a>${licenses(t)}</nav><p>© Larmu</p><p class="lp-legal">${t('web.landing.legal')}</p></div></footer>`;

  return `<!doctype html><html lang="${lang}" data-site="landing"><head>${head_}</head><body class="lp">` +
    `<a class="skip-link" href="#main">${t('web.skipToMain')}</a>` +
    `<div class="lp-sky" aria-hidden="true"><div class="lp-sky-a" data-sky="dawn"></div><div class="lp-sky-b" data-sky="dawn"></div></div>` + bar +
    `<main id="main" tabindex="-1"><div class="lp-story"><div class="lp-stage" aria-hidden="true"><canvas class="lp-gl"></canvas></div>` + hero +
    chapter({ id: 'features', h: 'same-title' }, 'dawn', t('web.landing.same.title'), `<p>${t('web.landing.same.body')}</p>${sr('web.landing.alt.same')}`, still('ch1')) +
    chapter({ h: 'choose-title' }, 'first-light', t('web.site.join.title'), `<p>${t('web.landing.choose.body')}</p>${sr('web.landing.alt.choose')}`, still('ch2')) +
    chapter({ h: 'own-title' }, 'first-light', t('web.landing.own.title'),
      `<p>${t('web.landing.own.body')}</p><p class="lp-note">${t('web.landing.own.note')}</p>${sr('web.landing.alt.own')}`, still('ch3')) +
    chapter({ h: 'offline-title' }, 'first-light', t('web.landing.offline.title'),
      `<p>${t('web.landing.offline.body')}</p><p class="lp-note">${t('web.landing.offline.note')}</p>${sr('web.landing.alt.offline')}`, still('ch4')) +
    chapter({ h: 'web-title' }, 'first-light', t('web.landing.web.title'),
      `<p>${t('web.landing.web.body')}</p><a class="btn primary lg lp-btn" href="${login}">${t('web.site.start')}</a>${sr('web.landing.alt.web')}`, still('ch5')) +
    chapter({ id: 'start', h: 'steps-title' }, 'day', t('web.landing.steps.title'), steps + sr('web.landing.alt.steps'), still('ch6')) +
    `<section class="lp-section lp-chapter lp-scenes" data-sky="day" aria-labelledby="scenes-title"><div class="lp-copy">` +
    `<h2 id="scenes-title" class="lp-rise">${t('web.landing.scenes.title')}</h2><ul class="lp-scene-list">` +
    scene('family', '07:30') + scene('study', '05:50') + scene('run', '06:30') + `</ul></div></section>` +
    chapter({ id: 'download', h: 'get-title', cls: 'lp-get' }, 'night', t('web.landing.get.title'), get + sr('web.landing.alt.get'), still('ch8', false)) +
    `</div>` + faq + `</main>` + foot + `</body></html>`;
}

/** Who runs the service and how to reach them (user decision 2026-12-01: published on purpose). */
const mailto = `<a href="mailto:${OPERATOR.email}">${OPERATOR.email}</a>`;
const operatorFacts = (t) => `<dl class="site-facts"><div><dt>${t('web.site.op.label')}</dt><dd>${OPERATOR.name}</dd></div>` +
  `<div><dt>${t('web.site.op.contact')}</dt><dd>${mailto}</dd></div></dl>`;

/**
 * How to delete the account without the app (Play's account deletion URL: `/support/#delete`, docs/play/data-safety.md 4):
 * the app's path in its own words (set.title > data.title > data.deleteAccount), the web's account page, an email when neither
 * signs in, then when each way takes effect (the app or web at once and within 7 days, email within 10 days after checking it is
 * the person: privacy policy 4 "계정을 삭제하면" and 8) and what stays.
 */
const accountDeletion = (t) => {
  const path = (...steps) => steps.join(' &gt; ');
  return `<section id="delete" aria-labelledby="delete-title"><h2 id="delete-title">${t('web.site.support.delete.title')}</h2>` +
    `<dl class="site-facts"><div><dt>${t('web.site.support.delete.app')}</dt><dd>${path(t('set.title'), t('data.title'), t('data.deleteAccount'))}</dd></div>` +
    `<div><dt>${t('web.site.support.delete.web')}</dt><dd>${path('<a href="/account">larmu.app/account</a>', t('data.deleteAccount'))}</dd></div>` +
    `<div><dt>${t('web.site.support.delete.mail')}</dt><dd>${t('web.site.support.delete.mailBody')} ${mailto}</dd></div></dl>` +
    `<ul><li>${t('web.site.support.delete.now')}</li><li>${t('web.site.support.delete.mailDays')}</li><li>${t('web.site.support.delete.kept')}</li></ul></section>`;
};

/**
 * A policy page or the support page. The terms and the privacy policy are docs/legal's Markdown (scripts/legal.mjs: the
 * reviewed text as published, ko and en only); support is the UI contract's strings.
 */
function doc(t, lang, name) {
  const legal = POLICY_PAGES.includes(name) ? legalPage(name, lang) : null;
  const title = legal ? legal.title : t(`web.site.${name}.title`);
  const body = legal ? legal.html : `<p>${t('web.site.support.body')}</p>${operatorFacts(t)}${accountDeletion(t)}`;
  return page(t, lang, name, `${title} - Larmu`, title, `<main id="main" tabindex="-1" class="site-doc${legal ? ' site-legal' : ''}"><h1>${title}</h1>${body}` +
    `<p><a href="${pathFor('landing', lang)}">${t('web.site.doc.home')}</a></p></main>`);
}

/**
 * The HTML of [page] in [lang] (exported for tests). [landingGis]: the landing has Google's sign-in button (its markup and the
 * strict-origin referrer it needs); off unless the build turns it on (VITE_LANDING_GIS=1, [sitePages]).
 */
export function renderSitePage(page, lang, { landingGis = false } = {}) {
  const t = translator(lang);
  return page === 'landing' ? landing(t, lang, landingGis) : doc(t, lang, page);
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
  /** Google's button on the landing: a build with VITE_LANDING_GIS=1 (shell or .env files), and always in the dev server (mock). */
  let landingGis = false;
  return {
    name: 'larmu-site-pages',
    configResolved(config) {
      landingGis = config.env.VITE_LANDING_GIS === '1' || config.command === 'serve';
    },
    // A release build (deploy) never publishes a policy with a decision still open (scripts/legal.mjs placeholders).
    buildStart() {
      if (process.env.LARMU_RELEASE !== '1') return;
      const problems = legalReleaseProblems();
      if (problems.length) this.error(`the terms or privacy policy are not ready to publish:\n${problems.join('\n')}`);
    },
    transformIndexHtml: {
      order: 'pre',
      handler(html) {
        const marker = /<!--site:(\w+):([A-Za-z-]+)-->/.exec(html);
        return marker ? renderSitePage(marker[1], marker[2], { landingGis }) : html;
      },
    },
    configureServer(server) { server.middlewares.use(route); },
    configurePreviewServer(server) { server.middlewares.use(route); },
  };
}
