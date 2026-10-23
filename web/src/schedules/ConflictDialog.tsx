import { useMemo, useRef, useState, type KeyboardEvent } from 'react';
import type { Alarm } from '../api';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { Icon } from '../components/Icon';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { contentOf, sameContent, type Content } from './content';
import type { Formats } from './format';
import { threeWay, type Field, type Side } from './merge';

/** A save answered 409 REVISION_CONFLICT with the latest alarm (G2). [base] is what the edit started from. */
export interface Conflict {
  alarmId: string;
  base: Content;
  baseRevision: string;
  mine: Content;
  latest: Alarm;
}

const LABEL: Record<Field, StringKey> = {
  TITLE: 'cf.f.name', TIME: 'cf.f.time', REPEAT: 'cf.f.days', ZONE: 'cf.f.tz', START_DATE: 'web.cf.startDate', ENABLED: 'web.cf.enabled',
};

export interface ConflictDialogProps {
  conflict: Conflict | null;
  f: Formats;
  online: boolean;
  saving: boolean;
  /** Save the picked combination on top of the latest revision (the server checks it again). */
  onApply(content: Content): void;
  /** Keep the latest, drop my edit. */
  onKeepLatest(): void;
  /** Back to the peek with the edit rebased on the latest (one-sided changes of theirs adopted). */
  onReedit(content: Content): void;
}

/**
 * 409 comparison (design web.js conflictDialog, same rules as the app: shared DefinitionMerge): base → latest (who and when,
 * D5: the name only when the server gives one) / my change; only overlapping fields are picked (latest by default), nothing
 * is merged automatically beyond one-sided changes, and the picks are saved on top of the latest as rev+1.
 */
export function ConflictDialog({ conflict, f, online, saving, onApply, onKeepLatest, onReedit }: ConflictDialogProps) {
  const t = useT();
  // Esc = “edit again” (design: 다시 편집 = 뒤로, the edit is kept).
  return (
    <Dialog open={conflict !== null} onClose={conflict ? () => onReedit(rebaseOnLatest(conflict)) : undefined} role="alertdialog" size="lg"
      title={t('cf.title')} className="cfdlg">
      {conflict ? <ConflictBody key={`${conflict.alarmId}:${conflict.latest.definition.revision}`} conflict={conflict} f={f} online={online} saving={saving}
        onApply={onApply} onKeepLatest={onKeepLatest} onReedit={onReedit} /> : null}
    </Dialog>
  );
}

/**
 * “Edit again”: the edit continues on top of the latest — their one-sided changes are taken in, overlapping fields keep my
 * value (I saw both), so a later save never silently undoes what they changed. Unchanged edit if that is not a valid rule.
 */
export function rebaseOnLatest(conflict: Conflict): Content {
  const merge = threeWay(conflict.base, conflict.mine, contentOf(conflict.latest));
  return merge.resolve(Object.fromEntries(merge.conflicts.map((c) => [c, 'MINE' as const]))) ?? conflict.mine;
}

