/*
 * Ringer registration port (user direction 2026-10-23): how many browsers of an account may ring will be a plan limit kept by
 * the server (S1-d: `PUT /devices/{webDeviceId}/ringer`, 422 `RINGER_LIMIT_EXCEEDED`). The onboarding asks this port as its
 * last step before turning ringing on, and tells it when ringing is turned off. Until S1-d is merged the port always allows;
 * the “limit reached” screen already exists (no number in its wording — the limit comes from the plan).
 */
export type RingerRegistrationResult =
  | { ok: true }
  | { ok: false; reason: 'limit'; code: string }
  | { ok: false; reason: 'failed'; code: string };

export interface RingerRegistration {
  register(): Promise<RingerRegistrationResult>;
  unregister(): Promise<void>;
}

export const alwaysAllow: RingerRegistration = {
  register: async () => ({ ok: true }),
  unregister: async () => {},
};
