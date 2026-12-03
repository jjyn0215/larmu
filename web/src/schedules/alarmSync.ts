import { useEffect, useRef } from 'react';
import type { ChannelLike } from '../ringing/leader';

/**
 * “An alarm changed” between the tabs of this browser (web-check bug 6): a tab that wrote an alarm (made, edited, switched,
 * deleted, joined, its sound or consent) tells the others, which read their lists and plans again. The server's own events
 * leave out the device that wrote (`excludeDevice`), and every tab of a browser is the same web device, so without this a
 * second tab kept showing the old time until its own save met a 409. This tab's listeners are told too, with `here` (the
 * ringing scheduler reads its plan again; the page that wrote has its answer already). Only the account's ID goes over the
 * channel, nothing about the alarm.
 */
type Listener = (here: boolean) => void;
const listeners = new Set<Listener>();
let channel: ChannelLike | null | undefined;

function open(): ChannelLike | null {
  if (channel !== undefined) return channel;
  channel = typeof BroadcastChannel === 'undefined' ? null : (new BroadcastChannel('larmu:alarms') as unknown as ChannelLike);
  if (channel) {
    channel.onmessage = (event: MessageEvent) => {
      const data = event.data as { type?: unknown } | null;
      if (data?.type === 'alarmsChanged') for (const l of [...listeners]) l(false);
    };
  }
  return channel;
}

/** This tab wrote the account's alarms: the other tabs read again, and this tab's listeners hear it with `here`. */
export function announceAlarmsChanged(): void {
  open()?.postMessage({ type: 'alarmsChanged' });
  for (const l of [...listeners]) l(true);
}

/** [onChange] whenever a tab of this browser wrote an alarm (`here`: this one). */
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
 * [reload] when another tab of this browser wrote an alarm, and when this tab comes back after [staleMs] hidden — a change
 * made on the phone meanwhile shows without a reload.
 */
export function useAlarmsChangedElsewhere(reload: () => void, staleMs = 30_000): void {
  const reloadRef = useRef(reload);
  reloadRef.current = reload;
  useEffect(() => {
    const off = subscribeAlarmsChanged((here) => { if (!here) reloadRef.current(); });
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
