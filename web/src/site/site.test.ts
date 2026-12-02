import { describe, expect, it } from 'vitest';
// @ts-expect-error — a plain ES module of the build (scripts/), typed by use here
import { FREE_WEB_SESSIONS, ICON_VERSION, renderSitePage, SITE_PAGES, SITE_URL } from '../../scripts/site-pages.mjs';
import { FREE_PLAN } from '../session/plan';

/* Web v2 step 2: the public site's pages as the build writes them (scripts/site-pages.mjs). */
type Page = { page: string; lang: 'ko' | 'en'; path: string };
const pages = SITE_PAGES as Page[];
const meta = (html: string, attr: string, name: string) => new RegExp(`<meta ${attr}="${name}" content="([^"]*)"`).exec(html)?.[1];

describe('public site pages', () => {
  it.each(pages.map((p) => [p.path, p] as const))('%s: language, title, description, canonical, ko/en/x-default, Open Graph', (_path, p) => {
    const html: string = renderSitePage(p.page, p.lang);
    expect(html.startsWith('<!doctype html><html lang="' + p.lang + '"')).toBe(true);
    expect(html).toMatch(/<title>[^<{]+<\/title>/);
    expect(meta(html, 'name', 'description')).toBeTruthy();
    expect(html).toContain(`<link rel="canonical" href="${SITE_URL}${p.path}">`);
    for (const l of ['ko', 'en']) {
      const other = pages.find((q) => q.page === p.page && q.lang === l)!;
      expect(html).toContain(`<link rel="alternate" hreflang="${l}" href="${SITE_URL}${other.path}">`);
    }
    expect(html).toContain(`hreflang="x-default" href="${SITE_URL}${pages.find((q) => q.page === p.page && q.lang === 'ko')!.path}"`);
    expect(meta(html, 'property', 'og:url')).toBe(SITE_URL + p.path);
    expect(meta(html, 'property', 'og:image')).toBe(`${SITE_URL}/site/og-${p.lang}.jpg?v=${ICON_VERSION}`);
    expect(html).not.toContain('noindex');
    // Every string filled, nothing inline that the CSP would refuse, nothing of the app.
    expect(html).not.toMatch(/\{\w+\}|\{\{/);
    expect(html).not.toMatch(/<script(?![^>]*\bsrc=)/);
    expect(html).not.toMatch(/\sstyle=/);
    expect(html).not.toMatch(/main\.tsx|id="root"/);
  });

  it('landing (web v3): three blocks — hero with one web action, taking part, the Android app — no sky; light or dark as this browser says; links carry the language', () => {
    for (const lang of ['ko', 'en'] as const) {
      const html: string = renderSitePage('landing', lang);
      expect(html.match(/href="\/login\?lang=(\w+)"/g)?.every((m) => m.endsWith(`lang=${lang}"`))).toBe(true);
      expect(html.match(/<section /g)).toHaveLength(3);
      for (const id of ['join', 'android']) expect(html).toContain(`id="${id}"`);
      expect(html.match(/class="btn btn-primary[^"]*"/g)).toHaveLength(1); // one peach action on the page
      expect(html).toContain(lang === 'ko' ? '그룹 알람 시간을 함께 정하세요' : 'Set a shared alarm time');
      expect(html).toContain(lang === 'ko' ? '웹에서 일정 관리' : 'Manage schedules');
      expect(html).toContain(lang === 'ko' ? '비공개 테스트 중' : 'closed testing');
      expect(html).toContain(`<title>${lang === 'ko' ? 'Larmu - 그룹 알람' : 'Larmu - Group alarms'}</title>`);
      expect(html).not.toMatch(/data-sky|data-theme|class="sky|site-faq|site-feature|·/);
      expect(html).toContain('<meta name="color-scheme" content="light dark"><script src="/scheme.js?v=1"></script>'); // this browser's choice before paint
      expect(html).toContain(`/site/sched-${lang}-640.avif 1x, /site/sched-${lang}-1280.avif 2x`);
      expect(html).toContain(`/site/join-${lang}-300.webp 1x, /site/join-${lang}-600.webp 2x`);
      // Gemini review: a phone gets the list as a phone shows it (time, name, switch), not the six-column table shrunk.
      expect(html).toMatch(new RegExp(`<source media="\\(max-width: 767px\\)" width="390" height="\\d+" type="image/avif" srcset="/site/schedm-${lang}-390.avif 1x, /site/schedm-${lang}-780.avif 2x">`));
      expect(html.indexOf(`schedm-${lang}-390.avif`)).toBeLessThan(html.indexOf(`sched-${lang}-640.avif`)); // the narrow source first
      expect(html.match(/fetchpriority="high"/g)).toHaveLength(1); // the hero, at once — one picture, its dark sources inside
      expect(html.match(/loading="lazy"/g)).toHaveLength(2); // the picture below it (light and dark), later and only the shown one
      expect(html).toContain(`<source data-dark media="(prefers-color-scheme: dark) and (max-width: 767px)" width="390" height="${lang === 'ko' ? 474 : 512}" type="image/avif" srcset="/site/schedm-dark-${lang}-390.avif 1x`);
      expect(html).toContain(`<source data-dark media="(prefers-color-scheme: dark)" width="640" height="284" type="image/avif" srcset="/site/sched-dark-${lang}-640.avif 1x`);
      // Below the fold, light and dark side by side; site.css shows the one the page is in (the system's or the pinned scheme).
      expect(html).toMatch(/<span class="shot-l"><picture>.*?join-.*?<\/picture><\/span><span class="shot-d"><picture>.*?join-dark-/);
      // Narrow, each block reads text and action before its picture: the picture comes last in the markup.
      for (const block of html.split('<section ').slice(1, 3)) expect(block.indexOf('<figure')).toBeGreaterThan(block.indexOf('<h'));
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

  it('the sign-in limit in the answers is the free plan’s', () => {
    expect(FREE_WEB_SESSIONS).toBe(FREE_PLAN.webSessions);
  });
});
