import { useSyncExternalStore } from 'react';

/*
 * Sound in this page (W7 ③): browsers start an AudioContext suspended until the page gets a user gesture, and forget it on
 * every reload — so the state is per page: `locked` until the first click or key press here (or the setup's test button),
 * then `ok`. The test sound is a short synthesized pattern. The ringing sound (W9) is a 2-second pattern rendered once into an
 * AudioBuffer and looped — made here, not a file, so there is nothing to fetch or allow in the CSP (W13). A page frozen by the
 * browser (Page Lifecycle `freeze`) suspends it; it continues after `resume` only if this tab still leads (W11).
 */
export type SoundState = 'locked' | 'ok' | 'unsupported';

export interface AudioPort {
  state(): SoundState;
  /** Inside a user gesture: resume the page's audio. */
  unlock(): Promise<SoundState>;
  /** Unlock and play the 2-second test pattern; false when nothing could be played. */
  playTest(): Promise<boolean>;
  /** The ringing sound, looped until [stopRing]; silent while the page's audio is locked (it starts once unlocked). */
  startRing(): void;
  stopRing(): void;
  /** Page frozen / woken (W11 fencing decides whether to resume). */
  suspend(): void;
  resume(): void;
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
  /** [resume] or the unlock timeout, whichever comes first. */
  const settled = (resume: Promise<void>) => {
    let timer: ReturnType<typeof setTimeout> | undefined;
    return Promise.race([resume, new Promise<void>((resolve) => { timer = setTimeout(resolve, UNLOCK_TIMEOUT_MS); })]).finally(() => clearTimeout(timer));
  };
  const unlock = async (): Promise<SoundState> => {
    if (!Context) return 'unsupported';
    try {
      ctx ??= new Context();
      if (ctx.state !== 'running') await settled(ctx.resume());
      set(ctx.state === 'running' ? 'ok' : 'locked');
    } catch {
      set('locked');
    }
    return state;
  };
  let ringing = false;
  let source: AudioBufferSourceNode | null = null;
  let tone: AudioBuffer | null = null;
  const play = () => {
    if (!ringing || source || !ctx || ctx.state !== 'running') return;
    tone ??= ringTone(ctx);
    source = ctx.createBufferSource();
    source.buffer = tone;
    source.loop = true;
    source.connect(ctx.destination);
    source.start();
  };
  const silence = () => {
    try { source?.stop(); } catch { /* not started */ }
    source?.disconnect();
    source = null;
  };
  /**
   * Wakes the context suspended by a freeze (review S1), then plays if ringing. One that will not wake, or does not answer within
   * the unlock timeout (recheck L-α), counts as locked again: the band and the ring screen offer to turn the sound on.
   */
  const wake = (woken: AudioContext) => {
    void settled(woken.resume()).then(() => (woken.state === 'running' ? play() : set('locked')), () => set('locked'));
  };
  listeners.add(() => { if (state === 'ok') play(); }); // unlocked while ringing: the sound starts
  return {
    state: () => state,
    unlock,
    async playTest() {
      if ((await unlock()) !== 'ok' || !ctx) return false;
      const start = ctx.currentTime + 0.05;
      for (let i = 0; i < 4; i++) beep(ctx, start + i * 0.5, 0.3, i % 2 ? 660 : 880);
      return true;
    },
    startRing() {
      ringing = true;
      // Suspended since a freeze while this tab did not lead (review S1): wake it before playing.
      if (ctx && state === 'ok' && ctx.state === 'suspended') { wake(ctx); return; }
      play();
    },
    stopRing() { ringing = false; silence(); },
    suspend() { void ctx?.suspend().catch(() => {}); },
    resume() { if (ctx && state === 'ok') wake(ctx); },
    subscribe(listener) { listeners.add(listener); return () => { listeners.delete(listener); }; },
  };
}

/** Two short tones twice, then a pause: 2 s, looped (the shape of the test pattern, louder edges softened). */
function ringTone(ctx: AudioContext): AudioBuffer {
  const rate = ctx.sampleRate;
  const buffer = ctx.createBuffer(1, Math.round(rate * 2), rate);
  const data = buffer.getChannelData(0);
  const tones: [number, number][] = [[0, 880], [0.4, 660], [0.8, 880], [1.2, 660]];
  for (const [start, hz] of tones) {
    const from = Math.round(start * rate);
    const length = Math.round(0.3 * rate);
    const fade = Math.round(0.02 * rate);
    for (let i = 0; i < length; i++) {
      const edge = Math.min(1, i / fade, (length - i) / fade);
      data[from + i] = 0.35 * edge * Math.sin((2 * Math.PI * hz * i) / rate);
    }
  }
  return buffer;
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
