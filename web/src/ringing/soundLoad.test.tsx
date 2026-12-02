// @vitest-environment jsdom
import { act, fireEvent, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { SoundRow } from '../schedules/SchedulePeek';
import { renderUi } from '../test/dom';
import { playPreview, stopPreview, webAudio } from './sound';

let sources = 0;
let decoded = 0;
/** AudioContext double that is running from the start and counts the buffers it decodes and the sources it plays. */
class Ctx {
  state: AudioContextState = 'running';
  currentTime = 0;
  sampleRate = 8_000;
  destination = {};
  resume() { this.state = 'running'; return Promise.resolve(); }
  suspend() { return Promise.resolve(); }
  decodeAudioData() { decoded++; return Promise.resolve({} as AudioBuffer); }
  createBuffer(_channels: number, length: number) { const data = new Float32Array(length); return { getChannelData: () => data }; }
  createBufferSource() { sources++; return { buffer: null, loop: false, connect() {}, start() {}, stop() {}, disconnect() {} }; }
  createOscillator() { return { type: '', frequency: { value: 0 }, connect: (n: unknown) => n, start() {}, stop() {} }; }
  createGain() { return { gain: { setValueAtTime() {}, exponentialRampToValueAtTime() {} }, connect: (n: unknown) => n }; }
}
const Fake = Ctx as unknown as typeof AudioContext;
const response = (ok: boolean) => ({ ok, status: ok ? 200 : 503, arrayBuffer: () => Promise.resolve(new ArrayBuffer(8)) }) as Response;
/** A fetch whose answers come when the test says ([answer](i, ok) for the i-th request). */
function heldFetch() {
  const waiting: ((ok: boolean) => void)[] = [];
  const fn = vi.fn(() => new Promise<Response>((resolve) => { waiting.push((ok) => resolve(response(ok))); }));
  return { fn, answer: (i: number, ok = true) => waiting[i](ok) };
}
const flush = async () => { for (let k = 0; k < 10; k++) await Promise.resolve(); };

afterEach(() => {
  stopPreview();
  vi.unstubAllGlobals();
  sources = 0;
  decoded = 0;
});

/** Review 2026-12-02 (sound-plan 7): a failed load is not kept, a late preview does not start, closing the peek stops one. */
describe('sound files and previews in the browser', () => {
  it('a file that could not be had is asked for again on the next use; a loaded one is kept', async () => {
    let ok = false;
    const fetchMock = vi.fn(() => Promise.resolve(response(ok)));
    vi.stubGlobal('fetch', fetchMock);
    const audio = webAudio(Fake);
    expect(await audio.playTest()).toBe(true); // the synthesized pattern meanwhile
    expect(decoded).toBe(0);
    ok = true;
    await audio.playTest();
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(decoded).toBe(1);
    await audio.playTest();
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('a preview that loads after a newer one or after a stop does not start', async () => {
    const { fn, answer } = heldFetch();
    vi.stubGlobal('fetch', fn);
    const first = playPreview('larmu_blackbird', Fake);
    const second = playPreview('larmu_steel_drum', Fake);
    await flush();
    answer(1);
    expect(await second).toBe(true);
    expect(sources).toBe(1);
    answer(0);
    expect(await first).toBe(false);
    expect(sources).toBe(1);
    const third = playPreview('larmu_dawn_birds', Fake);
    await flush();
    stopPreview();
    answer(2);
    expect(await third).toBe(false);
    expect(sources).toBe(1);
  });

  it('closing the peek stops a preview still loading', async () => {
    const { fn, answer } = heldFetch();
    vi.stubGlobal('fetch', fn);
    vi.stubGlobal('AudioContext', Fake);
    const view = renderUi(<SoundRow sound="larmu_blackbird" disabled={false} onSound={() => {}} />);
    fireEvent.click(screen.getByRole('button', { name: '미리 듣기' }));
    await act(flush);
    expect(fn).toHaveBeenCalledTimes(1);
    view.unmount();
    await act(async () => { answer(0); await flush(); });
    expect(sources).toBe(0);
  });
});
