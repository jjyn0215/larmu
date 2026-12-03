import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { useT } from '../i18n/I18nProvider';
import { Band } from '../layout/Bands';
import { useOnline } from '../platform/online';
import { useSession } from './SessionProvider';

/**
 * What the connection asks of the person, above the page (design/web-v2 관리 레이아웃: offline and the like in the band at the top
 * of the page; of the bands that may fold one at a time, layout/Bands BANDS): Cloudflare Access's login expired (a request met its redirect) — reload; offline — loading and saving wait for
 * the connection; online, but the last question about the session got no answer (no answer in time, a network error, 5xx) —
 * the server is out of reach, until the next one is answered. A failed list says it in its own place too (LoadProblem); a
 * session that ended asks in its own dialog.
 */
export function ConnectionBand() {
  const t = useT();
  const online = useOnline();
  const { accessExpired, unreachable } = useSession();
  if (accessExpired) {
    return (
      <Band kind="access">
        <div className="note glass wband warn" role="alert">
          <Icon name="alert" size={20} />
          <div className="grow"><b>{t('web.conn.accessB')}</b></div>
          <Button size="sm" onClick={() => window.location.reload()}>{t('web.err.reload')}</Button>
        </div>
      </Band>
    );
  }
  if (!online) {
    return (
      <Band kind="offline">
        <div className="note glass wband" role="status">
          <Icon name="wifiOff" size={20} />
          <div className="grow"><b>{t('web.conn.offlineB')}</b></div>
        </div>
      </Band>
    );
  }
  if (unreachable) {
    return (
      <Band kind="unreachable">
        <div className="note glass wband" role="status">
          <Icon name="wifiOff" size={20} />
          <div className="grow"><b>{t('web.conn.unreachableB')}</b></div>
        </div>
      </Band>
    );
  }
  return null;
}
