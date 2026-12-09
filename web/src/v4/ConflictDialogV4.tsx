import { Banner, Button, Dialog, Radio } from '../ds';
import { useI18n } from '../i18n/I18nProvider';
import { useConflictView, type ConflictDialogProps } from '../schedules/ConflictDialog';
import type { Conflict } from '../schedules/ConflictDialog';

/**
 * The 409 comparison in B2 (web v4 V3): the old dialog's rules and words (schedules/ConflictDialog useConflictView, shared
 * DefinitionMerge) — who saved first and when, each changed field, a choice only where both changed (latest by default), the
 * picks saved on top of the latest. Escape is “edit again”: the edit and its original base are kept.
 */
export default function ConflictDialogV4({ conflict, f, online, saving, onApply, onKeepLatest, onReedit }: ConflictDialogProps) {
  const { t } = useI18n();
  return (
    <Dialog open={conflict !== null} onClose={onReedit} role="alertdialog" title={t('cf.title')}>
      {conflict ? <Body key={`${conflict.alarmId}:${conflict.latest.definition.revision}`} conflict={conflict} f={f} online={online} saving={saving}
        onApply={onApply} onKeepLatest={onKeepLatest} onReedit={onReedit} /> : null}
    </Dialog>
  );
}

function Body({ conflict, f, online, saving, onApply, onKeepLatest, onReedit }: ConflictDialogProps & { conflict: Conflict }) {
  const { t } = useI18n();
  const { latest, resolved, said, rows, pick, show } = useConflictView(conflict, f);
  return (
    <>
      <p className="cf-said">{said}</p>
      <div className="cf-rows">
        {rows.map((row) => (row.choose ? (
          <fieldset key={row.field} className="cf-row">
            <legend><span>{row.label}</span><small>{t('cf.base', { v: show(row.field, conflict.base) })}</small></legend>
            <Radio name={`cf-${row.field}`} value="LATEST" checked={row.picked === 'LATEST'} onChange={() => pick(row.field, 'LATEST')}>
              <span className="cf-side">{row.latestSide}</span><span className="cf-val">{show(row.field, latest)}</span>
            </Radio>
            <Radio name={`cf-${row.field}`} value="MINE" checked={row.picked === 'MINE'} onChange={() => pick(row.field, 'MINE')}>
              <span className="cf-side">{t('cf.useMine')}</span><span className="cf-val">{show(row.field, conflict.mine)}</span>
            </Radio>
          </fieldset>
        ) : (
          <div key={row.field} className="cf-row">
            <span className="cf-lbl"><span>{row.label}</span><small>{t('cf.base', { v: show(row.field, conflict.base) })}</small></span>
            <span className="cf-one"><span className="cf-val">{row.one.value}</span><small>{row.one.who}</small></span>
          </div>
        )))}
      </div>
      {resolved === null ? <Banner tone="req" icon="alert" role="alert">{t('web.cf.invalid')}</Banner> : null}
      {!online ? <Banner tone="aux" icon="info" role="status">{t('save.needConnection')}</Banner> : null}
      <div className="dlg-a">
        <Button variant="text" onClick={onReedit}>{t('cf.reedit')}</Button>
        <Button onClick={onKeepLatest}>{t('cf.discardMine')}</Button>
        <Button variant="primary" disabled={!resolved || !online || saving} loading={saving} onClick={() => resolved && onApply(resolved)}>{t('web.cf.apply')}</Button>
      </div>
    </>
  );
}
