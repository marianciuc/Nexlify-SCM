import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, describe, expect, it } from 'vitest';

import { initTestI18n } from '@/components/data/test-i18n';

import {
  CostAllocationTable,
  costAllocationCheck,
  type CostAllocationRow,
} from '../CostAllocationTable';

beforeAll(async () => {
  await initTestI18n('pl');
});
afterEach(cleanup);

const rows = (karton: string): CostAllocationRow[] => [
  {
    id: '1',
    name: 'Folia stretch 23 µm',
    weightKg: 420,
    value: '8400.00',
    share: 0.42,
    allocated: '462.00',
  },
  {
    id: '2',
    name: 'Taśma pakowa 48 mm',
    weightKg: 180,
    value: '5400.00',
    share: 0.18,
    allocated: '198.00',
  },
  {
    id: '3',
    name: 'Karton 600×400',
    weightKg: 400,
    value: '6200.00',
    share: 0.4,
    allocated: karton,
  },
];

describe('costAllocationCheck', () => {
  it('matches when the allocated sum equals the cost', () => {
    expect(costAllocationCheck(rows('440.00'), '1100.00')).toEqual({
      allocated: '1100.00',
      diff: '0.00',
      state: 'match',
    });
  });
  it('reports a signed difference on mismatch (exact decimals)', () => {
    expect(costAllocationCheck(rows('420.00'), '1100.00')).toMatchObject({
      allocated: '1080.00',
      diff: '-20.00',
      state: 'mismatch',
    });
    expect(costAllocationCheck(rows('440.01'), '1100.00').diff).toBe('0.01');
  });
});

describe('CostAllocationTable', () => {
  it('renders the Mismatch state with the difference message as an alert', () => {
    const { container } = render(
      <CostAllocationTable
        rows={rows('420.00')}
        totalCost='1100.00'
        costLabel='transport'
        allocationKey='weight'
      />
    );
    expect(
      container.querySelector('[data-slot="cost-allocation-table"]')?.getAttribute('data-state')
    ).toBe('mismatch');
    const alert = screen.getByRole('alert');
    expect(alert.textContent).toMatch(
      /Różnica 20,00\s?zł względem kosztu dodatkowego 1\s?100,00\s?zł/
    );
    expect(screen.getAllByText('Razem').length).toBeGreaterThan(0);
  });
  it('renders the Match state message', () => {
    render(
      <CostAllocationTable
        rows={rows('440.00')}
        totalCost='1100.00'
        costLabel='transport'
        allocationKey='weight'
      />
    );
    expect(screen.getByRole('status').textContent).toMatch(
      /Suma zgodna z kosztem dodatkowym \(transport .*\)\. Klucz: masa\./
    );
    expect(screen.queryByRole('alert')).toBeNull();
  });
});