function ConflictBody({ conflict, f, online, saving, onApply, onKeepLatest, onReedit }: ConflictDialogProps & { conflict: Conflict }) {
  const t = useT();
  const latest = useMemo(() => contentOf(conflict.latest), [conflict]);
  const merge = useMemo(() => threeWay(conflict.base, conflict.mine, latest), [conflict, latest]);
  const [choices, setChoices] = useState<Partial<Record<Field, Side>>>({});
  const resolved = merge.resolve(choices);
  const latestRev = BigInt(conflict.latest.definition.revision);
  const nextRev = resolved && !sameContent(resolved, latest) ? latestRev + 1n : latestRev;
  const name = conflict.latest.definition.updatedByDisplayName ?? null;
  const updatedAt = conflict.latest.definition.updatedAt ?? null;
  const ago = updatedAt ? f.ago(updatedAt) : '';
  const byName = name ?? t('cf.someone');
  const show = (field: Field, c: Content): string => {
    switch (field) {
      case 'TITLE': return c.title || '—';
      case 'TIME': return f.wallTime(c.localTime);
      case 'REPEAT': return c.endDate ? `${f.days(c.weekdays)} · ~${f.dayLabel(c.endDate)}` : f.days(c.weekdays);
      case 'ZONE': return `${f.zoneCity(c.zoneId)} · ${f.utcOffset(c.zoneId)}`;
      case 'START_DATE': return f.dayLabel(c.startDate);
      case 'ENABLED': return t(c.enabled ? 'web.cf.on' : 'badge.off');
    }
  };
  const rows = merge.fields.filter((x) => x.mineChanged || x.latestChanged);
  return (
    <>
      <p>
        {name ? t('cf.who', { name, ago, rev: conflict.latest.definition.revision }) : t('web.cf.whenOnly', { ago, rev: conflict.latest.definition.revision })}
        {' · '}{t('cf.mineBase', { rev: conflict.baseRevision })}
      </p>
      <div className="cf-list">
        {rows.map((row) => {
          const choose = merge.needsChoice.includes(row.field);
          const label = t(LABEL[row.field]);
          return (
            <div key={row.field} className={choose ? 'cf-row glass both' : 'cf-row glass'}>
              <div className="cf-lbl"><span>{label}</span><span className="muted small">{t('cf.base', { v: show(row.field, conflict.base) })}</span></div>
              {choose ? (
                <RadioCards label={label} value={choices[row.field] ?? (row.defaultSide === 'MINE' ? 'MINE' : 'LATEST')}
                  onChange={(side) => setChoices((c) => ({ ...c, [row.field]: side }))}
                  options={[
                    { value: 'LATEST', label: t('cf.keepTheirs', { name: byName }), detail: show(row.field, latest), thin: row.field === 'TIME' },
                    { value: 'MINE', label: t('cf.useMine'), detail: show(row.field, conflict.mine), thin: row.field === 'TIME' },
                  ]} />
              ) : (
                <div className="cf-one">
                  <span className={row.field === 'TIME' ? 'cf-o-v thin' : 'cf-o-v'}>{show(row.field, row.latestChanged ? latest : conflict.mine)}</span>
                  <span className="muted small">{row.latestChanged && row.mineChanged ? t('cf.same') : row.latestChanged ? t('cf.onlyTheirs', { name: byName }) : t('cf.onlyMine')}</span>
                </div>
              )}
            </div>
          );
        })}
      </div>
      {resolved === null ? <p className="notice-line problem" role="alert">{t('web.cf.invalid')}</p> : null}
      <p className="note"><Icon name="merge" size={20} /><span><b>{t('cf.ruleB')}</b>{t('cf.rule', { rev: String(latestRev), next: String(nextRev) })}</span></p>
      {!online ? <p className="notice-line" role="status">{t('save.needConnection')}</p> : null}
      <div className="dl-acts">
        <Button variant="text" onClick={() => onReedit(rebaseOnLatest(conflict))}>{t('cf.reedit')}</Button>
        <Button onClick={onKeepLatest}>{t('cf.discardMine')}</Button>
        <Button variant="primary" disabled={!resolved || !online || saving} aria-busy={saving || undefined} onClick={() => resolved && onApply(resolved)}>
          {t('cf.apply', { rev: String(nextRev) })}
        </Button>
      </div>
    </>
  );
}

interface RadioCard<V extends string> { value: V; label: string; detail: string; thin?: boolean }

/** Radio cards (design `.cf-opts`, README 접근성: 충돌 선택지 `radiogroup/radio`, arrow keys move and select). */
function RadioCards<V extends string>({ label, value, options, onChange }: { label: string; value: V; options: RadioCard<V>[]; onChange(v: V): void }) {
  const group = useRef<HTMLDivElement>(null);
  const index = options.findIndex((o) => o.value === value);
  const onKeyDown = (e: KeyboardEvent) => {
    const step = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[e.key];
    if (step === undefined) return;
    e.preventDefault();
    const next = (index + step + options.length) % options.length;
    onChange(options[next].value);
    group.current?.querySelectorAll<HTMLElement>('[role="radio"]')[next]?.focus();
  };
  return (
    <div ref={group} className="cf-opts" role="radiogroup" aria-label={label} onKeyDown={onKeyDown}>
      {options.map((o) => (
        <button key={o.value} type="button" role="radio" className="cf-opt" aria-checked={o.value === value} tabIndex={o.value === value ? 0 : -1} onClick={() => onChange(o.value)}>
          <span className="cf-o-l">{o.label}</span>
          <span className={o.thin ? 'cf-o-v thin' : 'cf-o-v'}>{o.detail}</span>
        </button>
      ))}
    </div>
  );
}
