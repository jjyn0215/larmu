import { useEffect, useRef } from 'react';
import type { ChannelLike } from '../ringing/leader';

/**
 * “An alarm changed” for the tabs of this browser (web-check bug 6). The server's events leave out the device that wrote
 * (`excludeDevice`), and every tab of a browser is the same web device, so without this a second tab kept showing the old time
 * until its own save met a 409. Sources:
 * - `here`: this tab wrote an alarm (made, edited, switched, deleted, joined, its sound or consent) — the other tabs hear `tab`;
 * - `tab`: another tab of this browser wrote one;
 * - `server`: the ringing leader's event stream said something changed elsewhere (the phone) — every tab hears it.
 * The pages read again on `tab` and `server` (they have their own answer on `here`); the ringing leader reads its plan again on
 * `here` and `tab` (on `server` it already does). Nothing about the alarm goes over the channel.
 */
export type ChangeSource = 'here' | 'tab' | 'server';
type Listener = (source: ChangeSource) => void;
const listeners = new Set<Listener>();
let channel: ChannelLike | null | undefined;

function open(): ChannelLike | null {
  if (channel !== undefined) return channel;
  channel = typeof BroadcastChannel === 'undefined' ? null : (new BroadcastChannel('larmu:alarms') as unknown as ChannelLike);
  if (channel) {
    channel.onmessage = (event: MessageEvent) => {
      const data = event.data as { type?: unknown; source?: unknown } | null;
      if (data?.type === 'alarmsChanged') tell(data.source === 'server' ? 'server' : 'tab');
    };
  }
  return channel;
}

function tell(source: ChangeSource): void {
  for (const l of [...listeners]) l(source);
}

/** This tab wrote the account's alarms. */
export function announceAlarmsChanged(): void {
  open()?.postMessage({ type: 'alarmsChanged' });
  tell('here');
}

/** The server said something changed (the ringing leader's event stream): every tab's pages read again. */
export function announceServerChange(): void {
  open()?.postMessage({ type: 'alarmsChanged', source: 'server' });
  tell('server');
}

export function subscribeAlarmsChanged(onChange: Listener): () => void {
  open();
  listeners.add(onChange);
  return () => { listeners.delete(onChange); };
}

/** Tests: forget the channel (a new one opens with the next subscriber). */
export function resetAlarmSync(): void {
  channel?.close();
  channel = undefined;
  listeners.clear();
}

/**
 * [reload] when another tab of this browser wrote an alarm or the server said something changed, and when this tab comes back
 * after [staleMs] hidden — a change made on the phone meanwhile shows without a reload.
 */
export function useAlarmsChangedElsewhere(reload: () => void, staleMs = 30_000): void {
  const reloadRef = useRef(reload);
  reloadRef.current = reload;
  useEffect(() => {
    const off = subscribeAlarmsChanged((source) => { if (source !== 'here') reloadRef.current(); });
    let hiddenAt: number | null = document.visibilityState === 'hidden' ? Date.now() : null;
    const onVisibility = () => {
      if (document.visibilityState === 'hidden') { hiddenAt = Date.now(); return; }
      const was = hiddenAt;
      hiddenAt = null;
      if (was !== null && Date.now() - was >= staleMs) reloadRef.current();
    };
    document.addEventListener('visibilitychange', onVisibility);
    return () => { off(); document.removeEventListener('visibilitychange', onVisibility); };
  }, [staleMs]);
}
