import type { RingingRound, RingView } from './ledger';
import type { AudioPort } from './sound';

/**
 * What the leader tab does besides the ring screen (W9, web-ringing-plan 2.4): the ringing sound while anything rings, and one
 * system notification per round — `requireInteraction`, `tag` = occurrence#cycle (one per round across tabs and reloads), the
 * time and the alarm's name as the title and no other detail (no group or member), a click brings this tab forward. Only the
 * leader calls it; the other tabs show the screen only. The page plays the sound itself, so notifications are `silent`. W10: one
 * notification per missed alarm, without sound. [enabled] false (W9 until W11 is approved): nothing at all.
 */
export interface NotificationLike { close(): void; addEventListener(type: 'click', listener: () => void): void }
export type Notify = (title: string, options: NotificationOptions & { requireInteraction?: boolean }) => NotificationLike;

export interface RingOutput {
  show(view: RingView): void;
  stop(): void;
  /** Page Lifecycle `freeze`: silence at once (a frozen leader may already have been replaced). */
  freeze(): void;
  /** Woken and still the leader. */
  thaw(): void;
}

export const browserNotify: Notify = (title, options) => new Notification(title, options);

export function ringOutput(deps: { enabled: boolean; audio: AudioPort; notify: Notify | null; title(round: { item: RingingRound['item'] }): string;
  body(round: { item: RingingRound['item'] }): string; missedBody(round: { item: RingingRound['item'] }): string; focus(): void;
  /** A missed alarm's notification was shown (W10 review L5: the ledger keeps it, so it is not shown again). */
  onMissedNotified?(occurrenceId: string): void }): RingOutput {
  const shown = new Map<string, NotificationLike>();
  let ringing = false;
  const close = (keep: Set<string>) => {
    for (const [tag, n] of shown) if (!keep.has(tag)) { n.close(); shown.delete(tag); }
  };
  return {
    show(view) {
      if (!deps.enabled) return;
      const tags = new Set([...view.ringing.map((r) => `${r.occurrenceId}#${r.cycle}`), ...view.missed.map((m) => `${m.occurrenceId}#missed`)]);
      // sound-plan 7: the first ringing alarm's sound (several at once share one sound, not swapped while they ring).
      if (view.ringing.length && !ringing) deps.audio.startRing(view.ringing[0].item.sound);
      if (!view.ringing.length && ringing) deps.audio.stopRing();
      ringing = view.ringing.length > 0;
      close(tags);
      if (!deps.notify) return;
      const notify = (tag: string, title: string, options: NotificationOptions & { requireInteraction?: boolean }): boolean => {
        if (shown.has(tag)) return false;
        try {
          const n = deps.notify!(title, { tag, silent: true, ...options });
          n.addEventListener('click', () => { deps.focus(); n.close(); });
          shown.set(tag, n);
          return true;
        } catch {
          // Notifications refused or unavailable now: the ring screen and the sound still work.
          return false;
        }
      };
      for (const round of view.ringing) notify(`${round.occurrenceId}#${round.cycle}`, deps.title(round), { body: deps.body(round), requireInteraction: true });
      // W10: a missed alarm gets one notification without sound (the band says the rest) — once, ever (L5).
      for (const m of view.missed) {
        if (!m.notified && notify(`${m.occurrenceId}#missed`, deps.title(m), { body: deps.missedBody(m) })) deps.onMissedNotified?.(m.occurrenceId);
      }
    },
    stop() {
      if (ringing) deps.audio.stopRing();
      ringing = false;
      close(new Set());
    },
    freeze() { if (deps.enabled) deps.audio.suspend(); },
    thaw() { if (deps.enabled) deps.audio.resume(); },
  };
}
