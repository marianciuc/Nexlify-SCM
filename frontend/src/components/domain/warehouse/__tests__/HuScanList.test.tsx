import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import { initTestI18n } from '@/components/data/test-i18n';

import { HuScanList, huScanProgress, type HuScanItem } from '../HuScanList';

beforeAll(async () => {
  await initTestI18n('pl');
});
afterEach(cleanup);

const ITEMS: HuScanItem[] = [
  { sscc: '00590123450000012345', status: 'scanned', detail: 'Paleta 1 · 412 kg' },
  { sscc: '00590123450000012352', status: 'scanned', detail: 'Paleta 2 · 380 kg' },
  { sscc: '00590123450000099999', status: 'error' },
  { sscc: '00590123450000012369', status: 'pending', detail: 'Paleta 8 · 295 kg' },
  { sscc: '00590123450000012376', status: 'pending', detail: 'Paleta 9 · 310 kg' },
];

describe('huScanProgress', () => {
  it('counts scanned vs expected and ignores foreign (error) units', () => {
    expect(huScanProgress(ITEMS)).toEqual({ scanned: 2, total: 4, missing: 2, percent: 50 });
  });
  it('honours expected/scanned overrides for partial lists', () => {
    const p = huScanProgress(ITEMS, 9, 7);
    expect(p.scanned).toBe(7);
    expect(p.missing).toBe(2);
    expect(p.percent).toBeCloseTo(77.78, 1);
  });
  it('never reports more scanned than expected and handles empty lists', () => {
    expect(huScanProgress(ITEMS, 2, 5).scanned).toBe(2);
    expect(huScanProgress([])).toEqual({ scanned: 0, total: 0, missing: 0, percent: 0 });
  });
});

describe('HuScanList', () => {
  it('renders the Figma header, missing chip and the foreign-pallet error', () => {
    render(<HuScanList items={ITEMS} expected={9} scanned={7} />);
    expect(screen.getByRole('heading', { name: 'Zeskanowano 7 z 9' })).toBeTruthy();
    expect(screen.getByText('2 brakujące')).toBeTruthy();
    expect(screen.getByText('Nie należy do tego zlecenia')).toBeTruthy();
    expect(screen.getByRole('progressbar').getAttribute('aria-valuenow')).toBe('7');
  });
  it('shows "Komplet" when nothing is missing', () => {
    render(<HuScanList items={ITEMS.filter(i => i.status === 'scanned')} />);
    expect(screen.getByText('Komplet')).toBeTruthy();
  });
});
