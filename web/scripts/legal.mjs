// The terms and the privacy policy (user decision 2026-12-03: formal launch versions). Their text lives in docs/legal as
// Markdown, one file per document and language (`privacy-ko.md`, `terms-en.md`…): ko is the original, en its equal translation,
// and no other language has them (they link to en). The same files are the review copy: what is reviewed is what is published.
// This module turns them into the policy pages' HTML (site-pages.mjs): a small, strict subset of Markdown, so a construct it
// does not know fails the build instead of showing up as stray marks.
//
// Written by hand, read by people: one `# Title`, `## Heading {#id}` and `### Subheading`, paragraphs, `- ` and `1. ` lists (one
// level), pipe tables with a header row, `**bold**`, `[text](https://… | mailto:… | /path | #id)`, `` `code` ``. Review notes for
// the reader of the file are not published: HTML comments (`<!-- … -->`, an unclosed one fails) and footnotes (`[^id]` and their
// `[^id]: …` lines, the legal basis of a clause). Placeholders are `{UPPER_CASE}`: `{OPERATOR_EMAIL}` comes from
// src/operator.json, `{EFFECTIVE_DATE}` from docs/legal/effective.json (one date per document, ko and en alike, written just
// before the release that publishes that version; null until then). Any placeholder without a value stays visible — a release
// build (LARMU_RELEASE=1, `pnpm build:release`) refuses to publish one, and refuses a date that is not after every previous
// version the document lists (its `- 이전 버전:` / `- Previous version…:` line): a new version's text must not go out under the
// old version's date.
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

export const LEGAL_DOCS = ['privacy', 'terms'];
export const LEGAL_LANGS = ['ko', 'en'];
const OPERATOR = JSON.parse(readFileSync(fileURLToPath(new URL('../src/operator.json', import.meta.url)), 'utf8'));
/** The table of contents' name (the documents exist in ko and en only). */
const TOC = { ko: '목차', en: 'Contents' };

/**
 * docs/legal/effective.json: per document (`terms`, `privacy`), the day its published version takes effect (YYYY-MM-DD, a KST
 * date), or null while undecided. The web's policy versions are the same values (src/session/policy.ts reads this file).
 */
export const EFFECTIVE_FILE = fileURLToPath(new URL('../../docs/legal/effective.json', import.meta.url));
export function effectiveDate(name, file = EFFECTIVE_FILE) {
  if (!LEGAL_DOCS.includes(name)) throw new Error(`effectiveDate: no document ${name}`);
  const all = JSON.parse(readFileSync(file, 'utf8'));
  const extra = Object.keys(all).filter((k) => !LEGAL_DOCS.includes(k));
  if (extra.length) throw new Error(`${file}: unknown key ${extra.join(', ')} (one date per document: ${LEGAL_DOCS.join(', ')})`);
  const value = all[name] ?? null;
  if (value === null) return null;
  if (!isDate(value)) throw new Error(`${file}: ${name} ${value} must be a date, YYYY-MM-DD`);
  return value;
}
function isDate(value) {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const date = new Date(`${value}T00:00:00Z`);
  return !Number.isNaN(date.getTime()) && date.toISOString().slice(0, 10) === value;
}

/** [iso] (YYYY-MM-DD) as each document writes a date: `2026년 12월 10일`, `December 10, 2026`. */
export function formatDate(iso, lang) {
  const [y, m, d] = iso.split('-').map(Number);
  if (lang === 'ko') return `${y}년 ${m}월 ${d}일`;
  return new Date(Date.UTC(y, m - 1, d)).toLocaleDateString('en-US', { year: 'numeric', month: 'long', day: 'numeric', timeZone: 'UTC' });
}

/** The placeholders this module fills in [lang]; every other `{UPPER_CASE}` (and the date while it is null) is still open. */
export function placeholderValues(lang, effective = null) {
  return { OPERATOR_EMAIL: OPERATOR.email, ...(effective ? { EFFECTIVE_DATE: formatDate(effective, lang) } : {}) };
}

