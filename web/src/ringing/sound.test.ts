import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { UNLOCK_TIMEOUT_MS, webAudio } from './sound';

/** AudioContext double: `resume` settles only when [allow] says so (a real click), else never (no user gesture). */
function fakeContext(allow: () => boolean) {
  const made: { state: AudioContextState }[] = [];
  class Ctx {
    state: AudioContextState = 'suspended';
    currentTime = 0;
    destination = {};
    constructor() { made.push(this); }
    resume() { return allow() ? (this.state = 'running', Promise.resolve()) : new Promise<void>(() => {}); }
    createOscillator() { return { type: '', frequency: { value: 0 }, connect: (n: unknown) => n, start() {}, stop() {} }; }
    createGain() { const g = { gain: { setValueAtTime() {}, exponentialRampToValueAtTime() {} }, connect: (n: unknown) => n }; return g; }
  }
  return { Ctx: Ctx as unknown as typeof AudioContext, made };
}

describe('W7 page sound (unlock on a user gesture)', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('locked until a gesture lets it resume; the test sound plays then', async () => {
    const { Ctx } = fakeContext(() => true);
    const audio = webAudio(Ctx);
    expect(audio.state()).toBe('locked');
    expect(await audio.playTest()).toBe(true);
    expect(audio.state()).toBe('ok');
  });

  it('a resume that never settles (no gesture) stays locked after the timeout instead of hanging', async () => {
    const { Ctx } = fakeContext(() => false);
    const audio = webAudio(Ctx);
    const played = audio.playTest();
    await vi.advanceTimersByTimeAsync(UNLOCK_TIMEOUT_MS);
    expect(await played).toBe(false);
    expect(audio.state()).toBe('locked');
  });

  it('no Web Audio: unsupported', async () => {
    const audio = webAudio(undefined);
    expect(audio.state()).toBe('unsupported');
    expect(await audio.playTest()).toBe(false);
  });
});
