import type { StringKey } from '../i18n/strings';
import { BUNDLED_SOUNDS, SYSTEM_DEFAULT } from '../ringing/sound';

/** The strings key of a sound id (ui-contract `tone.*`): `larmu_wind_chimes` → `tone.wind-chimes`; an id this page does not know: `tone.newer`. */
export function soundKey(id: string): StringKey {
  if (id === SYSTEM_DEFAULT) return 'tone.system';
  return BUNDLED_SOUNDS.includes(id) ? `tone.${id.replace(/^larmu_/, '').replace(/_/g, '-')}` as StringKey : 'tone.newer';
}
