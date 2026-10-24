import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { UNLOCK_TIMEOUT_MS, webAudio } from './sound';

/** AudioContext double: `resume` settles only when [allow] says so (a real click), else never (no user gesture). */
function fakeContext(allow: () => boolean, refuse: () => boolean = () => false) {
  const made: { state: AudioContextState; sources: number }[] = [];
  class Ctx {
    state: AudioContextState = 'suspended';
    currentTime = 0;
    sampleRate = 8_000;
    sources = 0;
    destination = {};
    constructor() { made.push(this); }
    resume() {
      if (refuse()) return Promise.reject(new DOMException('no', 'NotAllowedError'));
      return allow() ? (this.state = 'running', Promise.resolve()) : new Promise<void>(() => {});
    }
    suspend() { this.state = 'suspended'; return Promise.resolve(); }
    createBuffer(_channels: number, length: number) { const data = new Float32Array(length); return { getChannelData: () => data }; }
    createBufferSource() { this.sources++; return { buffer: null, loop: false, connect: () => {}, start: () => {}, stop: () => {}, disconnect: () => {} }; }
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

describe('W9 ringing sound after a freeze (review S1)', () => {
  const settle = async () => { for (let k = 0; k < 10; k++) await Promise.resolve(); };

  it('suspended by a freeze while another tab led: leading again, the ring wakes it before playing', async () => {
    const { Ctx, made } = fakeContext(() => true);
    const audio = webAudio(Ctx);
    await audio.unlock();
    audio.suspend(); // frozen; woken as a follower, so not resumed
    await Promise.resolve();
    expect(made[0].state).toBe('suspended');
    audio.startRing(); // the leader again
    await settle();
    expect(made[0].state).toBe('running');
    expect(made[0].sources).toBe(1);
    expect(audio.state()).toBe('ok');
  });

  it('a context that will not wake: the page\'s sound counts as locked again (the band offers to turn it on)', async () => {
    let refuse = false;
    const { Ctx, made } = fakeContext(() => true, () => refuse);
    const audio = webAudio(Ctx);
    await audio.unlock();
    audio.suspend();
    refuse = true;
    audio.startRing();
    await settle();
    expect(made[0].sources).toBe(0);
    expect(audio.state()).toBe('locked');
  });

  it('[W9 recheck L-α] a wake that never settles: after the unlock timeout the sound counts as locked, not silent without a word', async () => {
    vi.useFakeTimers();
    try {
      let hang = false;
      const { Ctx, made } = fakeContext(() => !hang);
      const audio = webAudio(Ctx);
      await audio.unlock();
      audio.suspend();
      hang = true;
      audio.startRing();
      await vi.advanceTimersByTimeAsync(UNLOCK_TIMEOUT_MS - 1);
      expect(audio.state()).toBe('ok'); // still waiting for it
      await vi.advanceTimersByTimeAsync(1);
      expect(made[0].sources).toBe(0);
      expect(audio.state()).toBe('locked');
      // Unfrozen while ringing: the same rule.
      hang = false;
      await audio.unlock();
      expect(made[0].sources).toBe(1); // unlocked while ringing: the sound starts
      audio.suspend();
      audio.stopRing();
      hang = true;
      audio.resume();
      await vi.advanceTimersByTimeAsync(UNLOCK_TIMEOUT_MS);
      expect(audio.state()).toBe('locked');
    } finally {
      vi.useRealTimers();
    }
  });
});
