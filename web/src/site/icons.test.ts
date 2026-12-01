import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
// @ts-expect-error — a plain ES module of the build (scripts/), typed by use here
import { ICON_VERSION, renderSitePage, SITE_PAGES } from '../../scripts/site-pages.mjs';
import { LOGO_SRC } from '../components/Logo';
import icon from '../iconVersion.json';

/*
 * The dawn bell on larmu.app (user feedback 2026-12-01): Cloudflare gives static files a 4-hour browser cache, so every icon and
 * logo address carries the icon version — a new icon under an old address would wait that long. The tab icon is the bell alone
 * on a transparent tab (light ink on a dark tab bar); the home-screen icon keeps its background (iOS fills transparency black).
 */
const read = (p: string) => readFileSync(fileURLToPath(new URL(p, import.meta.url)));
const png = (p: string) => {
  const b = read(p);
  return { colorType: b[25], width: b.readUInt32BE(16), height: b.readUInt32BE(20) };
};
const ICON_REF = /(?:href|src|content)="([^"]*(?:favicon|apple-touch-icon|logo\.svg|\/site\/og-)[^"]*)"/g;

describe('icon addresses carry the icon version', () => {
  it('one version, shared by the site pages, the app page and the app’s logo', () => {
    expect(ICON_VERSION).toBe(icon.version);
    expect(icon.version).toBe('dawnbell2');
    expect(LOGO_SRC).toBe(`/site/logo.svg?v=${icon.version}`);
  });

  it('every site page: favicons, the home-screen icon, the header logo and the share image', () => {
    for (const p of SITE_PAGES as { page: string; lang: string }[]) {
      const refs = [...(renderSitePage(p.page, p.lang) as string).matchAll(ICON_REF)].map((m) => m[1]);
      expect(refs.length).toBeGreaterThanOrEqual(5);
      for (const ref of refs) expect(ref, `${p.page} ${p.lang}`).toMatch(new RegExp(`\\?v=${icon.version}$`));
    }
  });

  it('the app page (app.html)', () => {
    const refs = [...read('../../app.html').toString('utf8').matchAll(ICON_REF)].map((m) => m[1]);
    expect(refs).toHaveLength(3);
    for (const ref of refs) expect(ref).toMatch(new RegExp(`\\?v=${icon.version}$`));
  });
});

describe('the tab icon is the bell alone', () => {
  it('favicon.svg: no background shape, the ink light on a dark tab bar', () => {
    const svg = read('../../public/favicon.svg').toString('utf8');
    expect(svg).not.toMatch(/<rect/);
    expect(svg).toMatch(/@media \(prefers-color-scheme: dark\) \{[^}]*\.ink \{ fill: #F5F2EE; \}/);
    expect(svg).toContain('#FFD3B0'); // the peach sun stays
  });

  it('favicon-32.png has an alpha channel and favicon.ico both 16 and 32; the home-screen icon is opaque', () => {
    const fav = png('../../public/favicon-32.png');
    expect([fav.width, fav.height, fav.colorType]).toEqual([32, 32, 6]); // RGBA
    const ico = read('../../public/favicon.ico');
    expect(ico.readUInt16LE(4)).toBe(2); // two frames
    expect([ico[6], ico[22]].sort()).toEqual([16, 32]);
    const touch = png('../../public/apple-touch-icon.png');
    expect([touch.width, touch.colorType]).toEqual([180, 2]); // RGB: iOS would paint transparency black
  });
});
