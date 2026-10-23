import type { Device } from '../api';
import type { Translate } from '../i18n/I18nProvider';

type Named = Pick<Device, 'platform' | 'displayName'>;

/** A device's name (G3 `displayName`, set in the app or here), else what it is: “Android 기기”, “웹 브라우저”. */
export function deviceName(d: Named, t: Translate): string {
  if (d.displayName) return d.displayName;
  switch (d.platform) {
    case 'WEB': return t('dev.webName');
    case 'IOS': return t('web.dev.name.ios');
    case 'DESKTOP': return t('web.dev.name.desktop');
    default: return t('web.dev.name.android');
  }
}

/** Server rule for `displayName` (S1-b G3): trimmed, 1–40 code points, no control characters (else 400 INVALID_DEVICE_NAME). */
export function validDeviceName(name: string): string | null {
  const trimmed = name.trim();
  const length = Array.from(trimmed).length;
  return length >= 1 && length <= 40 && !/[\u0000-\u001f\u007f-\u009f]/.test(trimmed) ? trimmed : null;
}
