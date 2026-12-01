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

  it('the policy pages are placeholders with no invented legal text', () => {
    for (const page of ['privacy', 'terms']) {
      expect(renderSitePage(page, 'ko')).toContain('준비 중이에요. 출시 전에 이 주소에 올려요.');
      expect(renderSitePage(page, 'en')).toContain('Coming soon.');
    }
    expect(renderSitePage('support', 'ko')).toContain('문의 방법은 준비 중이에요');
    // Already said: the same-device check keeps a hashed device identifier only (2026-12-02).
    expect(renderSitePage('privacy', 'ko')).toContain('같은 기기인지 판별하기 위해 Android 기기 식별자를 변환(해시)해 저장해요.');
    expect(renderSitePage('privacy', 'en')).toContain('a hashed form of the Android device identifier');
    expect(renderSitePage('terms', 'ko')).not.toContain('식별자');
  });

  it('the sign-in limit in the answers is the free plan’s', () => {
    expect(FREE_WEB_SESSIONS).toBe(FREE_PLAN.webSessions);
  });
});
