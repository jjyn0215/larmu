import { useMemo, useRef, useState, type KeyboardEvent } from 'react';
import type { Alarm } from '../api';
import { Button } from '../components/Button';
import { Dialog } from '../components/Dialog';
import { useT } from '../i18n/I18nProvider';
import type { StringKey } from '../i18n/strings';
import { contentOf, sameContent, type Content } from './content';
import type { Formats } from './format';
import { threeWay, type Field, type Side } from './merge';
import { useZonePlaces } from './zoneNames';

/** A save answered 409 REVISION_CONFLICT with the latest alarm (G2). [base] is what the edit started from. */
export interface Conflict {
  alarmId: string;
  base: Content;
  baseRevision: string;
  /** What was sent (title trimmed, a blank title defaulted): compared with base and latest. */
  mine: Content;
  /** The editor's own input, given back by “edit again” (absent: same as [mine]). */
  draft?: Content;
  /** What the editor opened with (PeekEdit.start), given back by “edit again” (absent: [base]). */
  start?: Content;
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
  /**
   * Back to the peek with my edit and its ORIGINAL base untouched (design README H3, shared DraftPolicy.reedit): saving
   * again goes to the server with the old revision and so comes back here, to compare again — never saved unpicked.
   */
  onReedit(): void;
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
    <Dialog open={conflict !== null} onClose={conflict ? () => onReedit() : undefined} role="alertdialog" size="lg"
      title={t('cf.title')} className="cfdlg">
      {conflict ? <ConflictBody key={`${conflict.alarmId}:${conflict.latest.definition.revision}`} conflict={conflict} f={f} online={online} saving={saving}
        onApply={onApply} onKeepLatest={onKeepLatest} onReedit={onReedit} /> : null}
    </Dialog>
  );
}

/**
 * What the comparison shows and picks (web v4 plan 3.1: the old dialog's and the v4 one's): the three-way merge of base, mine
 * and latest (shared DefinitionMerge), who saved first and when, each changed field's values, the picks (latest by default)
 * and what they make (null: not a valid alarm).
 */
export function useConflictView(conflict: Conflict, f: Formats) {
  const t = useT();
  useZonePlaces(f.lang);
  const latest = useMemo(() => contentOf(conflict.latest), [conflict]);
  const merge = useMemo(() => threeWay(conflict.base, conflict.mine, latest), [conflict, latest]);
  const [choices, setChoices] = useState<Partial<Record<Field, Side>>>({});
  const resolved = merge.resolve(choices);
  // A personal alarm only I can change: whoever saved first was me, in another tab or on another device (web polish
  // 2026-12-03: not “지민님이 먼저 저장했어요”).
  const mine = conflict.latest.definition.scope === 'PERSONAL';
  const name = mine ? null : conflict.latest.definition.updatedByDisplayName ?? null;
  const updatedAt = conflict.latest.definition.updatedAt ?? null;
  const ago = updatedAt ? f.ago(updatedAt) : '';
  const byName = name ?? t('cf.someone');
  const show = (field: Field, c: Content): string => {
    switch (field) {
      case 'TITLE': return c.title || '—';
      case 'TIME': return f.wallTime(c.localTime);
      case 'REPEAT': return c.endDate ? t('web.cf.repeatUntil', { days: f.days(c.weekdays), end: f.dayLabel(c.endDate) }) : f.days(c.weekdays);
      case 'ZONE': return f.zoneLabel(c.zoneId);
      case 'START_DATE': return f.dayLabel(c.startDate);
      case 'ENABLED': return t(c.enabled ? 'web.cf.on' : 'badge.off');
    }
  };
  /** Who saved first and when; revisions and the 409 stay in the diagnostics (copy-diet §3). */
  const said = mine ? t('web.cf.savedElsewhere', { ago }) : name ? t('web.cf.savedBy', { name, ago }) : t('web.cf.savedAnon', { ago });
  const rows = merge.fields.filter((x) => x.mineChanged || x.latestChanged).map((row) => ({
    ...row,
    label: t(LABEL[row.field]),
    choose: merge.needsChoice.includes(row.field),
    picked: choices[row.field] ?? (row.defaultSide === 'MINE' ? 'MINE' as const : 'LATEST' as const),
    latestSide: mine ? t('web.cf.elsewhere') : name ? t('web.cf.theirs', { name }) : t('web.cf.theirsAnon'),
    /** A field only one side changed (or both alike): its value, and who changed it. */
    one: { value: show(row.field, row.latestChanged ? latest : conflict.mine),
      who: row.latestChanged && row.mineChanged ? t('cf.same') : row.latestChanged ? (mine ? t('web.cf.onlyElsewhere') : t('web.cf.onlyTheirs', { name: byName })) : t('web.cf.onlyMine') },
  }));
  const pick = (field: Field, side: Side) => setChoices((c) => ({ ...c, [field]: side }));
  return { latest, resolved, said, rows, pick, show };
}

function ConflictBody({ conflict, f, online, saving, onApply, onKeepLatest, onReedit }: ConflictDialogProps & { conflict: Conflict }) {
  const t = useT();
  const { latest, resolved, said, rows, pick, show } = useConflictView(conflict, f);
  return (
    <>
      {/* Who saved first and when; revisions and the 409 stay in the diagnostics (copy-diet §3). */}
      <p>{said}</p>
      <div className="cf-list">
        {rows.map((row) => (
          <div key={row.field} className={row.choose ? 'cf-row glass both' : 'cf-row glass'}>
            <div className="cf-lbl"><span>{row.label}</span><span className="muted small">{t('cf.base', { v: show(row.field, conflict.base) })}</span></div>
            {row.choose ? (
              <RadioCards label={row.label} value={row.picked}
                onChange={(side) => pick(row.field, side)}
                options={[
                  { value: 'LATEST', label: row.latestSide, detail: show(row.field, latest), thin: row.field === 'TIME' },
                  { value: 'MINE', label: t('cf.useMine'), detail: show(row.field, conflict.mine), thin: row.field === 'TIME' },
                ]} />
            ) : (
              <div className="cf-one">
                <span className={row.field === 'TIME' ? 'cf-o-v thin' : 'cf-o-v'}>{row.one.value}</span>
                <span className="muted small">{row.one.who}</span>
              </div>
            )}
          </div>
        ))}
      </div>
      {resolved === null ? <p className="notice-line problem" role="alert">{t('web.cf.invalid')}</p> : null}
      {!online ? <p className="notice-line" role="status">{t('save.needConnection')}</p> : null}
      <div className="dl-acts">
        <Button variant="text" onClick={() => onReedit()}>{t('cf.reedit')}</Button>
        <Button onClick={onKeepLatest}>{t('cf.discardMine')}</Button>
        <Button variant="primary" disabled={!resolved || !online || saving} aria-busy={saving || undefined} onClick={() => resolved && onApply(resolved)}>
          {t('web.cf.apply')}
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
