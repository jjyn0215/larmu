import { useCallback, useRef, useState } from 'react';
import { newIdempotencyKey, type Alarm, type ApiClient, type Participation, type ParticipationUpdate } from '../api';
import { useT } from '../i18n/I18nProvider';
import { useToast } from '../layout/Toaster';
import { isOnline } from '../platform/online';

/**
 * W4 participation and remote consent from the web (D6, D9, PRD 3.1). The web joins or leaves a group alarm and can only
 * turn remote consent OFF; turning it on (and widening a scope) happens in the app after the risk explanation. Every write
 * is online-only and the shown state is the server's answer (no optimistic switch).
 */

/** What the server keeps for an alarm I never touched: not joined, SELF scopes, no consent, 5-minute snooze, revision 0. */
export function participationOf(alarm: Alarm): Participation {
  return alarm.participation ?? {
    alarmId: alarm.definition.alarmId, userId: '', optedIn: false, revision: '0', snoozeMinutes: 5, dismissScope: 'SELF_DEVICES', snoozeScope: 'SELF_DEVICES',
    allowRemoteDismiss: false, allowRemoteSnooze: false, dismissConsentEpoch: '0', snoozeConsentEpoch: '0',
  };
}

export const joined = (alarm: Alarm) => alarm.definition.scope === 'PERSONAL' || participationOf(alarm).optedIn;
export const hasRemoteConsent = (p: Participation) => p.allowRemoteDismiss || p.allowRemoteSnooze;

/**
 * The PUT body for joining or leaving. Leaving echoes the rest (the server ends both consents anyway). Joining again starts
 * from no consent and SELF scopes — the server treats a left row as consent off, so echoing an older grant would be refused
 * as a web grant (403 WEB_GRANT_NOT_SUPPORTED).
 */
export function joinBody(alarm: Alarm, on: boolean): ParticipationUpdate {
  const p = participationOf(alarm);
  const fresh = on && !p.optedIn;
  return {
    optedIn: on, snoozeMinutes: p.snoozeMinutes,
    dismissScope: fresh ? 'SELF_DEVICES' : p.dismissScope, snoozeScope: fresh ? 'SELF_DEVICES' : p.snoozeScope,
    allowRemoteDismiss: fresh ? false : p.allowRemoteDismiss, allowRemoteSnooze: fresh ? false : p.allowRemoteSnooze,
    baseRevision: p.revision,
  };
}

/** The PUT body for a new sound (sound-plan): the rest as the server has it, CAS on its revision. */
export function soundBody(alarm: Alarm, sound: string): ParticipationUpdate {
  const p = participationOf(alarm);
  return {
    optedIn: alarm.definition.scope === 'PERSONAL' ? true : p.optedIn, snoozeMinutes: p.snoozeMinutes, dismissScope: p.dismissScope, snoozeScope: p.snoozeScope,
    allowRemoteDismiss: p.allowRemoteDismiss, allowRemoteSnooze: p.allowRemoteSnooze, baseRevision: p.revision, sound,
  };
}

const withParticipation = (alarm: Alarm, participation: Participation): Alarm => ({ ...alarm, participation });

export interface ParticipationActions {
  /** Join or leave; resolves with the alarm as the server now has it (also after a 409), or null when nothing changed. */
  setJoined(alarm: Alarm, on: boolean): Promise<Alarm | null>;
  /** Turn one remote consent off (`consents/revoke`, fail-safe, no revision). */
  revoke(alarm: Alarm, type: 'DISMISS' | 'SNOOZE'): Promise<Alarm | null>;
  /** Choose the sound I ring it with (sound-plan); resolves with the alarm as the server now has it, or null. */
  setSound(alarm: Alarm, sound: string): Promise<Alarm | null>;
  /** Alarm IDs with a write in flight (their switches wait). */
  busy: ReadonlySet<string>;
}

export function useParticipationActions(api: ApiClient): ParticipationActions {
  const t = useT();
  const toast = useToast();
  const [busy, setBusy] = useState<ReadonlySet<string>>(new Set());
  const keys = useRef(new Map<string, string>());
  /** One key per logical write (same body again after no answer reuses it). */
  const keyFor = (signature: string) => {
    let key = keys.current.get(signature);
    if (!key) { key = newIdempotencyKey(); keys.current.set(signature, key); }
    return key;
  };
  const mark = (id: string, on: boolean) => setBusy((s) => { const n = new Set(s); if (on) n.add(id); else n.delete(id); return n; });

  const setJoined = useCallback(async (alarm: Alarm, on: boolean): Promise<Alarm | null> => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return null; }
    const id = alarm.definition.alarmId;
    const before = participationOf(alarm);
    const body = joinBody(alarm, on);
    mark(id, true);
    try {
      const result = await api.setParticipation(id, body, keyFor(JSON.stringify(['part', id, body])));
      if (result.ok) {
        toast.show(t(on ? 'web.join.on' : hasRemoteConsent(before) ? 'web.join.offRevoked' : 'web.join.off'));
        return withParticipation(alarm, result.value);
      }
      if (result.status === 409 && result.error?.participation) {
        // D6: changed elsewhere first — show the server's state, nothing is retried on the user's behalf.
        toast.show(t('web.partConflict'));
        return withParticipation(alarm, result.error.participation);
      }
      if (result.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: result.code }));
      return null;
    } finally {
      mark(id, false);
    }
  }, [api, t, toast]);

  const revoke = useCallback(async (alarm: Alarm, type: 'DISMISS' | 'SNOOZE'): Promise<Alarm | null> => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return null; }
    const id = alarm.definition.alarmId;
    mark(id, true);
    try {
      const result = await api.revokeConsent(id, { type }, keyFor(JSON.stringify(['revoke', id, type, participationOf(alarm).revision])));
      if (result.ok) {
        toast.show(t('web.revokeDone', { what: t(type === 'DISMISS' ? 'act.dismiss' : 'act.snooze') }));
        return withParticipation(alarm, result.value);
      }
      if (result.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: result.code }));
      return null;
    } finally {
      mark(id, false);
    }
  }, [api, t, toast]);

  const setSound = useCallback(async (alarm: Alarm, sound: string): Promise<Alarm | null> => {
    if (!isOnline()) { toast.show(t('web.offlineWrite')); return null; }
    const id = alarm.definition.alarmId;
    const body = soundBody(alarm, sound);
    mark(id, true);
    try {
      const result = await api.setParticipation(id, body, keyFor(JSON.stringify(['sound', id, body])));
      if (result.ok) return withParticipation(alarm, result.value);
      if (result.status === 409 && result.error?.participation) {
        toast.show(t('web.partConflict'));
        return withParticipation(alarm, result.error.participation);
      }
      if (result.kind !== 'REAUTH') toast.show(t('web.saveFailed', { code: result.code }));
      return null;
    } finally {
      mark(id, false);
    }
  }, [api, t, toast]);

  return { setJoined, revoke, setSound, busy };
}
