import { describe, expect, it } from 'vitest';
// @ts-expect-error — a plain ES module of the build (scripts/), typed by use here
import { DOWNLOADS, FREE_ALARM_DEVICES, FREE_WEB_RINGERS, FREE_WEB_SESSIONS, ICON_VERSION, langSwitch, POLICY_PAGES, renderSitePage, SITE_LANGS, SITE_PAGES, SITE_URL } from '../../scripts/site-pages.mjs';
import { readFileSync } from 'node:fs';
// @ts-expect-error — a plain ES module of the build (scripts/), typed by use here
import { openPlaceholders, readLegal } from '../../scripts/legal.mjs';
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
    // Every string filled — but for the decisions the policies still wait for (docs/legal, refused by a release build) —, nothing
    // inline that the CSP would refuse, nothing of the app.
    const open: string[] = POLICY_PAGES.includes(p.page) ? openPlaceholders(readLegal(p.page, p.lang)) : [];
    expect(open.every((name) => name === 'EFFECTIVE_DATE')).toBe(true);
    expect(open.reduce((h, name) => h.replaceAll(`{${name}}`, ''), html)).not.toMatch(/\{\w+\}|\{\{/);
    expect(html).not.toMatch(/<script(?![^>]*\bsrc=)/);
    expect(html).not.toMatch(/\sstyle=/);
    expect(html).not.toMatch(/main\.tsx|id="root"/);
    expect(html).toContain('<a href="/third-party-notices.txt" type="text/plain">'); // every page links the licences
  });

  it('landing (claude3, user decision 2026-12-02; B2 and the morning sky 2026-12-09): the hero, five features, steps, scenes, getting Larmu, questions — each section on its sky; links carry the language', () => {
    for (const lang of ['ko', 'en'] as const) {
      const html: string = renderSitePage('landing', lang);
      expect(html.match(/href="\/login\?lang=(\w+)"/g)?.every((m) => m.endsWith(`lang=${lang}"`))).toBe(true);
      expect(html.match(/href="\/login\?lang=/g)!.length).toBeGreaterThanOrEqual(3); // the bar, the hero, the web chapter
      // One screen per chapter, each naming its stage of the story (light: the morning sky's bright side of it, dark: night).
      const sections = [...html.matchAll(/<section class="lp-section[^"]*"(?: id="(\w+)")? data-sky="([\w-]+)" aria-labelledby=/g)];
      expect(sections.map((m) => m[2])).toEqual(['dawn', 'dawn', 'first-light', 'first-light', 'first-light', 'first-light', 'day', 'day', 'night', 'night']);
      expect(sections.map((m) => m[1]).filter(Boolean)).toEqual(['top', 'features', 'start', 'download', 'faq']);
      for (const id of ['features', 'start', 'download', 'faq']) expect(html).toContain(`<a href="#${id}">`); // the bar's anchors
      expect(html).toMatch(/<footer class="lp-section lp-foot" data-sky="night">/);
      expect(html).not.toContain('data-theme'); // the page's light or dark is one for every section
      for (const page of ['terms', 'privacy', 'support']) expect(html).toContain(`<a href="${pages.find((q) => q.page === page && q.lang === lang)!.path}">`);
      expect(html).toContain(`<a href="/third-party-notices.txt" type="text/plain">${lang === 'ko' ? '오픈소스 라이선스' : 'Open source licenses'}</a>`);
      expect(html.replace(/<\/?span[^>]*>/g, '')).toContain(lang === 'ko' ? '그룹 알람 시간을 함께 정하세요' : 'Set a shared alarm time'); // the key word in its span
      expect(html).toContain(lang === 'ko' ? '웹에서 일정 관리' : 'Manage schedules');
      expect(html).toContain(`<title>${lang === 'ko' ? 'Larmu - 그룹 알람' : 'Larmu - Group alarms'}</title>`);
      expect(html).not.toMatch(/·|비공개 테스트|closed testing|Coming soon|준비 중/);
      expect(html).toContain('<meta name="color-scheme" content="light dark"><script src="/scheme.js?v=1"></script>'); // this browser's choice before paint
      expect(html).toContain('<link rel="stylesheet" href="/src/site/landing/landing.css"><script type="module" src="/src/site/landing/landing.ts"></script>');
      // The hero's still is the one picture fetched at once; the chapters' stills (shown without 3D) wait.
      expect(html.match(/fetchpriority="high"/g)).toHaveLength(1);
      // The stills in light by default, dark under the system's dark (landing.ts follows a pinned choice through data-scheme
      // and data-media); the phone's back (the last chapter) is the same in both.
      const P = '/src/site/landing/posters/';
      expect(html).toContain(`<picture class="lp-hero-still"><source media="(max-aspect-ratio: 11/10) and (prefers-color-scheme: dark)" srcset="${P}hero-narrow.webp" data-scheme="dark" data-media="(max-aspect-ratio: 11/10)">` +
        `<source media="(max-aspect-ratio: 11/10)" srcset="${P}hero-narrow-light.webp"><source media="(prefers-color-scheme: dark)" srcset="${P}hero-wide.webp" data-scheme="dark">` +
        `<img src="${P}hero-wide-light.webp" alt="" fetchpriority="high"`);
      expect(html.match(/<img class="lp-still" src="[^"]+" alt="" loading="lazy"/g)).toHaveLength(7);
      expect(html.match(/<picture class="lp-pic"><source media="\(prefers-color-scheme: dark\)" srcset="[^"]+\/(ch\d)\.webp" data-scheme="dark"><img class="lp-still" src="[^"]+\/\1-light\.webp"/g)).toHaveLength(6);
      expect(html).toContain(`<img class="lp-still" src="${P}ch8.webp"`);
      // The 3D stage and the stills are decoration; what they show is said in text.
      expect(html).toContain('<div class="lp-stage" aria-hidden="true"><canvas class="lp-gl"></canvas></div>');
      expect(html.match(/<p class="lp-sr">/g)).toHaveLength(8);
      // Download buttons without an address yet are HTML's placeholder links: they look the same and go nowhere (no '#').
      expect(html).not.toMatch(/href="#"/);
      expect(html.match(/<a class="lp-play">/g)).toHaveLength(2);
      expect(html.match(/<a class="btn lg lp-dl">/g)).toHaveLength(2);
      // Google Play's badge files as published (not cropped): the same size for both languages.
      expect(html).toContain(`<img src="/src/site/landing/badges/google-play-${lang}.png" width="646" height="250"`);
      expect(html).toContain(lang === 'ko' ? '알람 받는 기기 3대' : '3 devices that receive alarms');
      expect(html).toContain(lang === 'ko' ? '울리는 웹 브라우저 1개' : '1 browser that rings');
      expect(html).toContain(lang === 'ko' ? '웹 로그인 1곳' : '1 web sign-in');
      // The free plan's answer names its limits without claiming they are the only ones (the terms list groups too).
      expect(html).toContain(lang === 'ko' ? '알람 받는 기기, 웹 로그인, 그룹 수 같은 사용량에 한도가 있어요' : 'usage limits, such as on devices that receive alarms, web sign-ins and groups');
      expect(html).toContain('<a class="skip-link" href="#main">');
      // B2's controls: the bar's moon (an icon button with its tooltip), the language select, sign-in as the primary button;
      // the hero's text button, the web chapter's primary, the downloads as secondary buttons; questions with B2's chevron.
      expect(html).toContain(`<button class="icon-btn lp-moon" type="button" aria-pressed="false" aria-label="${lang === 'ko' ? '어두운 화면' : 'Dark mode'}" data-tip="`);
      expect(html).toMatch(/<div class="lp-lang site-langs" data-lang-picker><button type="button" class="pick" aria-haspopup="listbox" aria-expanded="false" aria-controls="lang-lb"/);
      expect(html.match(/role="option"/g)).toHaveLength(pages.filter((q) => q.page === 'landing').length);
      expect(html).toContain(`<a class="btn primary lp-login" href="/login?lang=${lang}">`);
      expect(html).toContain(`<a class="btn text lp-text-link" href="/login?lang=${lang}">`);
      expect(html).toContain(`<a class="btn primary lg lp-btn" href="/login?lang=${lang}">`);
      expect(html.match(/<details( open)?><summary><span>[^<]+<\/span><svg class="ic chev"/g)).toHaveLength(5); // the questions
      expect(html.match(/<details open>/g)).toHaveLength(1);
      expect(html).not.toContain('<details class'); // the language switch is no <details> any more
      expect(html.match(/<h1[ >]/g)).toHaveLength(1);
    }
  });

  it('privacy (formal, docs/legal): every section PIPA Art. 30 asks for, processors and transfers, rights, cookies, whom to ask', () => {
    for (const lang of ['ko', 'en'] as const) {
      const html: string = renderSitePage('privacy', lang);
      const ids = ['purpose', 'items', 'basis', 'retention', 'third-party', 'processors', 'transfer', 'rights', 'cookies', 'permissions', 'security',
        'children', 'officer', 'remedies', 'changes'];
      expect([...html.matchAll(/<section aria-labelledby="([\w-]+)"><h2 id="\1">/g)].map((m) => m[1])).toEqual(ids);
      expect(html).toContain(`<main id="main" tabindex="-1" class="site-doc site-legal"><h1>${lang === 'ko' ? '개인정보처리방침' : 'Privacy Policy'}</h1>`);
      expect(html).toContain(`<title>${lang === 'ko' ? '개인정보처리방침' : 'Privacy Policy'} - Larmu</title>`);
      // A contents box links every section.
      expect([...html.matchAll(/<li><a href="#([\w-]+)">/g)].map((m) => m[1])).toEqual(ids);
      // What Google sign-in gives (Google brand verification), the processors and transfers, the visit counts without cookies.
      expect(html).toContain(lang === 'ko' ? 'Google 계정 식별자(Firebase 사용자 ID), 이메일 주소, 이름' : 'Google account ID (Firebase user ID), email address, name');
      for (const name of ['Google LLC', 'Cloudflare, Inc.', 'Oracle Cloud Infrastructure', '1600 Amphitheatre Parkway', '101 Townsend St.']) expect(html).toContain(name);
      expect(html).toContain(lang === 'ko' ? '공개 웹 페이지의 방문 통계는 쿠키 없이 집계합니다' : 'Visits to the public web pages are counted without cookies');
      expect(html).toContain('<code>__Host-la_session</code>');
      expect(html).toContain(lang === 'ko' ? '제3자에게 제공하지 않습니다' : 'never give your personal information to third parties');
      expect(html).toContain(lang === 'ko' ? '늦어도 7일 안에' : 'at the latest within 7 days');
      expect(html).toContain('<a href="mailto:jjyn0215@gmail.com">jjyn0215@gmail.com</a>');
      expect(html).toContain(`<a href="${lang === 'ko' ? '/terms/' : '/en/terms/'}">`);
      // Review notes never reach the page; copy rules (no middle dot).
      expect(html).not.toMatch(/\[\^|<!--|PRD|Housekeeping|·/);
    }
  });

  it("support has the public account deletion section Play links to (/support/#delete): the app's path, the web page, email", () => {
    const paths = { ko: '설정 &gt; 내 데이터 &gt; 계정 삭제', en: 'Settings &gt; My data &gt; Delete account', ja: '設定 &gt; 自分のデータ &gt; アカウントを削除' };
    for (const lang of SITE_LANGS as Lang[]) {
      const support: string = renderSitePage('support', lang);
      const section = /<section id="delete" aria-labelledby="delete-title"><h2 id="delete-title">([^<]*Larmu[^<]*)<\/h2>(.*?)<\/section>/.exec(support);
      expect(section, lang).not.toBeNull();
      const body = section![2];
      if (lang in paths) expect(body).toContain(`<dd>${paths[lang as keyof typeof paths]}</dd>`);
      expect(body).toContain('<a href="/account">larmu.app/account</a> &gt; ');
      expect(body).toMatch(/<a href="mailto:[^"@]+@[^"]+">/);
      // Two ways, two timings: the app or web at once and within 7 days; email within 10 days after checking who asks (policy 8).
      const items = [...body.matchAll(/<li>([^<]*)<\/li>/g)].map((m) => m[1]);
      expect(items, lang).toHaveLength(3);
      expect(items[0]).toMatch(/7/);
      expect(items[0]).not.toMatch(/10/);
      expect(items[1]).toMatch(/10/);
      expect(items[1]).not.toMatch(/7/);
      expect(body).not.toMatch(/·/);
    }
  });

  it('support names the operator and the contact (published on purpose, user decision 2026-12-01); the terms in a table', () => {
    for (const lang of ['ko', 'en'] as const) {
      const support: string = renderSitePage('support', lang);
      expect(support).toMatch(/<dl class="site-facts"><div><dt>[^<]+<\/dt><dd>Larmu<\/dd><\/div><div><dt>[^<]+<\/dt><dd><a href="mailto:jjyn0215@gmail\.com">/);
      expect(support).not.toMatch(/문의 방법은|How to contact us will be posted|·/);
      const terms: string = renderSitePage('terms', lang);
      expect(terms).toContain(`<th scope="row">${lang === 'ko' ? '운영자' : 'Operator'}</th><td>${lang === 'ko' ? 'Larmu(개인 개발자)' : 'Larmu (individual developer)'}</td>`);
      expect(terms).toContain('<a href="mailto:jjyn0215@gmail.com">jjyn0215@gmail.com</a>');
    }
  });

  it('terms (formal, docs/legal): no promise an alarm rings, the web only while open, age, free limits, liability, law and courts', () => {
    for (const lang of ['ko', 'en'] as const) {
      const html: string = renderSitePage('terms', lang);
      expect(html.match(/<section aria-labelledby=/g)).toHaveLength(23); // 22 articles and the addendum
      expect(html).toContain(`<h1>${lang === 'ko' ? '이용약관' : 'Terms of Service'}</h1>`);
      for (const [ko, en] of [['반드시 울리는 것을 보장하지 않습니다', 'does not guarantee that an alarm always rings'],
        ['브라우저 탭이 열려 있는 동안만 울리는 보조 알람', 'backup alarms that ring only while a browser tab is open'],
        ['계정과 그룹은 만 16세 이상만', 'Accounts and groups are for people aged 16 or older'],
        ['고의나 중대한 과실', 'gross negligence'], ['대한민국 법을 적용합니다', 'governed by the laws of the Republic of Korea'],
        ['「민사소송법」에 따른 관할 법원', 'Korean Civil Procedure Act']]) expect(html).toContain(lang === 'ko' ? ko : en);
      // A clause list broken by bullets or a table keeps its numbers.
      expect(html).toContain('<ol start="3">');
      expect(html).not.toMatch(/\[\^|<!--|준비 중|Coming soon|·/i);
    }
  });

  it('the hero title’s key word wrapped as written for its two inks; a page’s other titles plain', () => {
    for (const [lang, word] of [['ko', '함께'], ['en', 'shared'], ['ja', '一緒に']] as const) {
      const html: string = renderSitePage('landing', lang);
      expect(html).toMatch(new RegExp(`<h1 id="hero-title">[^<]*<span class="lp-em">${word}</span>[^<]*</h1>`));
      expect(html.match(/class="lp-em"/g)).toHaveLength(1);
    }
    // The giant clock keeps 07:00 in the page (no script); the script shows this device's time.
    expect(renderSitePage('landing', 'ko')).toContain('<p class="lp-giant"><span>07</span><span>:</span><span>00</span></p>');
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
      expect(html).toContain('<a class="btn lg lp-dl" href="https://larmu.app/dl/larmu.deb">');
      expect(html.match(/<a class="btn lg lp-dl">/g)).toHaveLength(1); // the AppImage still waits
    } finally {
      Object.assign(DOWNLOADS, saved);
    }
  });
});

/*
 * Google's sign-in button on the landing (user decision 2026-12-09), only in a build with VITE_LANDING_GIS=1 (the release build
 * has it since the privacy policy names it, deploy/README): unseen in its laid-out place until the script shows it, the free plan's limit right before it (FR-031), the words it
 * may need and the sign-up dialog built with the page; the landing alone then hands Google its origin (strict-origin). Without
 * it the landing is as before — no button, no referrer — and so is every other page either way.
 */
describe('the landing’s Google button', () => {
  it.each(pages.filter((p) => p.page === 'landing').map((p) => [p.path, p] as const))('%s, the default build: no button, no referrer', (_path, p) => {
    const html: string = renderSitePage(p.page, p.lang);
    expect(html).not.toContain('lp-gsi');
    expect(html).not.toContain('lp-signup');
    expect(meta(html, 'name', 'referrer')).toBe('no-referrer');
  });

  it.each(pages.filter((p) => p.page === 'landing').map((p) => [p.path, p] as const))('%s, with the button: in the hero after the actions, waiting in its place (transparent, unannounced, out of reach), limit first', (_path, p) => {
    const html: string = renderSitePage(p.page, p.lang, { landingGis: true });
    const hero = html.slice(html.indexOf('class="lp-section lp-hero"'), html.indexOf('</section>', html.indexOf('class="lp-section lp-hero"')));
    expect(hero).toMatch(/<div class="lp-gsi" data-wait aria-hidden="true" inert><p class="lp-gsi-limit">[^<]+<\/p><div class="lp-gsi-slot"><\/div><p class="lp-gsi-note" aria-live="polite"><\/p>/);
    expect(hero.indexOf('class="lp-actions"')).toBeLessThan(hero.indexOf('class="lp-gsi"'));
    expect(hero).toContain('<template class="lp-gsi-words"><p data-key="web.signingIn">');
    expect(hero).toMatch(/<template class="lp-gsi-signup"><dialog class="lp-signup dlg" aria-labelledby="lp-signup-title">/);
    // The policies open in a new tab (the sign-up keeps its token and name); ko and en only, other languages read en's.
    const policy = p.lang === 'ko' ? '' : '/en';
    expect(hero).toContain(`<a href="${policy}/terms/" target="_blank" rel="noopener noreferrer">`);
    expect(meta(html, 'name', 'referrer')).toBe('strict-origin');
  });

  it('ko: the sign-in page’s limit line and the app’s sign-up words', () => {
    const html: string = renderSitePage('landing', 'ko', { landingGis: true });
    expect(html).toContain(`<p class="lp-gsi-limit">무료 플랜은 웹 로그인이 ${FREE_WEB_SESSIONS}곳까지라 넘으면 먼저 로그인한 브라우저가 로그아웃돼요</p>`);
    expect(html).toContain('<h2 id="lp-signup-title" tabindex="-1">계정 만들기</h2>');
    expect(html).toContain('<p data-key="web.signup.nameRule">1~40자로, 줄바꿈 같은 제어 문자 없이 입력해 주세요.</p>');
  });

  it.each(pages.filter((p) => p.page !== 'landing').map((p) => [p.path, p] as const))('%s: no referrer, no Google button, whatever the build', (_path, p) => {
    const html: string = renderSitePage(p.page, p.lang, { landingGis: true });
    expect(meta(html, 'name', 'referrer')).toBe('no-referrer');
    expect(html).not.toContain('lp-gsi');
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

  it('the switch: two languages link to the other in its own name; more become B2’s select of the page’s languages', () => {
    expect(langSwitch('site-lang', 'landing', 'ko', ['ko', 'en'])).toBe('<a class="site-lang" href="/en/" hreflang="en" lang="en" data-lang="en">English</a>');
    expect(langSwitch('site-lang', 'support', 'en', ['ko', 'en'])).toBe('<a class="site-lang" href="/support/" hreflang="ko" lang="ko" data-lang="ko">한국어</a>');
    const menu: string = langSwitch('lp-lang', 'landing', 'ko', ['ko', 'en', 'ja']);
    // A button named as the language switch (the page's language) with B2's chevron, opening a listbox (site/b2ui.ts); each
    // option in its own language, the page's selected; without script the other languages as links.
    expect(menu.startsWith('<div class="lp-lang site-langs" data-lang-picker><button type="button" class="pick" aria-haspopup="listbox" aria-expanded="false" ' +
      'aria-controls="lang-lb" aria-label="언어, 한국어" data-title="언어" data-close="닫기"><span class="pv" lang="ko">한국어</span><svg class="ic chev"')).toBe(true);
    expect(menu).toContain('<ul class="listbox" id="lang-lb" role="listbox" tabindex="-1" aria-label="언어" hidden>');
    expect(menu).toContain('<li class="opt" role="option" id="lang-o0" lang="ko" aria-selected="true" data-href="/" data-lang="ko"><span>한국어</span>');
    expect(menu).toContain('<li class="opt" role="option" id="lang-o2" lang="ja" aria-selected="false" data-href="/ja/" data-lang="ja"><span>日本語</span>');
    expect(menu).toContain('<noscript><span class="site-langs-plain"><a href="/en/" hreflang="en" lang="en" data-lang="en">English</a><a href="/ja/" hreflang="ja" lang="ja" data-lang="ja">日本語</a></span></noscript>');
    // The name is escaped once: a text made of texts takes them as written (review 2026-12-02: set.lang escaped twice).
    const raw: Record<string, string> = { 'set.lang': 'Language & region', 'app.days.join': '{a}, {b}', 'common.close': 'Close' };
    const text = (key: string, params: Record<string, string> = {}) => raw[key].replace(/\{(\w+)\}/g, (_, n) => params[n]);
    const t = Object.assign((key: string, params?: Record<string, string>) => text(key, params).replace(/&/g, '&amp;'), { text });
    expect(langSwitch('lp-lang', 'landing', 'ko', ['ko', 'en', 'ja'], t)).toContain('aria-label="Language &amp; region, 한국어"');
  });
});
