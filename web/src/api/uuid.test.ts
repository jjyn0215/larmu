import { afterEach, describe, expect, it, vi } from 'vitest';
import { ActionIds } from './actions';
import { newIdempotencyKey } from './client';
import { randomUuid } from './uuid';

const V4 = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

describe('UUIDv4 from crypto.getRandomValues (works on a plain-HTTP origin, where crypto.randomUUID is missing)', () => {
  afterEach(() => { vi.unstubAllGlobals(); });

  it('version 4, RFC 9562 variant, lower-case 8-4-4-4-12', () => {
    for (let i = 0; i < 1_000; i++) expect(randomUuid()).toMatch(V4);
    expect(randomUuid((b) => b.fill(0x00))).toBe('00000000-0000-4000-8000-000000000000');
    expect(randomUuid((b) => b.fill(0xff))).toBe('ffffffff-ffff-4fff-bfff-ffffffffffff');
  });

  it('no repeat in 100,000, and every one of the 122 random bits is seen both ways', () => {
    const seen = new Set<string>();
    const ones = new Array<number>(128).fill(0);
    const n = 100_000;
    for (let i = 0; i < n; i++) {
      const id = randomUuid();
      seen.add(id);
      const hex = id.replace(/-/g, '');
      for (let bit = 0; bit < 128; bit++) if ((parseInt(hex[bit >> 2], 16) >> (3 - (bit & 3))) & 1) ones[bit]++;
    }
    expect(seen.size).toBe(n);
    const fixed = new Set([48, 49, 50, 51, 64, 65]); // the version nibble and the variant bits
    for (let bit = 0; bit < 128; bit++) {
      if (fixed.has(bit)) continue;
      expect(ones[bit] / n, `bit ${bit}`).toBeGreaterThan(0.45); // ±5% around a half: far outside chance for 100,000 draws
      expect(ones[bit] / n, `bit ${bit}`).toBeLessThan(0.55);
    }
  });

  it('a browser without crypto.randomUUID (not a secure context): idempotency keys and action IDs still come', () => {
    const real = globalThis.crypto;
    const getRandomValues = vi.fn((b: Uint8Array) => real.getRandomValues(b));
    vi.stubGlobal('crypto', { getRandomValues }); // no randomUUID, as on http://100.x.y.z
    expect(newIdempotencyKey()).toMatch(V4);
    const ids = new ActionIds();
    expect(ids.idFor('o1', 0, 'DISMISS')).toMatch(V4);
    expect(ids.idFor('o1', 0, 'DISMISS')).toBe(ids.idFor('o1', 0, 'DISMISS'));
    expect(ids.idFor('o1', 1, 'DISMISS')).not.toBe(ids.idFor('o1', 0, 'DISMISS'));
    expect(getRandomValues).toHaveBeenCalledTimes(3);
  });
});
