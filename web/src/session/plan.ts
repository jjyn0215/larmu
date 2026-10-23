/**
 * The free plan's limits (PRD revision 8, S1-d): what a new account starts with and what is said before anyone has signed in
 * (the sign-in page's web sign-in note, the sign-up step's plan line). Signed in, the server's numbers (GET /devices) are
 * used instead. The API names no plan; the free plan is the only one now.
 */
export const FREE_PLAN = { alarmDevices: 3, webRingers: 1, webSessions: 1 } as const;

/** Whether limits from the server are the free plan's (the “무료 플랜” line is shown only then). */
export function isFreePlan(limits: { alarmDevices: number; webRingers: number; webSessions: number }): boolean {
  return limits.alarmDevices === FREE_PLAN.alarmDevices && limits.webRingers === FREE_PLAN.webRingers && limits.webSessions === FREE_PLAN.webSessions;
}
