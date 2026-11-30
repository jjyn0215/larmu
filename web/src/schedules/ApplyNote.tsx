import { InfoTip } from '../components/InfoTip';
import { useT } from '../i18n/I18nProvider';

/**
 * Next to device apply states (the schedules and the peek, design/web-v2 문구를 줄이는 위치): that they are not a record of
 * ringing, with “ⓘ” — the order they go in — and the full definitions in the help (it replaced the legend panel).
 */
export function ApplyNote() {
  const t = useT();
  return (
    <p className="apply-note muted small">
      <span>{t('web.applyNote')}</span>
      <InfoTip about={t('web.col.apply')} more="apply">{t('web.applyTip')}</InfoTip>
    </p>
  );
}
