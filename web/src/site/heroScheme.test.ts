// @ts-expect-error — jsdom ships no types here (a test-only dependency)
import { JSDOM } from 'jsdom';
import { describe, expect, it } from 'vitest';
// @ts-expect-error — a plain ES module of the build (scripts/), typed by use here
import { renderSitePage } from '../../scripts/site-pages.mjs';
import { pinHeroScheme } from './heroScheme';

/* The hero's dark sources answer the system; a choice pinned in this browser rewrites them as the landing starts (Gemini review). */
// The build script reads files next to it (import.meta.url must be a file): render in Node, parse with jsdom here.
const landing = () => new JSDOM(renderSitePage('landing', 'ko') as string).window.document as unknown as Document;
const media = (doc: Document) => [...doc.querySelectorAll('.site-shot-web source')].map((s) => s.getAttribute('media'));

describe('the hero picture and a pinned scheme', () => {
  it('no pin: the sources ask the system (dark first, then the light ones)', () => {
    const doc = landing();
    pinHeroScheme(doc, null);
    expect(media(doc)).toEqual(['(prefers-color-scheme: dark) and (max-width: 767px)', '(prefers-color-scheme: dark) and (max-width: 767px)',
      '(max-width: 767px)', '(max-width: 767px)', '(prefers-color-scheme: dark)', '(prefers-color-scheme: dark)', null, null]);
  });

  it('pinned dark: the dark sources match whatever the system says', () => {
    const doc = landing();
    pinHeroScheme(doc, 'dark');
    expect(media(doc).slice(0, 2)).toEqual(['all and (max-width: 767px)', 'all and (max-width: 767px)']);
    expect(media(doc).slice(4, 6)).toEqual(['all', 'all']);
  });

  it('pinned light: the dark sources go', () => {
    const doc = landing();
    pinHeroScheme(doc, 'light');
    expect(doc.querySelectorAll('.site-shot-web source[data-dark]')).toHaveLength(0);
    expect(media(doc)).toEqual(['(max-width: 767px)', '(max-width: 767px)', null, null]);
  });
});
