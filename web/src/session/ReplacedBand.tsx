import { useEffect } from 'react';
import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { useT } from '../i18n/I18nProvider';
import { Band, BAND_RANK } from '../layout/Bands';
import { useToast } from '../layout/Toaster';
import { useSession } from './SessionProvider';

/**
 * After a sign-in that signed other browsers out (design web.js replacedBand, FR-031 — the signing-in side): “이전 브라우저
 * (이름)에서 로그아웃됐어요” — “이름 외 N개” for more than one, “다른 브라우저” when none has a name. Said once as a toast; a band
 * that stays until “확인” only when one of them was ringing, because its backup ringing is off now too (web polish
 * 2026-12-03: not a card on every sign-in).
 */
export function ReplacedBand() {
  const t = useT();
  const toast = useToast();
  const { replaced, dismissReplaced } = useSession();
  // One named browser: its name; several, or named and nameless mixed: the first name and how many more (W6 · R2); none named:
  // “다른 브라우저”.
  const name = !replaced || replaced.names.length === 0 ? null
    : replaced.count === 1 ? replaced.names[0] : t('web.nameAndMore', { name: replaced.names[0], n: replaced.count - 1 });
  const what = name === null ? t('wso.replacedAnon') : t('wso.replaced', { name });
  const quiet = !!replaced && !replaced.ringing;
  useEffect(() => {
    if (!quiet) return;
    toast.show(what);
    dismissReplaced();
  }, [quiet, what, toast, dismissReplaced]);
  if (!replaced?.ringing) return null;
  return (
    <Band rank={BAND_RANK.replaced}>
      <div className="note glass wband" role="status">
        <Icon name="alert" size={20} />
        <div className="grow"><b>{what}</b><span> {t('wso.replacedRinger')}</span></div>
        <Button size="sm" onClick={dismissReplaced}>{t('common.ok')}</Button>
      </div>
    </Band>
  );
}