/** What document [name] in [lang] fills in: the operator's email and that document's effective date. */
export const documentValues = (name, lang) => placeholderValues(lang, effectiveDate(name));

const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
const iso = (y, m, d) => `${y}-${String(m).padStart(2, '0')}-${String(d).padStart(2, '0')}`;
/**
 * The previous versions [md] lists (YYYY-MM-DD, as written): its one line `- 이전 버전: 2026년 12월 4일 시행, …` (ko) or
 * `- Previous version(s): effective December 4, 2026 and …` (en). None when the document has no such line.
 */
export function previousVersions(md, lang) {
  const line = publishedSource(md).split('\n').find((l) => (lang === 'ko' ? /^- 이전 버전:/ : /^- Previous versions?:/).test(l));
  if (!line) return [];
  return lang === 'ko'
    ? [...line.matchAll(/(\d{4})년 (\d{1,2})월 (\d{1,2})일/g)].map((m) => iso(m[1], m[2], m[3]))
    : [...line.matchAll(new RegExp(`(${MONTHS.join('|')}) (\\d{1,2}), (\\d{4})`, 'g'))].map((m) => iso(m[3], MONTHS.indexOf(m[1]) + 1, m[2]));
}

/** docs/legal/<name>-<lang>.md */
export const legalFile = (name, lang) => fileURLToPath(new URL(`../../docs/legal/${name}-${lang}.md`, import.meta.url));
export const readLegal = (name, lang) => readFileSync(legalFile(name, lang), 'utf8');

