import { useContext } from 'react';
import type { ApiClient } from '../api';
import type { ChannelLike, LockManagerLike } from './leader';
import { serverRingerRegistration, type RingerRegistration } from './registration';
import { browserNotify, type Notify } from './output';
import { openRoundStore, type RoundStore } from './roundStore';
import { webAudio, type AudioPort } from './sound';
import type { TimerHandle, EventsHandle, EventsHandlers } from './scheduler';
import type { TimerOut } from './timerCore';
import { RingingEnvContext } from './envContext';

export { RingingEnvContext };

/*
 * What browser ringing needs from the platform, in one place so tests (and the development mock) can pass their own:
 * the ringer registration (S1-d `PUT /devices/{id}/ringer`), page audio, the Worker timer and the SSE stream.
 */
export interface RingingEnv {
  /** The ringer registration for this session's API (S1-d `PUT /devices/{id}/ringer`). */
  registration(api: ApiClient): RingerRegistration;
  audio: AudioPort;
  startTimer(onMessage: (message: TimerOut) => void): TimerHandle;
  openEvents(baseUrl: string): (cursor: string, handlers: EventsHandlers) => EventsHandle;
  /** W11: the browser's Web Locks, its BroadcastChannel and the account's round store (IndexedDB). */
  locks(): LockManagerLike;
  channel(name: string): ChannelLike;
  openStore(userId: string): Promise<RoundStore>;
  /** Notifications, a background-capable Worker, SSE, Web Locks, BroadcastChannel and IndexedDB are all needed (2.4: no fallback). */
  supported(): boolean;
  /** W11: no beat for this long → another tab takes over (default 90 s; the browser tests shorten it). */
  leaderStaleMs?: number;
  /** W9: the leader plays the ringing sound and shows system notifications ([RING_SOUND_AND_NOTIFICATIONS] in the browser). */
  output: boolean;
  /** System notifications (null: none here). */
  notify: Notify | null;
}

/**
 * W9's sound and notifications stay off until W11 (one ringing tab, fencing) is approved (orchestrator 2026-10-24): until then
 * the ring screen, the bands and every command work, but the browser makes no sound and shows no notification.
 */
export const RING_SOUND_AND_NOTIFICATIONS = false;

export function workerTimer(onMessage: (message: TimerOut) => void): TimerHandle {
  const worker = new Worker(new URL('./ringTimer.worker.ts', import.meta.url), { type: 'module' });
  worker.onmessage = (event: MessageEvent<TimerOut>) => onMessage(event.data);
  return { post: (message) => worker.postMessage(message), terminate: () => worker.terminate() };
}

/**
 * `GET /events` as an EventSource (same-origin cookie session). The browser reconnects by itself with `Last-Event-ID` after a
 * dropped connection; an answer that is not a stream (401, 410 FULL_SYNC_REQUIRED, 429) closes it for good → `onClosed`.
 */
export const eventSource = (baseUrl: string) => (cursor: string, handlers: EventsHandlers): EventsHandle => {
  const source = new EventSource(`${baseUrl}/events?cursor=${encodeURIComponent(cursor)}`);
  source.addEventListener('envelope', () => handlers.onEnvelope());
  // G10 `event: user {"kind":"DEVICES"}`: the device list changed (e.g. this browser's ringing turned off elsewhere) — read again.
  source.addEventListener('user', () => handlers.onEnvelope());
  source.addEventListener('session-revoked', (event) => {
    source.close();
    let reason: string | undefined;
    try { reason = (JSON.parse((event as MessageEvent<string>).data) as { reason?: string }).reason; } catch { reason = undefined; }
    handlers.onRevoked(reason);
  });
  source.onerror = () => { if (source.readyState === EventSource.CLOSED) handlers.onClosed(); };
  return { close: () => source.close() };
};

export function browserSupportsRinging(): boolean {
  return typeof Notification !== 'undefined' && typeof Worker !== 'undefined' && typeof EventSource !== 'undefined'
    && typeof navigator !== 'undefined' && 'locks' in navigator && typeof BroadcastChannel !== 'undefined' && typeof indexedDB !== 'undefined';
}

/**
 * The account's IndexedDB round store. Where it cannot be opened (some private windows) the promise rejects and ringing is not
 * supported here: an in-memory store would not be shared by the tabs nor survive a reload (review L1).
 */
export function browserStore(userId: string): Promise<RoundStore> {
  return openRoundStore(userId);
}
export const browserLocks = () => navigator.locks as unknown as LockManagerLike;
export const browserChannel = (name: string): ChannelLike => new BroadcastChannel(name);

let defaultEnv: RingingEnv | null = null;
export function browserRingingEnv(): RingingEnv {
  defaultEnv ??= {
    registration: serverRingerRegistration, audio: webAudio(), startTimer: workerTimer, openEvents: eventSource, supported: browserSupportsRinging,
    locks: browserLocks, channel: browserChannel, openStore: browserStore, output: RING_SOUND_AND_NOTIFICATIONS,
    notify: typeof Notification === 'undefined' ? null : browserNotify,
  };
  return defaultEnv;
}

export function useRingingEnv(): RingingEnv {
  return useContext(RingingEnvContext) ?? browserRingingEnv();
}
