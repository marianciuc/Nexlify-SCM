import { afterEach, describe, expect, it, vi } from 'vitest';

import { openingKeyOf } from '@/api/warehouse/opening-stock';

import { sha256Hex, sha256HexPure } from './sha256';

const bytes = (n: number) => Uint8Array.from({ length: n }, (_, i) => (i * 31 + 7) & 0xff);

afterEach(() => vi.unstubAllGlobals());

describe('sha256HexPure', () => {
  it('matches the known vectors', () => {
    expect(sha256HexPure(new Uint8Array())).toBe('e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855');
    expect(sha256HexPure(new TextEncoder().encode('abc'))).toBe(
      'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad'
    );
  });

  it('agrees with Web Crypto around the block boundaries and on a large input', async () => {
    for (const n of [1, 55, 56, 63, 64, 65, 119, 120, 1000, 100_000]) {
      const input = bytes(n);
      const expected = Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', input)), b => b.toString(16).padStart(2, '0')).join('');
      expect(sha256HexPure(input), `n=${n}`).toBe(expected);
    }
  });
});

describe('openingKeyOf without crypto.subtle (an insecure context)', () => {
  it('derives the same key from the same bytes as with Web Crypto', async () => {
    const file = new File([bytes(5000)], 'stany.xlsx');
    const secure = await openingKeyOf(file);
    vi.stubGlobal('crypto', { randomUUID: () => 'x' });
    expect(crypto.subtle).toBeUndefined();
    expect(await sha256Hex(bytes(3))).toBe(sha256HexPure(bytes(3)));
    const insecure = await openingKeyOf(file);
    expect(insecure).toBe(secure);
    expect(insecure).toMatch(/^os-[0-9a-f]{64}$/);
  });
});
