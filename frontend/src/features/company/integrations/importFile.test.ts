import { describe, expect, it } from 'vitest';

import { validateFile } from '@/components/forms';

import { estimateImportRows, isEdifact } from './importFile';

const ORDERS_D96A = [
  "UNA:+.? '",
  "UNB+UNOC:3+5901234000000:14+5909876000006:14+261127:1030+NX000123'",
  "UNH+1+ORDERS:D:96A:UN:EAN008'BGM+220+ZAM/2026/11/0457+9'LIN+1++5901234123457:EN'QTY+21:48'UNS+S'CNT+2:1'UNT+7+1'",
  "UNH+2+ORDERS:D:96A:UN:EAN008'BGM+220+ZAM/2026/11/0458+9'LIN+1++5901234123457:EN'QTY+21:10'UNT+5+2'",
  "UNZ+2+NX000123'",
].join('\n');

describe('import file helpers (DLG-810)', () => {
  it('recognises EDIFACT interchanges by UNA / UNB', () => {
    expect(isEdifact(ORDERS_D96A)).toBe(true);
    expect(isEdifact('﻿UNB+UNOC:3+S+R')).toBe(true);
    expect(isEdifact('UNBEKANNT;1')).toBe(false);
    expect(isEdifact('sku;cena_netto\nA-1;17,20')).toBe(false);
  });

  it('counts one row per ORDERS message and CSV lines without the header', () => {
    expect(estimateImportRows('zamowienia.edi', ORDERS_D96A)).toBe(2);
    expect(estimateImportRows('cennik.csv', 'Indeks;Cena netto\nA-1;17,20\n\nA-2;2,35\n')).toBe(2);
    expect(estimateImportRows('lokalizacje.json', '[{"kod":"A"}]')).toBeNull();
  });

  it('accepts .edi and .json files in the import upload', () => {
    const accept = ['text/csv', 'application/json', 'application/edifact'] as const;
    expect(validateFile({ name: 'zamowienia.edi', size: 1024, type: '' }, { accept })).toBeNull();
    expect(validateFile({ name: 'ORDERS.EDIFACT', size: 1024, type: '' }, { accept })).toBeNull();
    expect(validateFile({ name: 'lokalizacje.json', size: 1024, type: 'application/json' }, { accept })).toBeNull();
    expect(validateFile({ name: 'umowa.pdf', size: 1024, type: 'application/pdf' }, { accept })).toEqual({
      code: 'bad-type',
      types: 'CSV, JSON, EDIFACT',
    });
  });
});