const escape = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
const PLACEHOLDER = /\{([A-Z][A-Z0-9_]*)\}/g;
/** Link targets: https, mailto, a path on this site (never `//host`, a scheme-relative address) or a section. */
const LINK = /^(https:\/\/|mailto:|\/(?!\/)|#)/;

/** The source without what is never published: HTML comments and footnotes (their marks and their lines). */
export function publishedSource(md) {
  const uncommented = md.replace(/<!--[\s\S]*?-->/g, '');
  const stray = /<!--|-->/.exec(uncommented);
  if (stray) {
    const line = uncommented.slice(0, stray.index).split('\n').length;
    throw new Error(`line ${line} (after comments): ${stray[0]} without its pair — a comment that never ends would hide the rest`);
  }
  return uncommented.split('\n').filter((line) => !/^\[\^[\w-]+\]:/.test(line)).join('\n').replace(/\[\^[\w-]+\]/g, '');
}

/** Placeholders left after the known ones are filled ([values], ko's by default): the decisions still open in [md]. */
export function openPlaceholders(md, values = placeholderValues('ko')) {
  return [...new Set([...publishedSource(md).matchAll(PLACEHOLDER)].map((m) => m[1]).filter((name) => !(name in values)))].sort();
}

const bold = (s) => s.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>');

function inline(text, where, values) {
  const filled = text.replace(PLACEHOLDER, (whole, name) => values[name] ?? whole);
  if (/<|>/.test(filled)) throw new Error(`${where}: no HTML in the text (${text.trim()})`);
  // Code first, so what is inside it stays as written; then links, set aside so that no mark reaches an attribute; then bold
  // (in the text and in a link's label).
  const codes = [];
  const links = [];
  let out = escape(filled).replace(/`([^`]+)`/g, (_, c) => `\u0000${codes.push(c) - 1}\u0000`);
  out = out.replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, (_, label, href) => {
    if (!LINK.test(href)) throw new Error(`${where}: link ${href} must be https:, mailto:, /path or #id`);
    if (/[*`\u0000]/.test(href)) throw new Error(`${where}: link ${href} carries a mark`);
    return `\u0001${links.push({ label, href }) - 1}\u0001`;
  });
  out = bold(out);
  const rest = out.replace(/<\/?strong>/g, '') + links.map((l) => bold(l.label).replace(/<\/?strong>/g, '')).join(' ');
  if (/[*_]{2}|\[[^\]]*\]\(/.test(rest)) throw new Error(`${where}: unknown inline mark in ${text.trim()}`);
  out = out.replace(/\u0001(\d+)\u0001/g, (_, i) => {
    const { label, href } = links[Number(i)];
    const external = href.startsWith('https://');
    return `<a href="${href}"${external ? ' rel="noopener noreferrer"' : ''}>${bold(label)}</a>`;
  });
  return out.replace(/\u0000(\d+)\u0000/g, (_, i) => `<code>${codes[Number(i)]}</code>`);
}

const cells = (line) => line.trim().replace(/^\|/, '').replace(/\|$/, '').split('|').map((c) => c.trim());

/**
 * [md] → { title, html, headings }: the `# Title` apart (the page's own heading and <title>), every `##` a section with its id,
 * a table of contents after the opening paragraphs. [where] names the file in errors.
 */
export function renderLegal(md, lang, where = 'legal', values = placeholderValues(lang)) {
  let source;
  try { source = publishedSource(md); } catch (e) { throw new Error(`${where}: ${e.message}`); }
  const lines = source.split('\n');
  let title = null;
  const blocks = []; // { type, … }
  for (let i = 0; i < lines.length;) {
    const line = lines[i];
    const at = `${where}:${i + 1}`;
    if (!line.trim()) { i++; continue; }
    if (/^\s/.test(line)) throw new Error(`${at}: no indented lines (one list level, no code blocks)`);
    let m;
    if ((m = /^# (.+)$/.exec(line))) {
      if (title !== null || blocks.length) throw new Error(`${at}: one # title, first`);
      title = m[1].trim(); i++; continue;
    }
    if ((m = /^## (.+?)\s*\{#([a-z0-9-]+)\}$/.exec(line))) { blocks.push({ type: 'h2', text: m[1], id: m[2], at }); i++; continue; }
    if (/^## /.test(line)) throw new Error(`${at}: a ## heading needs its id ({#id})`);
    if ((m = /^### (.+)$/.exec(line))) { blocks.push({ type: 'h3', text: m[1], at }); i++; continue; }
    if (/^#/.test(line)) throw new Error(`${at}: only #, ## and ### headings`);
    if (/^\|/.test(line)) {
      const rows = [];
      while (i < lines.length && /^\|/.test(lines[i])) rows.push(cells(lines[i++]));
      if (rows.length < 3 || !rows[1].every((c) => /^:?-{3,}:?$/.test(c))) throw new Error(`${at}: a table is a header row, a |---| row and rows`);
      const width = rows[0].length;
      rows.forEach((r, k) => { if (r.length !== width) throw new Error(`${at}: table row ${k + 1} has ${r.length} cells, not ${width}`); });
      blocks.push({ type: 'table', head: rows[0], rows: rows.slice(2), at });
      continue;
    }
    const list = /^- /.test(line) ? 'ul' : /^\d+\. /.test(line) ? 'ol' : null;
    if (list) {
      // A numbered list broken by a bullet list or a table goes on with its number (`<ol start>`): clauses keep theirs.
      const start = list === 'ol' ? Number(/^(\d+)\. /.exec(line)[1]) : 1;
      const items = [];
      while (i < lines.length && (list === 'ul' ? /^- /.test(lines[i]) : /^\d+\. /.test(lines[i]))) {
        if (list === 'ol' && Number(/^(\d+)\. /.exec(lines[i])[1]) !== start + items.length) throw new Error(`${where}:${i + 1}: list number out of order`);
        items.push(lines[i++].replace(/^(- |\d+\. )/, ''));
      }
      blocks.push({ type: list, items, start, at });
      continue;
    }
    if (/^(>|\*|\+|```|<)/.test(line)) throw new Error(`${at}: unsupported Markdown (${line.slice(0, 20)})`);
    const para = [];
    while (i < lines.length && lines[i].trim() && !/^(#|\||- |\d+\. |\s)/.test(lines[i])) para.push(lines[i++].trim());
    blocks.push({ type: 'p', text: para.join(' '), at });
  }
  if (!title) throw new Error(`${where}: no # title`);

  const html = [];
  const headings = blocks.filter((b) => b.type === 'h2');
  let open = false;
  let tocDone = false;
  const toc = () => `<nav class="site-toc" aria-labelledby="toc-title"><h2 id="toc-title">${TOC[lang]}</h2><ol>` +
    headings.map((h) => `<li><a href="#${h.id}">${inline(h.text, h.at, values)}</a></li>`).join('') + '</ol></nav>';
  for (const b of blocks) {
    if (b.type === 'h2') {
      if (!tocDone) { html.push(toc()); tocDone = true; }
      if (open) html.push('</section>');
      html.push(`<section aria-labelledby="${b.id}"><h2 id="${b.id}">${inline(b.text, b.at, values)}</h2>`);
      open = true;
    } else if (b.type === 'h3') html.push(`<h3>${inline(b.text, b.at, values)}</h3>`);
    else if (b.type === 'p') html.push(`<p>${inline(b.text, b.at, values)}</p>`);
    else if (b.type === 'ul' || b.type === 'ol') {
      html.push(`<${b.type}${b.start > 1 ? ` start="${b.start}"` : ''}>${b.items.map((t) => `<li>${inline(t, b.at, values)}</li>`).join('')}</${b.type}>`);
    }
    else if (b.type === 'table') {
      // Wide tables scroll in their own box on a narrow screen; the first column names the row.
      html.push(`<div class="site-table" tabindex="0" role="region" aria-label="${escape(b.head.join(', '))}"><table><thead><tr>` +
        b.head.map((c) => `<th scope="col">${inline(c, b.at, values)}</th>`).join('') + '</tr></thead><tbody>' +
        b.rows.map((r) => `<tr>${r.map((c, k) => (k === 0 ? `<th scope="row">${inline(c, b.at, values)}</th>` : `<td>${inline(c, b.at, values)}</td>`)).join('')}</tr>`).join('') +
        '</tbody></table></div>');
    }
  }
  if (open) html.push('</section>');
  const ids = headings.map((h) => h.id);
  const dup = ids.find((id, k) => ids.indexOf(id) !== k);
  if (dup) throw new Error(`${where}: section id #${dup} twice`);
  for (const [, href] of html.join('').matchAll(/href="#([^"]+)"/g)) if (!ids.includes(href) && href !== 'toc-title') throw new Error(`${where}: link to #${href}, no such section`);
  return { title: inline(title, where, values), html: html.join(''), headings: headings.map((h) => ({ id: h.id, text: h.text })) };
}

/** The page body of document [name] in [lang] (ko or en). */
export const legalPage = (name, lang) => renderLegal(readLegal(name, lang), lang, `docs/legal/${name}-${lang}.md`, documentValues(name, lang));

/**
 * What a release build must not publish, per file: every open placeholder, and an effective date that is not after every
 * previous version the file lists (a new version written in, its release day not yet: docs/legal/README.md “고칠 때”).
 */
export function legalReleaseProblems() {
  return LEGAL_DOCS.flatMap((name) => LEGAL_LANGS.flatMap((lang) => {
    const md = readLegal(name, lang);
    const file = `docs/legal/${name}-${lang}.md`;
    const open = openPlaceholders(md, documentValues(name, lang)).map((p) => p === 'EFFECTIVE_DATE'
      ? `${file}: {EFFECTIVE_DATE} is still open (write the date in docs/legal/effective.json "${name}")`
      : `${file}: {${p}} is still open (a decision to write in)`);
    const date = effectiveDate(name);
    const stale = date === null ? [] : previousVersions(md, lang).filter((previous) => previous >= date).map((previous) =>
      `${file}: effective ${date} is not after the previous version ${previous} (write this version's release day, KST, in docs/legal/effective.json "${name}")`);
    return [...open, ...stale];
  }));
}
