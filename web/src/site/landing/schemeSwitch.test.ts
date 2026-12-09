import { describe, expect, it } from 'vitest';
import { schemeSwitch } from './schemeSwitch';

/* The light/dark switch of the landing's 3D stage (schemeSwitch.ts): only the last request decides what the screens show. */
type Scheme = 'light' | 'dark';
type Set = { name: string };

function harness(start: Scheme = 'light') {
  const pending = new Map<Scheme, { promise: Promise<Set>; resolve: (s: Set) => void; reject: (e: unknown) => void }>();
  const log: string[] = [];
  let stopped = false;
  const fetch = (s: Scheme) => {
    let entry = pending.get(s);
    if (!entry) {
      let resolve!: (v: Set) => void, reject!: (e: unknown) => void;
      const promise = new Promise<Set>((res, rej) => { resolve = res; reject = rej; });
      entry = { promise, resolve, reject };
      pending.set(s, entry); // the same promise while it loads, as the stage's fetchSet
      log.push(`fetch ${s}`);
    }
    return entry.promise;
  };
  const go = schemeSwitch<Scheme, Set>(start, {
    fetch,
    show: (s, set) => log.push(`show ${s} ${set.name}`),
    blank: (off) => log.push(off ? 'off' : 'on'),
    drop: (s, set) => log.push(`drop ${s} ${set.name}`),
    fail: () => log.push('fail'),
    stopped: () => stopped,
  });
  const settle = () => new Promise((r) => setTimeout(r, 0));
  return { go, log, pending, settle, stop: () => { stopped = true; } };
}

describe('scheme switch', () => {
  it('[review: two same-scheme requests while it loads] the set is shown once and never dropped', async () => {
    const h = harness();
    h.go('dark');
    h.go('dark'); // e.g. the moon, then another tab's same choice, before the captures arrived
    h.pending.get('dark')!.resolve({ name: 'D' });
    await h.settle();
    expect(h.log).toEqual(['off', 'fetch dark', 'show dark D']);
  });

  it('the screens go off at once and light with the new set when it arrives', async () => {
    const h = harness();
    h.go('dark');
    expect(h.log).toEqual(['off', 'fetch dark']);
    h.pending.get('dark')!.resolve({ name: 'D' });
    await h.settle();
    expect(h.log).toEqual(['off', 'fetch dark', 'show dark D']);
    h.go('dark'); // already shown: nothing
    expect(h.log).toHaveLength(3);
  });

  it('back to the shown scheme before the other arrives: on again at once, the late set dropped', async () => {
    const h = harness();
    h.go('dark');
    h.go('light');
    expect(h.log).toEqual(['off', 'fetch dark', 'on']);
    h.pending.get('dark')!.resolve({ name: 'D' });
    await h.settle();
    expect(h.log).toEqual(['off', 'fetch dark', 'on', 'drop dark D']);
  });

  it('dark, light, dark while it loads: the set is shown once, by the last request, not dropped', async () => {
    const h = harness();
    h.go('dark');
    h.go('light');
    h.go('dark');
    h.pending.get('dark')!.resolve({ name: 'D' });
    await h.settle();
    expect(h.log).toEqual(['off', 'fetch dark', 'on', 'off', 'show dark D']);
  });

  it('the last request failing ends the stage; an earlier one failing does not; nothing after the stage stopped', async () => {
    const h = harness();
    h.go('dark');
    h.pending.get('dark')!.reject(new Error('404'));
    await h.settle();
    expect(h.log.at(-1)).toBe('fail');
    const g = harness();
    g.go('dark');
    g.go('light');
    g.pending.get('dark')!.reject(new Error('404'));
    await g.settle();
    expect(g.log).not.toContain('fail');
    const s = harness();
    s.go('dark');
    s.stop();
    s.pending.get('dark')!.resolve({ name: 'D' });
    await s.settle();
    expect(s.log).toEqual(['off', 'fetch dark']);
  });
});
