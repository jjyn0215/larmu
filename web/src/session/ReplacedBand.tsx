import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { useT } from '../i18n/I18nProvider';
import { useSession } from './SessionProvider';

/**
 * After a sign-in that signed other browsers out (design web.js replacedBand, FR-031 — the signing-in side): “이전 브라우저
 * (이름)에서 로그아웃됐어요” — “이름 외 N개” for more than one, “다른 브라우저” when none has a name — and, when one of them was
 * ringing, that its backup ringing is off too. Stays on every page until “확인”.
 */
export function ReplacedBand() {
  const t = useT();
  const { replaced, dismissReplaced } = useSession();
  if (!replaced) return null;
  // One named browser: its name; several, or named and nameless mixed: the first name and how many more (W6 · R2); none named:
  // “다른 브라우저”.
  const name = replaced.names.length === 0 ? null
    : replaced.count === 1 ? replaced.names[0] : t('web.nameAndMore', { name: replaced.names[0], n: replaced.count - 1 });
  const what = name === null ? t('wso.replacedAnon') : t('wso.replaced', { name });
  return (
    <div className="note glass wband" role="status">
      <Icon name="alert" size={20} />
      <div className="grow"><b>{what}</b>{replaced.ringing ? <span> {t('wso.replacedRinger')}</span> : null}</div>
      <Button size="sm" onClick={dismissReplaced}>{t('common.ok')}</Button>
    </div>
  );
}
