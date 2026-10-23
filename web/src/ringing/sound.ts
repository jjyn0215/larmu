import { useSyncExternalStore } from 'react';

/*
 * Sound in this page (W7 ③): browsers start an AudioContext suspended until the page gets a user gesture, and forget it on
 * every reload — so the state is per page: `locked` until the first click or key press here (or the setup's test button),
 * then `ok`. The test sound is a short synthesized pattern; the ringing sound itself (a self-hosted file, W13 CSP) is W9.
 */
export type SoundState = 'locked' | 'ok' | 'unsupported';

export interface AudioPort {
  state(): SoundState;
  /** Inside a user gesture: resume the page's audio. */
  unlock(): Promise<SoundState>;
  /** Unlock and play the 2-second test pattern; false when nothing could be played. */
  playTest(): Promise<boolean>;
  subscribe(listener: () => void): () => void;
}

type Ctor = typeof AudioContext;

/** A resume that does not settle (no user gesture, some headless or audio-less setups) counts as still locked. */
export const UNLOCK_TIMEOUT_MS = 2_000;

export function webAudio(Context: Ctor | undefined = typeof AudioContext === 'undefined' ? undefined : AudioContext): AudioPort {
  let ctx: AudioContext | null = null;
  let state: SoundState = Context ? 'locked' : 'unsupported';
  const listeners = new Set<() => void>();
  const set = (s: SoundState) => { if (s !== state) { state = s; listeners.forEach((l) => l()); } };
  const unlock = async (): Promise<SoundState> => {
    if (!Context) return 'unsupported';
    try {
      ctx ??= new Context();
      if (ctx.state !== 'running') {
        let timer: ReturnType<typeof setTimeout> | undefined;
        await Promise.race([ctx.resume(), new Promise((resolve) => { timer = setTimeout(resolve, UNLOCK_TIMEOUT_MS); })]);
        clearTimeout(timer);
      }
      set(ctx.state === 'running' ? 'ok' : 'locked');
    } catch {
      set('locked');
    }
    return state;
  };
  return {
    state: () => state,
    unlock,
    async playTest() {
      if ((await unlock()) !== 'ok' || !ctx) return false;
      const start = ctx.currentTime + 0.05;
      for (let i = 0; i < 4; i++) beep(ctx, start + i * 0.5, 0.3, i % 2 ? 660 : 880);
      return true;
    },
    subscribe(listener) { listeners.add(listener); return () => { listeners.delete(listener); }; },
  };
}

function beep(ctx: AudioContext, at: number, seconds: number, hz: number) {
  const osc = ctx.createOscillator();
  const gain = ctx.createGain();
  osc.type = 'sine';
  osc.frequency.value = hz;
  gain.gain.setValueAtTime(0.0001, at);
  gain.gain.exponentialRampToValueAtTime(0.35, at + 0.02);
  gain.gain.exponentialRampToValueAtTime(0.0001, at + seconds);
  osc.connect(gain).connect(ctx.destination);
  osc.start(at);
  osc.stop(at + seconds + 0.05);
}

export function useSoundState(audio: AudioPort): SoundState {
  return useSyncExternalStore(audio.subscribe, audio.state, () => 'locked');
}
