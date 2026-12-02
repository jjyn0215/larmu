import { describe, expect, it } from 'vitest';
// @ts-expect-error — a plain ES module of the build (scripts/), typed by use here
import { DOWNLOADS, FREE_ALARM_DEVICES, FREE_WEB_RINGERS, FREE_WEB_SESSIONS, ICON_VERSION, langSwitch, POLICY_PAGES, renderSitePage, SITE_LANGS, SITE_PAGES, SITE_URL } from '../../scripts/site-pages.mjs';
import { readFileSync } from 'node:fs';
import { existsSync } from 'node:fs';
import { LANGS, language, type Lang } from '../i18n/languages';
import { FREE_PLAN } from '../session/plan';

/* Web v2 step 2: the public site's pages as the build writes them (scripts/site-pages.mjs). */
type Page = { page: string; lang: Lang; path: string; file: string };
const pages = SITE_PAGES as Page[];
const meta = (html: string, attr: string, name: string) => new RegExp(`<meta ${attr}="${name}" content="([^"]*)"`).exec(html)?.[1];

describe('public site pages', () => {
  it.each(pages.map((p) => [p.path, p] as const))('%s: language, title, description, canonical, its languages/x-default, Open Graph', (_path, p) => {
    const html: string = renderSitePage(p.page, p.lang);
    expect(html.startsWith('<!doctype html><html lang="' + p.lang + '"')).toBe(true);
    expect(html).toMatch(/<title>[^<{]+<\/title>/);
    expect(meta(html, 'name', 'description')).toBeTruthy();
    expect(html).toContain(`<link rel="canonical" href="${SITE_URL}${p.path}">`);
    for (const other of pages.filter((q) => q.page === p.page)) {
      expect(html).toContain(`<link rel="alternate" hreflang="${other.lang}" href="${SITE_URL}${other.path}">`);
    }
    // x-default is en (user decision 2026-12-02: a visitor in a language the site does not have reads English).
    expect(html).toContain(`hreflang="x-default" href="${SITE_URL}${pages.find((q) => q.page === p.page && q.lang === 'en')!.path}"`);
    expect(meta(html, 'property', 'og:locale')).toBe(language(p.lang).og);
    expect(meta(html, 'property', 'og:url')).toBe(SITE_URL + p.path);
    // The language's own picture when the file exists (ko, en today), else en's.
    const og = existsSync(new URL(`../../public/site/og-${p.lang}.jpg`, import.meta.url)) ? p.lang : 'en';
    expect(meta(html, 'property', 'og:image')).toBe(`${SITE_URL}/site/og-${og}.jpg?v=${ICON_VERSION}`);
    expect(html).not.toContain('noindex');
    // Every string filled, nothing inline that the CSP would refuse, nothing of the app.
    expect(html).not.toMatch(/\{\w+\}|\{\{/);
    expect(html).not.toMatch(/<script(?![^>]*\bsrc=)/);
    expect(html).not.toMatch(/\sstyle=/);
    expect(html).not.toMatch(/main\.tsx|id="root"/);
    expect(html).toContain('<a href="/third-party-notices.txt" type="text/plain">'); // every page links the licences
  });

  it('landing (claude3, user decision 2026-12-02): the hero, five features, steps, scenes, getting Larmu, questions — each section on its sky; links carry the language', () => {
    for (const lang of ['ko', 'en'] as const) {
      const html: string = renderSitePage('landing', lang);
      expect(html.match(/href="\/login\?lang=(\w+)"/g)?.every((m) => m.endsWith(`lang=${lang}"`))).toBe(true);
      expect(html.match(/href="\/login\?lang=/g)!.length).toBeGreaterThanOrEqual(3); // the bar, the hero, the web chapter
      // One screen per chapter, each naming its stage of the app's sky and its text theme; the story runs from dawn to night.
      const sections = [...html.matchAll(/<section class="lp-section[^"]*"(?: id="(\w+)")? data-sky="([\w-]+)" data-theme="(dark|light)"/g)];
      expect(sections.map((m) => m[2])).toEqual(['dawn', 'dawn', 'first-light', 'first-light', 'first-light', 'first-light', 'day', 'day', 'night', 'night']);
      expect(sections.map((m) => m[1]).filter(Boolean)).toEqual(['top', 'features', 'start', 'download', 'faq']);
      for (const id of ['features', 'start', 'download', 'faq']) expect(html).toContain(`<a href="#${id}">`); // the bar's anchors
      expect(html).toMatch(/<footer class="lp-section lp-foot" data-sky="night" data-theme="dark">/);
      for (const page of ['terms', 'privacy', 'support']) expect(html).toContain(`<a href="${pages.find((q) => q.page === page && q.lang === lang)!.path}">`);
      expect(html).toContain(`<a href="/third-party-notices.txt" type="text/plain">${lang === 'ko' ? '오픈소스 라이선스' : 'Open source licenses'}</a>`);
      expect(html).toContain(lang === 'ko' ? '그룹 알람 시간을 함께 정하세요' : 'Set a shared alarm time');
      expect(html).toContain(lang === 'ko' ? '웹에서 일정 관리' : 'Manage schedules');
      expect(html).toContain(`<title>${lang === 'ko' ? 'Larmu - 그룹 알람' : 'Larmu - Group alarms'}</title>`);
      expect(html).not.toMatch(/·|비공개 테스트|closed testing|Coming soon|준비 중/);
      expect(html).toContain('<meta name="color-scheme" content="light dark"><script src="/scheme.js?v=1"></script>'); // this browser's choice before paint
      expect(html).toContain('<link rel="stylesheet" href="/src/site/landing/landing.css"><script type="module" src="/src/site/landing/landing.ts"></script>');
      // The hero's still is the one picture fetched at once; the chapters' stills (shown without 3D) wait.
      expect(html.match(/fetchpriority="high"/g)).toHaveLength(1);
      expect(html).toMatch(/<source media="\(max-aspect-ratio: 11\/10\)" srcset="\/src\/site\/landing\/posters\/hero-narrow\.webp"><img src="\/src\/site\/landing\/posters\/hero-wide\.webp" alt="" fetchpriority="high"/);
      expect(html.match(/<img class="lp-still" src="[^"]+" alt="" loading="lazy"/g)).toHaveLength(7);
      // The 3D stage and the stills are decoration; what they show is said in text.
      expect(html).toContain('<div class="lp-stage" aria-hidden="true"><canvas class="lp-gl"></canvas></div>');
      expect(html.match(/<p class="lp-sr">/g)).toHaveLength(8);
      // Download buttons without an address yet are HTML's placeholder links: they look the same and go nowhere (no '#').
      expect(html).not.toMatch(/href="#"/);
      expect(html.match(/<a class="lp-play">/g)).toHaveLength(2);
      expect(html.match(/<a class="lp-dl">/g)).toHaveLength(2);
      // Google Play's badge files as published (not cropped): the same size for both languages.
      expect(html).toContain(`<img src="/src/site/landing/badges/google-play-${lang}.png" width="646" height="250"`);
      expect(html).toContain(lang === 'ko' ? '알람 받는 기기 3대' : '3 devices that receive alarms');
      expect(html).toContain(lang === 'ko' ? '울리는 웹 브라우저 1개' : '1 browser that rings');
      expect(html).toContain(lang === 'ko' ? '웹 로그인 1곳' : '1 web sign-in');
      // The free plan's answer names its limits without claiming they are the only ones (the terms list groups too).
      expect(html).toContain(lang === 'ko' ? '알람 받는 기기, 웹 로그인, 그룹 수 같은 사용량에 한도가 있어요' : 'usage limits, such as on devices that receive alarms, web sign-ins and groups');
      // The skip link carries the dark theme's colours (it sits outside every section).
      expect(html).toContain('<a class="skip-link" href="#main" data-theme="dark">');
      expect(html.match(/<details( open)?>/g)).toHaveLength(5); // the questions (the language menu is a details of its own)
      expect(html.match(/<details open>/g)).toHaveLength(1);
      expect(html.match(/<h1[ >]/g)).toHaveLength(1);
    }
  });

  it('privacy (Google brand verification): what Google sign-in gives, what for, keeping and deleting, processors, whom to ask', () => {
    for (const lang of ['ko', 'en'] as const) {
      const html: string = renderSitePage('privacy', lang);
      expect(html.match(/<h2 id="pv-/g)).toHaveLength(5);
      expect(html).toContain(lang === 'ko' ? 'Google 로그인으로 받는 이름, 이메일 주소, Google 계정 식별자' : 'From Google sign-in: your name, email address and Google account ID');
      // 2026-12-02 devices cleanup: a reinstall is the same phone — only a hash of the device identifier is kept.
      expect(html).toContain(lang === 'ko' ? 'Android 기기 식별자의 변환(해시) 값' : 'A hashed form of the Android device identifier');
      expect(html).toContain(lang === 'ko' ? '광고나 판매에는 쓰지 않아요' : 'Never for ads or sale');
      expect(html).toContain(lang === 'ko' ? 'Google(Firebase)' : 'Google (Firebase)');
      expect(html).toContain(lang === 'ko' ? '7일 안에 지우고' : 'erase it within 7 days');
      expect(html).toContain(lang === 'ko' ? '계정 화면에서 내려받거나 지울 수 있고' : 'download or delete your data on the account page');
      expect(html).toContain(lang === 'ko' ? '개인정보 보호책임자' : 'Privacy contact');
      expect(html).toContain('<a href="mailto:jjyn0215@gmail.com">jjyn0215@gmail.com</a>');
      expect(html).not.toMatch(/출시 전|before launch|Coming soon|·/);
    }
  });

  it('terms and support name the operator and the contact (published on purpose, user decision 2026-12-01)', () => {
    for (const page of ['terms', 'support']) {
      for (const lang of ['ko', 'en'] as const) {
        const html: string = renderSitePage(page, lang);
        expect(html).toMatch(/<dl class="site-facts"><div><dt>[^<]+<\/dt><dd>Larmu<\/dd><\/div><div><dt>[^<]+<\/dt><dd><a href="mailto:jjyn0215@gmail\.com">/);
        expect(html).not.toMatch(/문의 방법은|How to contact us will be posted|·/);
      }
    }
  });

  it('terms: the service, the account, what we ask, no promise an alarm rings and the liability, free use, changes, contact', () => {
    for (const lang of ['ko', 'en'] as const) {
      const html: string = renderSitePage('terms', lang);
      expect(html.match(/<h2 id="tm-/g)).toHaveLength(7);
      expect(html).toContain(lang === 'ko' ? '늦거나 울리지 않을 수 있어요' : 'may be late or not ring');
      expect(html).toContain(lang === 'ko' ? '탭이 열려 있을 때만 울려요' : 'ring only while the tab is open');
      expect(html).toContain(lang === 'ko' ? '법이 허용하는 범위에서' : 'To the extent the law allows');
      expect(html).toContain(lang === 'ko' ? '시행일 2026년 12월 2일' : 'Effective December 2, 2026');
      expect(html).not.toMatch(/준비 중|Coming soon|초안|draft|·/i);
    }
  });

  it('the limits on the public pages are the free plan’s', () => {
    expect(FREE_WEB_SESSIONS).toBe(FREE_PLAN.webSessions);
    expect(FREE_ALARM_DEVICES).toBe(FREE_PLAN.alarmDevices);
    expect(FREE_WEB_RINGERS).toBe(FREE_PLAN.webRingers);
  });

  it('a download with an address is a plain link to it', async () => {
    const saved = { ...DOWNLOADS };
    try {
      Object.assign(DOWNLOADS, { play: 'https://play.google.com/store/apps/details?id=app.larmu', deb: 'https://larmu.app/dl/larmu.deb' });
      const html: string = renderSitePage('landing', 'en');
      expect(html.match(/<a class="lp-play" href="https:\/\/play\.google\.com\/store\/apps\/details\?id=app\.larmu">/g)).toHaveLength(2);
      expect(html).toContain('<a class="lp-dl" href="https://larmu.app/dl/larmu.deb">');
      expect(html.match(/<a class="lp-dl">/g)).toHaveLength(1); // the AppImage still waits
    } finally {
      Object.assign(DOWNLOADS, saved);
    }
  });
});

describe('public site languages (docs/i18n-plan.md 2.1, ui-contract/i18n/languages.json)', () => {
  it('every shipped language has its landing and support page, the policies stay ko and en, each entry file holds its marker', () => {
    expect(SITE_LANGS).toEqual([...LANGS]);
    for (const lang of LANGS) {
      const has = pages.filter((p) => p.lang === lang).map((p) => p.page).sort();
      expect(has).toEqual(lang === 'ko' || lang === 'en' ? ['landing', 'privacy', 'support', 'terms'] : ['landing', 'support']);
      expect(pages.find((p) => p.lang === lang && p.page === 'landing')!.path).toBe(lang === 'ko' ? '/' : `/${language(lang).site}/`);
    }
    expect(POLICY_PAGES).toEqual(['privacy', 'terms']);
    for (const p of pages) expect(readFileSync(new URL(`../../${p.file}`, import.meta.url), 'utf8')).toContain(`<!--site:${p.page}:${p.lang}-->`);
  });

  it('the switch: two languages link to the other in its own name; more become a menu of the page’s languages', () => {
    expect(langSwitch('site-lang', 'landing', 'ko', ['ko', 'en'])).toBe('<a class="site-lang" href="/en/" hreflang="en" lang="en" data-lang="en">English</a>');
    expect(langSwitch('site-lang', 'support', 'en', ['ko', 'en'])).toBe('<a class="site-lang" href="/support/" hreflang="ko" lang="ko" data-lang="ko">한국어</a>');
    const menu: string = langSwitch('lp-lang', 'landing', 'ko', ['ko', 'en', 'ja']);
    // Named as the language switch (the page's language), with an arrow; Escape and a click elsewhere close it (common.ts).
    expect(menu.startsWith('<details class="lp-lang site-langs"><summary aria-label="언어, 한국어"><span lang="ko">한국어</span><svg class="site-langs-arrow"')).toBe(true);
    expect(menu).toContain('<span lang="ko" aria-current="true">한국어</span>');
    expect(menu).toContain('hreflang="ja" lang="ja" data-lang="ja">日本語</a>');
    // The name is escaped once: a text made of texts takes them as written (review 2026-12-02: set.lang escaped twice).
    const raw: Record<string, string> = { 'set.lang': 'Language & region', 'app.days.join': '{a}, {b}' };
    const text = (key: string, params: Record<string, string> = {}) => raw[key].replace(/\{(\w+)\}/g, (_, n) => params[n]);
    const t = Object.assign((key: string, params?: Record<string, string>) => text(key, params).replace(/&/g, '&amp;'), { text });
    expect(langSwitch('lp-lang', 'landing', 'ko', ['ko', 'en', 'ja'], t)).toContain('aria-label="Language &amp; region, 한국어"');
  });
});
