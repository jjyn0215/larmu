#!/usr/bin/env node
// Collects every test's events.json under $RUN/evidence/<run id>/ into $RUN/summary.md: console errors and warnings,
// page errors, CSP violations, failed requests and 4xx/5xx responses (normalized: ids and numbers folded), axe violations.
// Usage: node webcheck/summarize.mjs <run dir> [run id ...]
import { readdirSync, readFileSync, existsSync, writeFileSync } from 'node:fs';

const [run, ...ids] = process.argv.slice(2);
const runs = ids.length ? ids : readdirSync(`${run}/evidence`).filter((d) => /^r\d+$/.test(d));
const norm = (s) => s.replace(/0x[0-9a-f]+/gi, '0x?').replace(/[0-9a-f]{8}-[0-9a-f-]{27,}/g, '<id>').replace(/\?.*$/, '').replace(/\d{2,}/g, '#').slice(0, 160);
const rows = new Map();
for (const r of runs) {
  const base = `${run}/evidence/${r}`;
  if (!existsSync(base)) continue;
  for (const test of readdirSync(base)) {
    const file = `${base}/${test}/events.json`;
    if (!existsSync(file)) continue;
    for (const e of JSON.parse(readFileSync(file, 'utf8'))) {
      if (e.kind === 'note' || e.kind === 'layout') continue;
      if (e.kind === 'console.error' && /^Failed to load resource/.test(e.text)) continue; // the http.* rows say which
      const key = `${e.kind}|${norm(e.text)}`;
      const row = rows.get(key) ?? { kind: e.kind, text: norm(e.text), n: 0, tests: new Set() };
      row.n++; row.tests.add(`${r}/${test.slice(0, 24)}`);
      rows.set(key, row);
    }
  }
}
const sorted = [...rows.values()].sort((a, b) => a.kind.localeCompare(b.kind) || b.n - a.n);
const md = ['| 종류 | 내용(정규화) | 횟수 | 시험 수 | 예 |', '| --- | --- | --- | --- | --- |',
  ...sorted.map((x) => `| ${x.kind} | ${x.text.replace(/\|/g, '\\|')} | ${x.n} | ${x.tests.size} | ${[...x.tests][0]} |`)];
writeFileSync(`${run}/summary.md`, `# 콘솔, CSP, 네트워크 수집 (${runs.join(', ')})\n\n${md.join('\n')}\n`);
console.log(`${sorted.length} rows → ${run}/summary.md`);
