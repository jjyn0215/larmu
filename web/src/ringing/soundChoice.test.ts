import { describe, expect, it } from 'vitest';
import manifest from '../../../ui-contract/sound/manifest.json';
import type { Alarm } from '../api';
import { soundBody } from '../participation/participation';
import { soundKey } from '../schedules/SchedulePeek';
import strings from '../../../ui-contract/i18n/strings.json';
import { BUNDLED_SOUNDS, resolveSound, SOUND_DEFAULT, SOUND_FALLBACK, soundUrl, SYSTEM_DEFAULT } from './sound';

/** sound-plan 7: the browser's sounds are the bundled ones (ui-contract/sound), the phone's own sound plays the fallback here. */
describe('alarm sounds in the browser', () => {
  it('the list, the default and the fallback come from the manifest', () => {
    expect(BUNDLED_SOUNDS).toEqual(manifest.sounds.map((s) => s.id));
    expect(SOUND_DEFAULT).toBe('larmu_wind_chimes');
    expect(SOUND_FALLBACK).toBe(SOUND_DEFAULT);
  });

  it('what rings: a bundled sound as it is; the phone’s own, an unknown or no id: the fallback', () => {
    expect(resolveSound('larmu_blackbird')).toBe('larmu_blackbird');
    expect(resolveSound(SYSTEM_DEFAULT)).toBe(SOUND_FALLBACK);
    expect(resolveSound('larmu_rain_2027')).toBe(SOUND_FALLBACK);
    expect(resolveSound(null)).toBe(SOUND_FALLBACK);
    for (const id of BUNDLED_SOUNDS) {
      expect(soundUrl(id, false)).toContain(`${id}.wav`);
      expect(soundUrl(id, true)).toContain(`${id}.ogg`);
    }
  });

  it('every sound has its name in both languages', () => {
    const table = strings as Record<string, { ko: string; en: string }>;
    for (const id of [SYSTEM_DEFAULT, ...BUNDLED_SOUNDS, 'larmu_rain_2027']) {
      const entry = table[soundKey(id)];
      expect(entry?.ko && entry.en, soundKey(id)).toBeTruthy();
    }
  });

  it('a sound write keeps the rest of the participation, on its revision', () => {
    const alarm = { definition: { alarmId: 'a1', scope: 'GROUP' }, participation: { alarmId: 'a1', userId: 'u', optedIn: true, revision: '7', snoozeMinutes: 10,
      dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES', allowRemoteDismiss: true, allowRemoteSnooze: false, dismissConsentEpoch: '1', snoozeConsentEpoch: '0' } } as unknown as Alarm;
    expect(soundBody(alarm, 'larmu_steel_drum')).toEqual({ optedIn: true, snoozeMinutes: 10, dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES',
      allowRemoteDismiss: true, allowRemoteSnooze: false, baseRevision: '7', sound: 'larmu_steel_drum' });
  });
});
