import { validContent, type Content } from './content';

/**
 * 409 three-way comparison — the same rules as shared `DefinitionMerge` (app, offline drafts and this web share them; the
 * fixture `shared/fixtures/merge.json` runs here too). Per field: changed on one side only → that side; changed on both
 * sides to different values → a conflict that keeps the latest until the user picks. Weekdays and end date are one field
 * (a one-time rule has no end date). If the default combination is not a valid rule, nothing is merged automatically.
 */
export type Field = 'TITLE' | 'TIME' | 'REPEAT' | 'ZONE' | 'START_DATE' | 'ENABLED';
export type Side = 'BASE' | 'MINE' | 'LATEST';
export const FIELDS: readonly Field[] = ['TITLE', 'TIME', 'REPEAT', 'ZONE', 'START_DATE', 'ENABLED'];

type Value = string | boolean | { weekdays: number; endDate: string | null };

function valueOf(c: Content, f: Field): Value {
  switch (f) {
    case 'TITLE': return c.title;
    case 'TIME': return c.localTime;
    case 'REPEAT': return { weekdays: c.weekdays, endDate: c.endDate };
    case 'ZONE': return c.zoneId;
    case 'START_DATE': return c.startDate;
    case 'ENABLED': return c.enabled;
  }
}

function same(a: Value, b: Value): boolean {
  if (typeof a === 'object' && typeof b === 'object') return a.weekdays === b.weekdays && a.endDate === b.endDate;
  return a === b;
}

function put(c: Content, f: Field, v: Value): Content {
  switch (f) {
    case 'TITLE': return { ...c, title: v as string };
    case 'TIME': return { ...c, localTime: v as string };
    case 'REPEAT': { const r = v as { weekdays: number; endDate: string | null }; return { ...c, weekdays: r.weekdays, endDate: r.endDate }; }
    case 'ZONE': return { ...c, zoneId: v as string };
    case 'START_DATE': return { ...c, startDate: v as string };
    case 'ENABLED': return { ...c, enabled: v as boolean };
  }
}

export interface FieldMerge {
  field: Field;
  mineChanged: boolean;
  latestChanged: boolean;
  conflict: boolean;
  /** The side used when nobody chose: one-sided changes win, a conflict keeps the latest. */
  defaultSide: Side;
  /** Mine and latest end up different (what a choice can change). */
  differs: boolean;
}

export interface Merge {
  base: Content;
  mine: Content;
  latest: Content;
  fields: FieldMerge[];
  conflicts: Field[];
  mineOnly: Field[];
  latestOnly: Field[];
  /** What the user must decide: the conflicts, or — when the default combination is not a valid rule — every field that differs. */
  needsChoice: Field[];
  /** The content for [choices] (others on their default side), or null if that is not a valid rule. */
  resolve(choices?: Partial<Record<Field, Side>>): Content | null;
  /** The default result, or null when the user must choose ([needsChoice]). */
  merged: Content | null;
}

export function threeWay(base: Content, mine: Content, latest: Content): Merge {
  const fields = FIELDS.map((field): FieldMerge => {
    const b = valueOf(base, field), m = valueOf(mine, field), l = valueOf(latest, field);
    const mineChanged = !same(m, b), latestChanged = !same(l, b);
    const conflict = mineChanged && latestChanged && !same(m, l);
    const defaultSide: Side = conflict ? 'LATEST' : mineChanged ? 'MINE' : latestChanged ? 'LATEST' : 'BASE';
    return { field, mineChanged, latestChanged, conflict, defaultSide, differs: !same(m, l) };
  });
  const side = { BASE: base, MINE: mine, LATEST: latest };
  const resolve = (choices: Partial<Record<Field, Side>> = {}): Content | null => {
    let out = base;
    for (const f of fields) out = put(out, f.field, valueOf(side[choices[f.field] ?? f.defaultSide], f.field));
    return validContent(out) ? out : null;
  };
  const merged = resolve();
  return {
    base, mine, latest, fields, merged, resolve,
    conflicts: fields.filter((f) => f.conflict).map((f) => f.field),
    mineOnly: fields.filter((f) => f.mineChanged && !f.latestChanged).map((f) => f.field),
    latestOnly: fields.filter((f) => f.latestChanged && !f.mineChanged).map((f) => f.field),
    needsChoice: merged !== null ? fields.filter((f) => f.conflict).map((f) => f.field) : fields.filter((f) => f.differs).map((f) => f.field),
  };
}
