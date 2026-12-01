import { describe, expect, it } from 'vitest';
// @ts-expect-error — a plain ES module of the build (scripts/), typed by use here
import { FREE_WEB_SESSIONS, renderSitePage, SITE_PAGES, SITE_URL } from '../../scripts/site-pages.mjs';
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
    expect(meta(html, 'property', 'og:image')).toBe(`${SITE_URL}/site/og-${p.lang}.jpg`);
    expect(html).not.toContain('noindex');
    // Every string filled, nothing inline that the CSP would refuse, nothing of the app.
    expect(html).not.toMatch(/\{\w+\}|\{\{/);
    expect(html).not.toMatch(/<script(?![^>]*\bsrc=)/);
    expect(html).not.toMatch(/\sstyle=/);
    expect(html).not.toMatch(/main\.tsx|id="root"/);
  });

  it('landing (web-simple): the start and sign-in links carry the language; a hero line and one more, short features, no FAQ', () => {
    for (const lang of ['ko', 'en'] as const) {
      const html: string = renderSitePage('landing', lang);
      expect(html.match(/href="\/login\?lang=(\w+)"/g)?.every((m) => m.endsWith(`lang=${lang}"`))).toBe(true);
      expect(html).not.toContain('site-faq');
      expect(html).not.toContain('site-anchors');
      for (const id of ['features', 'how', 'android']) expect(html).toContain(`id="${id}"`);
      expect(html.match(/<li class="site-feature"><h3>[^<]+<\/h3><\/li>/g)).toHaveLength(4); // titles only
      expect(html).toContain(lang === 'ko' ? '비공개 테스트 중' : 'closed testing');
      expect(html).toContain(`/site/ring-${lang}-300.avif 1x, /site/ring-${lang}-600.avif 2x`);
      expect(html).toContain('fetchpriority="high"'); // the hero, at once
      expect(html).not.toContain('loading="lazy"'); // no more pictures below it
    }
  });

  it('the policy pages are placeholders with no invented legal text', () => {
    for (const page of ['privacy', 'terms']) {
      expect(renderSitePage(page, 'ko')).toContain('준비 중이에요. 출시 전에 이 주소에 올려요.');
      expect(renderSitePage(page, 'en')).toContain('Coming soon.');
    }
    expect(renderSitePage('support', 'ko')).toContain('문의 방법은 준비 중이에요');
  });

  it('the sign-in limit in the answers is the free plan’s', () => {
    expect(FREE_WEB_SESSIONS).toBe(FREE_PLAN.webSessions);
  });
});
