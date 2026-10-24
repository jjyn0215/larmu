/**
 * What a ring screen asks (W9) — in any tab; the leader carries it out (W11: it holds the ledger and the action IDs), so a
 * press in another tab is the same press. `all` = “내 기기 모두” (SELF on the server, online only).
 */
export type RingCommand =
  | { kind: 'dismissHere'; occurrenceId: string; cycle: number }
  | { kind: 'snoozeHere'; occurrenceId: string; cycle: number }
  | { kind: 'ackMissed'; occurrenceId: string; cycle: number }
  | { kind: 'all'; type: 'DISMISS' | 'SNOOZE'; occurrenceId: string; cycle: number };

/** `gone`: that round changed meanwhile (another tab, the server); `noLeader`: no tab answered in time. */
export type CommandOutcome = { ok: true } | { ok: false; reason: 'gone' | 'offline' | 'failed' | 'noLeader'; code?: string };
