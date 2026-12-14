import { describe, expect, it } from 'vitest';

import { OPENING_MAX_FILE_BYTES, openingFileInput, openingKeyOf } from './opening-stock';

const file = (content: BlobPart, name: string) => new File([content], name);

describe('openingKeyOf: the idempotency key of an import', () => {
  it('is os- + SHA-256 hex of the file bytes, within the alphabet and length the server accepts', async () => {
    // sha256("abc")
    expect(await openingKeyOf(file('abc', 'a.csv'))).toBe(
      'os-ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad'
    );
    const key = await openingKeyOf(file('x;y\n1;2\n', 'stany.csv'));
    expect(key).toMatch(/^[A-Za-z0-9._:-]{1,128}$/);
    expect(key).toHaveLength(3 + 64);
  });

  it('gives the same file the same key every time, whatever its name, and another file another key', async () => {
    const a = await openingKeyOf(file('sku;name\nA;Taśma\n', 'one.csv'));
    expect(await openingKeyOf(file('sku;name\nA;Taśma\n', 'one.csv'))).toBe(a);
    expect(await openingKeyOf(file('sku;name\nA;Taśma\n', 'copy-of-one.csv'))).toBe(a);
    expect(await openingKeyOf(file('sku;name\nB;Taśma\n', 'one.csv'))).not.toBe(a);
  });
});

describe('openingFileInput', () => {
  it('sends .csv as text', async () => {
    expect(await openingFileInput(file('sku;name\nA;Taśma\n', 'stany.csv'))).toEqual({
      fileName: 'stany.csv',
      content: 'sku;name\nA;Taśma\n',
    });
  });

  it('sends .xlsx as contentBase64', async () => {
    expect(await openingFileInput(file(new Uint8Array([0x50, 0x4b, 0x03, 0x04]), 'stany.xlsx'))).toEqual({
      fileName: 'stany.xlsx',
      contentBase64: 'UEsDBA==',
    });
  });

  it('sends a CSV that is not UTF-8 as base64 with its encoding', async () => {
    const input = await openingFileInput(file(new Uint8Array([0x41, 0x3b, 0xb3]), 'stany.csv'));
    expect(input).toEqual({ fileName: 'stany.csv', contentBase64: 'QTuz', encoding: 'windows-1250' });
  });
});

it('the client limit is the server limit (importing.max-bytes, 10 MiB)', () => {
  expect(OPENING_MAX_FILE_BYTES).toBe(10 * 1024 * 1024);
});
