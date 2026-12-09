import { mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
// @ts-expect-error — a plain ES module of the build (scripts/), typed by use here
import { documentValues, effectiveDate, formatDate, LEGAL_DOCS, LEGAL_LANGS, legalReleaseProblems, openPlaceholders, placeholderValues, previousVersions, publishedSource, readLegal, renderLegal } from '../../scripts/legal.mjs';
import { PRIVACY_VERSION, TERMS_VERSION } from '../session/policy';
import { FREE_PLAN } from '../session/plan';

/* The terms and the privacy policy (docs/legal, user decision 2026-12-03): the Markdown subset, ko and en as equals, the free
   plan's numbers. */
type Rendered = { title: string; html: string; headings: { id: string; text: string }[] };
const render = (md: string, lang = 'ko', values?: Record<string, string>): Rendered => renderLegal(md, lang, 'test.md', values);

describe('legal Markdown', () => {
  it('headings with ids, a contents box, paragraphs, lists (numbers kept), tables, inline marks', () => {
    const { title, html, headings } = render([
      '# Title', '', 'Opening **bold** with a [link](https://example.com/a?b=1&c=2), [mail](mailto:a@b.c), [here](#two) and `code_x`.', '',
      '## One {#one}', '', '### Sub', '', '1. first', '2. second', '- a bullet', '3. third', '', '## Two {#two}', '',
      '| Name | Value |', '|---|---|', '| a | 1 <!-- note --> |', '| b | 2 |',
    ].join('\n'));
    expect(title).toBe('Title');
    expect(headings).toEqual([{ id: 'one', text: 'One' }, { id: 'two', text: 'Two' }]);
    expect(html).toBe('<p>Opening <strong>bold</strong> with a <a href="https://example.com/a?b=1&amp;c=2" rel="noopener noreferrer">link</a>, ' +
      '<a href="mailto:a@b.c">mail</a>, <a href="#two">here</a> and <code>code_x</code>.</p>' +
      '<nav class="site-toc" aria-labelledby="toc-title"><h2 id="toc-title">목차</h2><ol><li><a href="#one">One</a></li><li><a href="#two">Two</a></li></ol></nav>' +
      '<section aria-labelledby="one"><h2 id="one">One</h2><h3>Sub</h3><ol><li>first</li><li>second</li></ol><ul><li>a bullet</li></ul><ol start="3"><li>third</li></ol></section>' +
      '<section aria-labelledby="two"><h2 id="two">Two</h2><div class="site-table" tabindex="0" role="region" aria-label="Name, Value"><table><thead><tr>' +
      '<th scope="col">Name</th><th scope="col">Value</th></tr></thead><tbody><tr><th scope="row">a</th><td>1</td></tr><tr><th scope="row">b</th><td>2</td></tr></tbody></table></div></section>');
    expect(render('# T\n\n## A {#a}\n', 'en').html).toContain('<h2 id="toc-title">Contents</h2>');
  });

  it('review notes are not published: comments and footnotes', () => {
    const md = '<!--\nfor reviewers\n-->\n# T\n\n## A {#a}\n\nA clause.[^law][^code]\n\n[^law]: Act, Art. 1.\n[^code]: server/Foo.kt\n';
    expect(publishedSource(md)).not.toMatch(/reviewers|\[\^|Act, Art|Foo\.kt/);
    expect(render(md).html).toContain('<p>A clause.</p>');
  });

  it('text is escaped; the operator email filled; open decisions listed, other placeholders untouched', () => {
    expect(render('# T\n\n## A {#a}\n\nFish & "chips" by {OPERATOR_EMAIL}, {OFFICER_NAME}.\n').html)
      .toContain('<p>Fish &amp; &quot;chips&quot; by jjyn0215@gmail.com, {OFFICER_NAME}.</p>');
    const md = '# T\n{OFFICER_NAME} {EFFECTIVE_DATE} {OPERATOR_EMAIL} {OFFICER_NAME} {#id}\n[^x]: {HIDDEN}\n';
    expect(openPlaceholders(md, placeholderValues('ko', null))).toEqual(['EFFECTIVE_DATE', 'OFFICER_NAME']);
    expect(openPlaceholders(md, placeholderValues('ko', '2026-12-10'))).toEqual(['OFFICER_NAME']);
  });

  it('links: https, mailto, a path or a section; no mark reaches an attribute; bold around and inside a label', () => {
    expect(render('# T\n\nSee **[a](https://e.com/x_y)** and [**b** c](/terms/) and [d](mailto:x@y.z)\n').html).toBe(
      '<p>See <strong><a href="https://e.com/x_y" rel="noopener noreferrer">a</a></strong> and <a href="/terms/"><strong>b</strong> c</a> and <a href="mailto:x@y.z">d</a></p>');
    // Only an https link leaves the site: it carries rel; a path, a section and mail do not.
    const html = render('# T\n\n## A {#a}\n\n[1](https://e.com) [2](/privacy/) [3](#a) [4](mailto:a@b.c)\n').html;
    expect(html.match(/rel="noopener noreferrer"/g)).toHaveLength(1);
  });

  it('the effective date: one value per document (docs/legal/effective.json), written as each language writes a date', () => {
    expect(formatDate('2026-12-10', 'ko')).toBe('2026년 12월 10일');
    expect(formatDate('2026-12-10', 'en')).toBe('December 10, 2026');
    const md = '# T\n\n## A {#a}\n\n- Effective: {EFFECTIVE_DATE}\n';
    expect(render(md, 'en', placeholderValues('en', '2027-01-05')).html).toContain('<li>Effective: January 5, 2027</li>');
    expect(render(md, 'ko', placeholderValues('ko', null)).html).toContain('<li>Effective: {EFFECTIVE_DATE}</li>');
    const dir = mkdtempSync(join(tmpdir(), 'legal-'));
    let n = 0;
    const file = (values: Record<string, unknown>) => { const f = join(dir, `${n++}.json`); writeFileSync(f, JSON.stringify(values)); return f; };
    expect(effectiveDate('privacy', file({ terms: '2026-12-04', privacy: null }))).toBeNull();
    expect(effectiveDate('privacy', file({ terms: '2026-12-04' }))).toBeNull();
    expect(effectiveDate('privacy', file({ terms: '2026-12-04', privacy: '2026-12-10' }))).toBe('2026-12-10');
    expect(effectiveDate('terms', file({ terms: '2026-12-04', privacy: '2026-12-10' }))).toBe('2026-12-04');
    for (const bad of ['2026-12-32', '2026-2-1', 'December 10', 20261210]) expect(() => effectiveDate('privacy', file({ privacy: bad }))).toThrow();
    expect(() => effectiveDate('privacy', file({ effectiveDate: '2026-12-10' }))).toThrow(/unknown key effectiveDate/); // the old one-date form
    expect(() => effectiveDate('cookies', file({ privacy: '2026-12-10' }))).toThrow();
    // The repository's values are dates or still null (a release build refuses null), and the web's policy versions are them.
    for (const name of LEGAL_DOCS as string[]) {
      const value = effectiveDate(name);
      expect(value === null || /^\d{4}-\d{2}-\d{2}$/.test(value)).toBe(true);
    }
    expect(TERMS_VERSION).toBe(effectiveDate('terms'));
    expect(PRIVACY_VERSION).toBe(effectiveDate('privacy'));
  });

  it('previous versions: the one line each document lists them on, ko and en alike', () => {
    expect(previousVersions('# T\n\n## A {#a}\n\n- 시행일: {EFFECTIVE_DATE}\n- 이전 버전: 2026년 12월 4일 시행, 2026년 12월 2일 시행\n', 'ko')).toEqual(['2026-12-04', '2026-12-02']);
    expect(previousVersions('# T\n\n- Previous versions: effective December 4, 2026 and December 2, 2026\n', 'en')).toEqual(['2026-12-04', '2026-12-02']);
    expect(previousVersions('# T\n\n- Previous version: effective January 5, 2027\n', 'en')).toEqual(['2027-01-05']);
    expect(previousVersions('# T\n\nNo history.\n', 'ko')).toEqual([]);
    for (const name of LEGAL_DOCS as string[]) {
      const ko = previousVersions(readLegal(name, 'ko'), 'ko');
      expect(ko.length, name).toBeGreaterThan(0);
      expect(previousVersions(readLegal(name, 'en'), 'en'), name).toEqual(ko);
    }
  });

  it.each([
    ['no title', '## A {#a}\n'],
    ['two titles', '# A\n# B\n'],
    ['a heading without id', '# T\n## A\n'],
    ['a deeper heading', '# T\n#### A\n'],
    ['an indented line', '# T\n\n- a\n  - b\n'],
    ['a block quote', '# T\n\n> quoted\n'],
    ['raw HTML', '# T\n\nText <b>bold</b>\n'],
    ['a table without its rule', '# T\n\n| a | b |\n| 1 | 2 |\n| 3 | 4 |\n'],
    ['a short table row', '# T\n\n| a | b |\n|---|---|\n| 1 |\n'],
    ['a link of another scheme', '# T\n\n[x](http://example.com)\n'],
    ['a scheme-relative link', '# T\n\n[x](//example.com/a)\n'],
    ['a script link', '# T\n\n[x](javascript:alert(1))\n'],
    ['a mark in a link target', '# T\n\n[x](https://example.com/a**b**)\n'],
    ['bold across a link', '# T\n\n**a [b** c](https://example.com)\n'],
    ['an unclosed comment', '# T\n\n<!-- note\n\n## A {#a}\n\nHidden?\n'],
    ['a stray comment end', '# T\n\ntext --> more\n'],
    ['a link to no section', '# T\n\n## A {#a}\n\n[x](#b)\n'],
    ['a list number out of order', '# T\n\n1. a\n3. b\n'],
    ['the same id twice', '# T\n\n## A {#a}\n\n## B {#a}\n'],
    ['unbalanced bold', '# T\n\nsome **bold\n'],
  ])('%s fails the build', (_name, md) => {
    expect(() => render(md)).toThrow();
  });
});

/** The tables of [lines], each its lines. */
const tables = (lines: string[]) => lines.reduce<string[][]>((acc, l, i) => {
  if (!l.startsWith('|')) return acc;
  if ((lines[i - 1] ?? '').startsWith('|')) acc[acc.length - 1].push(l);
  else acc.push([l]);
  return acc;
}, []);

describe('docs/legal', () => {
  const shape = (md: string) => {
    const lines: string[] = publishedSource(md).split('\n');
    return {
      ids: [...md.matchAll(/^## .+\{#([\w-]+)\}$/gm)].map((m) => m[1]),
      subheadings: lines.filter((l) => l.startsWith('### ')).length,
      // Each table as columns × rows, each list as its kind and length, in order.
      tables: tables(lines).map((t) => `${t[0].split('|').length - 2}x${t.length - 2}`),
      lists: lines.reduce<string[]>((acc, l, i) => {
        const kind = /^- /.test(l) ? 'ul' : /^\d+\. /.test(l) ? 'ol' : null;
        if (!kind) return acc;
        const prev = lines[i - 1] ?? '';
        if ((kind === 'ul' && /^- /.test(prev)) || (kind === 'ol' && /^\d+\. /.test(prev))) acc[acc.length - 1] = `${kind}${Number(acc[acc.length - 1].slice(2)) + 1}`;
        else acc.push(`${kind}1`);
        return acc;
      }, []),
      placeholders: [...publishedSource(md).matchAll(/\{([A-Z][A-Z0-9_]*)\}/g)].map((m) => m[1]).sort(),
      links: [...publishedSource(md).matchAll(/\]\(([^)]+)\)/g)].map((m) => m[1].replace(/^\/en\//, '/')),
    };
  };

  it.each(LEGAL_DOCS as string[])('%s: en is the same document as ko (sections, tables, lists, placeholders, links)', (name) => {
    const ko = shape(readLegal(name, 'ko'));
    const en = shape(readLegal(name, 'en'));
    expect(en).toEqual(ko);
    expect(ko.ids.length).toBeGreaterThan(10);
  });

  it.each((LEGAL_DOCS as string[]).flatMap((name) => (LEGAL_LANGS as string[]).map((lang) => [name, lang])))('%s-%s: renders, copy rules (no middle dot), footnotes all defined', (name, lang) => {
    const md: string = readLegal(name, lang);
    expect(() => renderLegal(md, lang, `${name}-${lang}.md`)).not.toThrow();
    expect(md).not.toMatch(/[·・･]/);
    const used = new Set([...md.matchAll(/\[\^([\w-]+)\](?!:)/g)].map((m) => m[1]));
    const defined = new Set([...md.matchAll(/^\[\^([\w-]+)\]:/gm)].map((m) => m[1]));
    expect([...used].sort()).toEqual([...defined].sort());
  });

  it('the terms’ free plan is the server’s and the web’s (Entitlements.kt PlanTable.FREE, src/session/plan.ts)', () => {
    const kt = readFileSync(new URL('../../../server/src/main/kotlin/app/larmu/server/service/Entitlements.kt', import.meta.url), 'utf8');
    const free = /val FREE = Entitlements\(([^)]*)\)/.exec(kt)![1];
    const browsers = Number(/FREE_WEB_BROWSERS = (\d+)/.exec(kt)![1]);
    const value = (name: string) => {
      const v = new RegExp(`${name} = (\\w+)`).exec(free)![1];
      return v === 'FREE_WEB_BROWSERS' ? browsers : Number(v);
    };
    const server = {
      alarmDevices: value('alarmDevices'), webRingers: value('webRingers'), webSessions: value('webSessions'), groupsPerUser: value('groupsPerUser'),
      membersPerGroup: value('membersPerGroup'), activeAlarmsPerGroup: value('activeAlarmsPerGroup'), personalAlarms: value('personalAlarms'),
    };
    expect({ alarmDevices: server.alarmDevices, webRingers: server.webRingers, webSessions: server.webSessions }).toEqual(FREE_PLAN);
    const rows = (lang: string) => {
      const md: string = readLegal('terms', lang);
      const table = tables(md.slice(md.indexOf('{#free}')).split('\n'))[0].slice(2);
      // The first number of each row's limit cell.
      return table.map((l) => Number(/(\d+)/.exec(l.split('|')[2])![1]));
    };
    const expected = [server.alarmDevices, server.webRingers, server.webSessions, server.groupsPerUser, server.membersPerGroup, server.activeAlarmsPerGroup, server.personalAlarms];
    expect(rows('ko')).toEqual(expected);
    expect(rows('en')).toEqual(expected);
  });

  it('a release build lists every decision still open, and a date not after a previous version, per file', () => {
    const problems: string[] = legalReleaseProblems();
    let expected = 0;
    for (const name of LEGAL_DOCS as string[]) {
      for (const lang of LEGAL_LANGS as string[]) {
        const md: string = readLegal(name, lang);
        for (const open of openPlaceholders(md, documentValues(name, lang)) as string[]) {
          expect(problems).toContainEqual(expect.stringContaining(`docs/legal/${name}-${lang}.md: {${open}} is still open`));
          expected++;
        }
        const date: string | null = effectiveDate(name);
        for (const previous of (previousVersions(md, lang) as string[]).filter((p) => date !== null && p >= date)) {
          expect(problems).toContainEqual(expect.stringContaining(`docs/legal/${name}-${lang}.md: effective ${date} is not after the previous version ${previous}`));
          expected++;
        }
      }
    }
    expect(problems.length).toBe(expected);
  });
});
