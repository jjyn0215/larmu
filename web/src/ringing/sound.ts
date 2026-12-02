import { useSyncExternalStore } from 'react';
import manifest from '../../../ui-contract/sound/manifest.json';

/*
 * Sound in this page (W7 ③): browsers start an AudioContext suspended until the page gets a user gesture, and forget it on
 * every reload — so the state is per page: `locked` until the first click or key press here (or the setup's test button),
 * then `ok`. The ringing sound (sound-plan 7) is the alarm's own: one of the bundled CC0 recordings (ui-contract/sound, same
 * origin, so nothing to allow in the CSP), fetched and decoded once, looped gaplessly, getting louder over its ramp. Until it is
 * decoded (or when it cannot be) the 2-second synthesized pattern rings instead, so a ring is never silent for a download. A page
 * frozen by the browser (Page Lifecycle `freeze`) suspends it; it continues after `resume` only if this tab still leads (W11).
 */
export type SoundState = 'locked' | 'ok' | 'unsupported';

export interface AudioPort {
  state(): SoundState;
  /** Inside a user gesture: resume the page's audio. */
  unlock(): Promise<SoundState>;
  /** Unlock and play the 2-second test pattern; false when nothing could be played. */
  playTest(): Promise<boolean>;
  /** The ringing sound ([sound]: an AlarmSound id, the default when absent), looped until [stopRing]; silent while locked. */
  startRing(sound?: string | null): void;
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
  let wanted: string = SOUND_DEFAULT;
  let source: AudioBufferSourceNode | null = null;
  let gain: GainNode | null = null;
  let playing: string | null = null; // the sound id playing, or 'beep' for the stand-in
  let rampFrom = 0; // context time the ring's sound started (the ramp runs from there, across the stand-in and the file)
  let tone: AudioBuffer | null = null;
  const files = new Map<string, Promise<AudioBuffer | null>>();
  /**
   * The decoded file of [id] (fetched once per page); null when it cannot be had (offline, decode error). A failure is not kept:
   * the next ring asks again (the stand-in rings meanwhile).
   */
  const fileOf = (c: AudioContext, id: string) => {
    let p = files.get(id);
    if (!p) {
      const loading: Promise<AudioBuffer | null> = fetch(soundUrl(id)).then((r) => (r.ok ? r.arrayBuffer() : Promise.reject(new Error(String(r.status)))))
        .then((bytes) => c.decodeAudioData(bytes)).catch(() => {
          if (files.get(id) === loading) files.delete(id);
          return null;
        });
      p = loading;
      files.set(id, p);
    }
    return p;
  };
  const silence = () => {
    try { source?.stop(); } catch { /* not started */ }
    source?.disconnect();
    try { gain?.disconnect(); } catch { /* already gone */ }
    source = null;
    gain = null;
    playing = null;
  };
  /** Loops [buffer] (the file of [id], or the stand-in) on the wanted sound's ramp, from where it is since [rampFrom]. */
  const loop = (c: AudioContext, buffer: AudioBuffer, id: string) => {
    silence();
    source = c.createBufferSource();
    source.buffer = buffer;
    source.loop = true;
    gain = c.createGain();
    const ramp = rampOf(wanted);
    const left = rampFrom + ramp.seconds - c.currentTime;
    if (ramp.seconds > 0 && left > 0) {
      gain.gain.setValueAtTime(10 ** ((ramp.fromDb * left / ramp.seconds) / 20), c.currentTime);
      gain.gain.exponentialRampToValueAtTime(1, c.currentTime + left);
    }
    source.connect(gain);
    gain.connect(c.destination);
    source.start();
    playing = id;
  };
  const play = () => {
    if (!ringing || source || !ctx || ctx.state !== 'running') return;
    const c = ctx;
    const id = wanted;
    // The stand-in at once; the file replaces it when decoded, if this ring still wants it.
    rampFrom = c.currentTime;
    tone ??= ringTone(c);
    loop(c, tone, 'beep');
    void fileOf(c, id).then((buffer) => { if (buffer && ringing && wanted === id && playing === 'beep' && ctx === c) loop(c, buffer, id); });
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
      // The default sound for 2.5 s (what will ring), the short synthesized pattern when it cannot be had.
      const c = ctx;
      const buffer = await fileOf(c, SOUND_DEFAULT);
      if (buffer) {
        const node = c.createBufferSource();
        node.buffer = buffer;
        node.connect(c.destination);
        node.start();
        node.stop(c.currentTime + TEST_SECONDS);
      } else {
        const start = c.currentTime + 0.05;
        for (let i = 0; i < 4; i++) beep(c, start + i * 0.5, 0.3, i % 2 ? 660 : 880);
      }
      return true;
    },
    startRing(sound) {
      wanted = resolveSound(sound);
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

/** The bundled sounds (sound-plan 1.1): ids in sheet order, the default (also the fallback), each one's ramp and file. */
type ManifestSound = { id: string; file: string; ogg?: string; ramp: { seconds: number; fromDb: number } };
const SOUNDS = manifest.sounds as ManifestSound[];
export const SOUND_DEFAULT: string = manifest.default;
export const SOUND_FALLBACK: string = manifest.fallback;
export const SYSTEM_DEFAULT = 'system_default';
export const BUNDLED_SOUNDS: readonly string[] = SOUNDS.map((s) => s.id);
const TEST_SECONDS = 2.5;
const URLS = import.meta.glob('../../../ui-contract/sound/*.{wav,ogg}', { query: '?url', import: 'default', eager: true }) as Record<string, string>;
/** Ogg Vorbis where the browser plays it (about a sixth of the WAV), the WAV elsewhere (Safari). */
const OGG_OK = typeof Audio !== 'undefined' && new Audio().canPlayType('audio/ogg; codecs="vorbis"') !== '';

/** What this browser rings for [id]: a bundled sound as it is; the phone's own sound, an unknown or no id: the fallback. */
export function resolveSound(id?: string | null): string {
  return id && BUNDLED_SOUNDS.includes(id) ? id : SOUND_FALLBACK;
}
export function soundUrl(id: string, ogg: boolean = OGG_OK): string {
  const s = SOUNDS.find((x) => x.id === resolveSound(id))!;
  const file = ogg && s.ogg ? s.ogg : s.file;
  return URLS[`../../../ui-contract/sound/${file}`];
}
function rampOf(id: string): { seconds: number; fromDb: number } {
  return SOUNDS.find((s) => s.id === id)?.ramp ?? { seconds: 0, fromDb: 0 };
}

let previewCtx: AudioContext | null = null;
let previewNode: AudioBufferSourceNode | null = null;
let previewTurn = 0; // each preview (and each stop) takes a turn: one that loads late does not start over a newer one or a stop
/**
 * A few seconds of [id] from a click (the peek's preview, sound-plan 7): its own context, started inside the user gesture. False
 * when the page cannot play, the file cannot be had, or a newer preview or a stop came while it loaded.
 */
export async function playPreview(id: string, Context: Ctor | undefined = typeof AudioContext === 'undefined' ? undefined : AudioContext): Promise<boolean> {
  stopPreview();
  const turn = previewTurn;
  if (!Context) return false;
  try {
    previewCtx ??= new Context();
    const c = previewCtx;
    if (c.state !== 'running') await c.resume();
    const res = await fetch(soundUrl(id));
    if (!res.ok) return false;
    const buffer = await c.decodeAudioData(await res.arrayBuffer());
    if (turn !== previewTurn) return false;
    previewNode = c.createBufferSource();
    previewNode.buffer = buffer;
    previewNode.connect(c.destination);
    previewNode.start();
    previewNode.stop(c.currentTime + PREVIEW_SECONDS);
    return true;
  } catch {
    return false;
  }
}
export function stopPreview() {
  previewTurn += 1;
  try { previewNode?.stop(); } catch { /* not started */ }
  previewNode?.disconnect();
  previewNode = null;
}
const PREVIEW_SECONDS = 4;

/** Two short tones twice, then a pause: 2 s, looped (the stand-in while the file loads or when it cannot be had). */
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
