import { newIdempotencyKey, type ApiClient, type Device } from '../api';

/*
 * “이 브라우저에서 울리기” is a server registration since S1-d (14.2, plan limit: one ringing browser on the free plan):
 * `PUT /devices/{thisBrowser}/ringer`. The browser keeps its own setting as the intent (`ring.on`) and follows the server:
 * turned off elsewhere (another browser, the app) → off here too. The per-alarm “off” list stays browser-local.
 */
export type RingerRegistrationResult =
  | { ok: true; deviceId: string }
  /** [limit]: the plan's number of ringing browsers (`webRingerLimit`), when the device list said it. */
  | { ok: false; reason: 'limit'; code: string; activeRingers: Device[]; limit?: number }
  | { ok: false; reason: 'failed'; code: string };
/** This browser's row now and whether the server has it ringing. */
export type RingerStatus = { deviceId: string; enabled: boolean };
export type RingerWrite = { ok: true } | { ok: false; code: string };

export interface RingerRegistration {
  /** Ring in this browser; refused at the plan limit with the browsers ringing now. */
  register(): Promise<RingerRegistrationResult>;
  /** Stop ringing in this browser (the caller already stopped locally; a failure is reported for a retry). */
  unregister(): Promise<RingerWrite>;
  /** Stop another browser of mine (the limit step, the devices page). */
  turnOff(deviceId: string): Promise<RingerWrite>;
  /** This browser's row (the session's, new at every web sign-in) and its registration; null when it cannot be read now. */
  status(): Promise<RingerStatus | null>;
}

export function serverRingerRegistration(api: ApiClient): RingerRegistration {
  let limit: number | undefined;
  /** This browser's device row: the `current` WEB row of GET /devices (the session's device; a new one after signing in again). */
  const thisBrowser = async (): Promise<Device | null> => {
    const r = await api.devices();
    if (!r.ok) return null;
    limit = r.value.webRingerLimit ?? undefined;
    return r.value.devices.find((d) => d.platform === 'WEB' && d.current) ?? null;
  };
  const put = async (deviceId: string, on: boolean): Promise<RingerWrite> => {
    const r = await api.setRinger(deviceId, on, newIdempotencyKey());
    return r.ok ? { ok: true } : { ok: false, code: r.code };
  };
  return {
    async register() {
      const id = (await thisBrowser())?.deviceId;
      if (!id) return { ok: false, reason: 'failed', code: 'NO_DEVICE' };
      const r = await api.setRinger(id, true, newIdempotencyKey());
      if (r.ok) return { ok: true, deviceId: id };
      if (r.code === 'RINGER_LIMIT_EXCEEDED') return { ok: false, reason: 'limit', code: r.code, activeRingers: r.error?.activeRingers ?? [], limit };
      return { ok: false, reason: 'failed', code: r.code };
    },
    async unregister() {
      const id = (await thisBrowser())?.deviceId;
      return id ? put(id, false) : { ok: false, code: 'NO_DEVICE' };
    },
    turnOff: (deviceId) => put(deviceId, false),
    async status() {
      const row = await thisBrowser();
      return row ? { deviceId: row.deviceId, enabled: row.ringerEnabled === true } : null;
    },
  };
}
