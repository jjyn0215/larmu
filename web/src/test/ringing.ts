// Test doubles for browser ringing (W7–W11): Notification, page audio, and a RingingEnv with one tab (or another tab leading).
import { vi } from 'vitest';
import type { RingingEnv } from '../ringing/env';
import type { NotificationLike } from '../ringing/output';
import type { RingerRegistrationResult } from '../ringing/registration';
import { memoryRoundStore, type RoundStore } from '../ringing/roundStore';
import type { EventsHandlers } from '../ringing/scheduler';
import type { AudioPort, SoundState } from '../ringing/sound';
import { createTimerCore } from '../ringing/timerCore';

/** Notification double: the permission and what the prompt answers; records whether it was asked inside the click. */
export function installNotification(initial: NotificationPermission, answer: () => NotificationPermission) {
  const N = { permission: initial, requestPermission: vi.fn(() => { const p = answer(); N.permission = p === 'default' ? N.permission : p; return Promise.resolve(p); }) };
  Object.defineProperty(globalThis, 'Notification', { value: N, configurable: true, writable: true });
  return N;
}

export function fakeAudio(): AudioPort & { plays: number; ringing: boolean; suspended: boolean } {
  let state: SoundState = 'locked';
  const listeners = new Set<() => void>();
  const port = {
    plays: 0,
    state: () => state,
    unlock: async () => { state = 'ok'; listeners.forEach((l) => l()); return state; },
    playTest: async () => { port.plays++; await port.unlock(); return true; },
    subscribe: (l: () => void) => { listeners.add(l); return () => { listeners.delete(l); }; },
    ringing: false,
    suspended: false,
    startRing: () => { port.ringing = true; },
    stopRing: () => { port.ringing = false; },
    suspend: () => { port.suspended = true; },
    resume: () => { port.suspended = false; },
  };
  return port;
}

export const ME = 'browser-now';
export function testEnv(o: { register?: () => RingerRegistrationResult; supported?: boolean; status?: () => { deviceId: string; enabled: boolean } | null;
  unregister?: () => { ok: true } | { ok: false; code: string };
  /** Another tab of this browser holds the ringer lock until `calls.grant()`. */
  lockElsewhere?: boolean;
  /** W9 sound and notifications (the browser keeps them off until W11 is approved). */
  output?: boolean;
  /** The account's round store (prefilled by a test); 'refused': IndexedDB cannot be opened here. */
  store?: RoundStore | 'refused';
  /** The first N opens fail with a passing error (a lost connection). */
  storeFails?: number } = {}) {
  const audio = fakeAudio();
  let waiting: (() => void) | null = null;
  const channels: { onmessage: ((event: MessageEvent) => void) | null; sent: unknown[] }[] = [];
  const stores: RoundStore[] = [];
  const notes: { title: string; tag?: string; body?: string; requireInteraction?: boolean; closed: boolean; click(): void }[] = [];
  /** Another tab took the lock (`calls.lockTaken()`): this tab's next requests wait. */
  let taken = false;
  const calls = { register: 0, unregister: 0, turnOff: [] as string[], timers: 0, events: [] as string[], handlers: [] as EventsHandlers[], status: 0,
    grant: () => { const go = waiting; waiting = null; go?.(); }, lockTaken: () => { taken = true; }, opens: 0 };
  const env: RingingEnv = {
    audio,
    registration: () => ({
      register: async () => { calls.register++; return o.register?.() ?? { ok: true, deviceId: ME }; },
      unregister: async () => { calls.unregister++; return o.unregister?.() ?? { ok: true }; },
      turnOff: async (id) => { calls.turnOff.push(id); return { ok: true }; },
      status: async () => { calls.status++; return o.status ? o.status() : { deviceId: ME, enabled: true }; },
    }),
    startTimer: (onMessage) => {
      calls.timers++;
      const core = createTimerCore({ now: () => Date.now(), setTimeout: (fn, ms) => setTimeout(fn, ms), clearTimeout: (h) => clearTimeout(h as ReturnType<typeof setTimeout>),
        setInterval: () => 0, post: onMessage });
      return { post: (m) => core.receive(m), terminate: () => {} };
    },
    openEvents: () => (cursor, handlers) => { calls.events.push(cursor); calls.handlers.push(handlers); return { close: () => {} }; },
    supported: () => o.supported ?? true,
    // One tab: the lock is granted at once (the W11 leadership itself is tested in leader.test.ts).
    locks: () => ({ request: (_name, _options, callback) => {
      if (!o.lockElsewhere && !taken) return callback({});
      return new Promise<void>((resolve) => { waiting = () => { void callback({}).then(resolve); }; });
    } }),
    channel: () => {
      const ch = { sent: [] as unknown[], postMessage(m: unknown) { ch.sent.push(m); }, onmessage: null as ((event: MessageEvent) => void) | null, close() {} };
      channels.push(ch);
      return ch;
    },
    openStore: async () => {
      calls.opens++;
      if (o.store === 'refused') throw new DOMException('refused', 'InvalidStateError');
      if (calls.opens <= (o.storeFails ?? 0)) throw new DOMException('Connection to Indexed Database server lost', 'UnknownError');
      const store = o.store ?? memoryRoundStore();
      stores.push(store);
      return store;
    },
    output: o.output ?? false,
    notify: (title, options) => {
      const clicks: (() => void)[] = [];
      const n = { title, tag: options.tag, body: options.body, requireInteraction: options.requireInteraction, closed: false, click: () => clicks.forEach((c) => c()) };
      notes.push(n);
      const like: NotificationLike = { close: () => { n.closed = true; }, addEventListener: (_type, listener) => { clicks.push(listener); } };
      return like;
    },
  };
  return { env, audio, calls, channels, notes, stores };
}

