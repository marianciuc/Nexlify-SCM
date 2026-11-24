import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/data/test-i18n';

import { bestCellKeys, ComparisonMatrix, deviationTone, type MatrixOffer, type MatrixRow, type MatrixSupplier } from '../ComparisonMatrix';

beforeAll(() => initTestI18n('pl'));
afterEach(cleanup);

const offer = (landed: string, extra: Partial<MatrixOffer> = {}): MatrixOffer => ({
  unitPrice: landed,
  quantity: 500,
  requestedQuantity: 500,
  landedUnitPrice: landed,
  deviation: -1,
  ...extra,
});

const SUPPLIERS: MatrixSupplier[] = [
  { id: 'chempol', name: 'ChemPol S.A.', shortlisted: true },
  { id: 'folmax', name: 'Folmax sp. z o.o.' },
  { id: 'pakserwis', name: 'PakSerwis' },
];

const ROWS: MatrixRow[] = [
  { id: 'L1', label: 'Folia', offers: { chempol: offer('23.10'), folmax: offer('23.40'), pakserwis: offer('22.00', { expired: true }) } },
  { id: 'L2', label: 'Taśma', offers: { chempol: offer('3.30'), folmax: offer('3.20', { quantity: 600, requestedQuantity: 1200 }), pakserwis: offer('3.25') } },
  { id: 'L3', label: 'Karton', offers: { chempol: offer('4.40'), folmax: null, pakserwis: offer('4.40') } },
];

describe('bestCellKeys', () => {
  it('picks the lowest landed cost, ignoring expired offers and preferring full quantity', () => {
    const best = bestCellKeys(ROWS);
    expect(best.has('L1:chempol')).toBe(true); // pakserwis is cheaper but expired
    expect(best.has('L1:pakserwis')).toBe(false);
    expect(best.has('L2:pakserwis')).toBe(true); // folmax is cheaper but partial
    expect(best.has('L2:folmax')).toBe(false);
    expect(best.has('L3:chempol') && best.has('L3:pakserwis')).toBe(true); // tie
    expect(best.size).toBe(4);
  });

  it('falls back to partial offers when nobody covers the full quantity', () => {
    const best = bestCellKeys([{ id: 'X', label: 'x', offers: { a: offer('5', { quantity: 1, requestedQuantity: 9 }), b: offer('6', { quantity: 2, requestedQuantity: 9 }) } }]);
    expect([...best]).toEqual(['X:a']);
  });

  it('deviation tone: ≤ 0 success, ≤ +10 warning, > +10 danger', () => {
    expect(deviationTone(-4.1).tone).toBe('success');
    expect(deviationTone(0).tone).toBe('success');
    expect(deviationTone(6.2).tone).toBe('warning');
    expect(deviationTone(10).tone).toBe('warning');
    expect(deviationTone(10.1).tone).toBe('danger');
  });
});

describe('ComparisonMatrix', () => {
  const cells = () => screen.getAllByRole('gridcell');

  it('marks cell states (Best / Partial / Expired / Empty)', () => {
    render(<ComparisonMatrix suppliers={SUPPLIERS} rows={ROWS} />);
    const states = cells().map(c => c.getAttribute('data-state'));
    expect(states).toEqual(['Best', 'Default', 'Expired', 'Shortlisted', 'Partial', 'Best', 'Best', 'Empty', 'Best']);
  });

  it('has a single tab stop and moves focus with arrow keys, Home/End and Ctrl+End', () => {
    render(<ComparisonMatrix suppliers={SUPPLIERS} rows={ROWS} />);
    const all = cells();
    expect(all.filter(c => c.tabIndex === 0)).toHaveLength(1);
    all[0]!.focus();
    fireEvent.keyDown(document.activeElement!, { key: 'ArrowRight' });
    expect(document.activeElement).toBe(all[1]);
    fireEvent.keyDown(document.activeElement!, { key: 'ArrowDown' });
    expect(document.activeElement).toBe(all[4]);
    fireEvent.keyDown(document.activeElement!, { key: 'End' });
    expect(document.activeElement).toBe(all[5]);
    fireEvent.keyDown(document.activeElement!, { key: 'ArrowRight' }); // clamps at the edge
    expect(document.activeElement).toBe(all[5]);
    fireEvent.keyDown(document.activeElement!, { key: 'Home' });
    expect(document.activeElement).toBe(all[3]);
    fireEvent.keyDown(document.activeElement!, { key: 'ArrowUp' });
    fireEvent.keyDown(document.activeElement!, { key: 'ArrowUp' });
    expect(document.activeElement).toBe(all[0]);
    fireEvent.keyDown(document.activeElement!, { key: 'End', ctrlKey: true });
    expect(document.activeElement).toBe(all[8]);
    expect(all[8]!.tabIndex).toBe(0);
    expect(all[0]!.tabIndex).toBe(-1);
  });

  it('selects cells for the award with Enter / Space / click, never expired or empty ones', () => {
    const onCellSelect = vi.fn();
    render(<ComparisonMatrix suppliers={SUPPLIERS} rows={ROWS} selected={['L1:chempol']} onCellSelect={onCellSelect} />);
    const all = cells();
    expect(all[0]!.getAttribute('aria-selected')).toBe('true');
    expect(all[1]!.getAttribute('aria-selected')).toBe('false');
    all[1]!.focus();
    fireEvent.keyDown(all[1]!, { key: 'Enter' });
    expect(onCellSelect).toHaveBeenLastCalledWith('L1', 'folmax');
    fireEvent.keyDown(all[1]!, { key: ' ' });
    expect(onCellSelect).toHaveBeenCalledTimes(2);
    fireEvent.click(all[5]!);
    expect(onCellSelect).toHaveBeenLastCalledWith('L2', 'pakserwis');
    fireEvent.keyDown(all[2]!, { key: 'Enter' }); // expired
    fireEvent.click(all[7]!); // empty
    expect(onCellSelect).toHaveBeenCalledTimes(3);
  });

  it('toggles the shortlist from the column header', () => {
    const onToggleShortlist = vi.fn();
    render(<ComparisonMatrix suppliers={SUPPLIERS} rows={ROWS} onToggleShortlist={onToggleShortlist} />);
    const btn = screen.getByRole('button', { name: 'Usuń ChemPol S.A. z krótkiej listy' });
    expect(btn.getAttribute('aria-pressed')).toBe('true');
    fireEvent.click(screen.getByRole('button', { name: 'Dodaj PakSerwis do krótkiej listy' }));
    expect(onToggleShortlist).toHaveBeenCalledWith('pakserwis');
  });
});
