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

/** Server rule for `displayName` (G3, S1-d3: no Cc/Cf/Zl/Zp or unpaired surrogates; 400 INVALID_DEVICE_NAME otherwise). */
export { validDeviceNameText as validDeviceName } from '../platform/names';
