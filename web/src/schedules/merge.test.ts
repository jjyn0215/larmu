import { describe, expect, it } from 'vitest';
import fixture from '../../../shared/fixtures/merge.json';
import type { Content } from './content';
import { threeWay, type Field, type Side } from './merge';

/*
 * The same fixture the shared JVM, Android host and server conformance runs read (shared/fixtures/merge.json): the web's
 * 409 comparison must give the same answers as the app's DefinitionMerge.
 */
type Overrides = { title?: string; time?: string; weekdays?: number; zone?: string; startDate?: string; endDate?: string | null; enabled?: boolean };

const DEFAULTS: Content = { title: 'Wake', localTime: '07:00', weekdays: 127, zoneId: 'Asia/Seoul', startDate: '2026-10-20', endDate: null, enabled: true };

const content = (base: Overrides, side: Overrides = {}): Content => {
  const o = { ...base, ...side };
  return {
    title: o.title ?? DEFAULTS.title, localTime: o.time ?? DEFAULTS.localTime, weekdays: o.weekdays ?? DEFAULTS.weekdays, zoneId: o.zone ?? DEFAULTS.zoneId,
    startDate: o.startDate ?? DEFAULTS.startDate, endDate: 'endDate' in o ? o.endDate ?? null : DEFAULTS.endDate, enabled: o.enabled ?? DEFAULTS.enabled,
  };
};

const render = (c: Content | null) => (c === null ? null : [c.title, c.localTime, c.weekdays, c.zoneId, c.startDate, c.endDate ?? 'null', c.enabled].join('|'));

interface Case {
  name: string;
  base: Overrides;
  mine: Overrides;
  latest: Overrides;
  expected: { merged: string | null; valid?: boolean; conflicts: Field[]; needsChoice?: Field[]; mineOnly: Field[]; latestOnly: Field[] };
  resolve?: { choices: Partial<Record<Field, Side>>; expected: string | null }[];
}

describe('409 three-way comparison = shared DefinitionMerge (shared/fixtures/merge.json)', () => {
  const cases = (fixture as { cases: Case[] }).cases;

  it('reads every fixture case', () => {
    expect(cases.length).toBeGreaterThanOrEqual(9);
  });

  for (const c of cases) {
    it(c.name, () => {
      // Each side starts from the base's values, then applies its own changes (as the fixture describes).
      const base = content(c.base);
      const merge = threeWay(base, content(c.base, c.mine), content(c.base, c.latest));
      expect(render(merge.merged)).toBe(c.expected.merged);
      if (c.expected.valid !== undefined) expect(merge.merged !== null).toBe(c.expected.valid);
      expect(merge.conflicts).toEqual(c.expected.conflicts);
      expect(merge.needsChoice).toEqual(c.expected.needsChoice ?? c.expected.conflicts);
      expect(merge.mineOnly).toEqual(c.expected.mineOnly);
      expect(merge.latestOnly).toEqual(c.expected.latestOnly);
      for (const r of c.resolve ?? []) expect(render(merge.resolve(r.choices))).toBe(r.expected);
    });
  }
});
