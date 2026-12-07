import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import type { StockDocLineInput } from '@/api/warehouse/documents';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { DocumentLineDialog } from './DocumentLineDialog';
import { splitOff } from './form-model';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

const LINE: StockDocLineInput = {
  id: 'l1',
  productId: 'prd-folia',
  productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
  shortName: 'Folia stretch',
  unit: 'szt.',
  batchNo: 'FOL-2611-A',
  expiresAt: null,
  quantity: 30,
  price: '17.50',
  weightKgPerUnit: 2.4,
  orderLineId: 'ol-7',
};

function setup(line: StockDocLineInput, docType: 'PZ' | 'WZ' = 'PZ') {
  const onSubmit = vi.fn<(line: StockDocLineInput) => void>();
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <DocumentLineDialog
        open
        onOpenChange={vi.fn()}
        docType={docType}
        warehouseCode='SZC1'
        date='2026-11-25'
        line={line}
        takenBatchNos={['FOL-2611-A']}
        onSubmit={onSubmit}
      />
    </QueryClientProvider>
  );
  return onSubmit;
}

const dialog = () => screen.getByRole('dialog', { name: 'Pozycja PZ' });
const quantity = () => within(dialog()).getByRole('textbox', { name: /^Ilość/ }) as HTMLInputElement;
const batchNo = () => within(dialog()).getByRole('textbox', { name: /^Numer partii/ }) as HTMLInputElement;

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['COMPANY_ADMIN'] },
  });
});
afterEach(cleanup);

describe('DocumentLineDialog keeps the order line (WS-2)', () => {
  it('editing a line of a document made from an order submits the same orderLineId', async () => {
    const onSubmit = setup(LINE);
    await waitFor(() => expect(quantity().value).toBe('30'));
    fireEvent.change(quantity(), { target: { value: '25' } });
    fireEvent.click(within(dialog()).getByRole('button', { name: /^(Zapisz|Dodaj)$/ }));
    expect(onSubmit).toHaveBeenCalledTimes(1);
    expect(onSubmit.mock.calls[0]![0]).toMatchObject({ id: 'l1', quantity: 25, orderLineId: 'ol-7' });
  });

  it('a split line opens blank, takes a new batch and is submitted with the same orderLineId', async () => {
    const onSubmit = setup(splitOff(LINE));
    await waitFor(() => expect(quantity().value).toBe(''));
    expect(batchNo().value).toBe('');
    fireEvent.change(quantity(), { target: { value: '10' } });
    fireEvent.change(batchNo(), { target: { value: 'FOL-2611-B' } });
    fireEvent.click(within(dialog()).getByRole('button', { name: /^(Zapisz|Dodaj)$/ }));
    expect(onSubmit).toHaveBeenCalledTimes(1);
    expect(onSubmit.mock.calls[0]![0]).toMatchObject({ batchNo: 'FOL-2611-B', quantity: 10, orderLineId: 'ol-7' });
    expect(onSubmit.mock.calls[0]![0].id).not.toBe('l1');
  });
});

describe('DocumentLineDialog issue branch of a WZ made from an order', () => {
  const FOLIA = 'Folia stretch 23 µm, 500 mm, 2,4 kg';
  const WZ_LINE: StockDocLineInput = { ...LINE, id: 'w1', productName: FOLIA, batchNo: 'F-2611-07', orderLineId: 'ol-7' };

  it('offers only the batches of the product of the order line, and the split keeps its orderLineId', async () => {
    const onSubmit = setup(splitOff(WZ_LINE), 'WZ');
    const dlg = () => screen.getByRole('dialog', { name: 'Pozycja WZ' });
    fireEvent.keyDown(within(dlg()).getByRole('combobox'), { key: 'Enter' });
    await waitFor(() => expect(screen.getAllByRole('option').filter(o => o.textContent).length).toBeGreaterThan(0));
    const options = screen.getAllByRole('option').filter(o => o.textContent);
    const texts = options.map(o => o.textContent ?? '');
    expect(texts.length).toBeGreaterThan(0);
    for (const text of texts) expect(text, text).toContain('Folia stretch');
    expect(texts.some(t => t.includes('F-2611-07'))).toBe(true);
    expect(texts.some(t => t.includes('Taśma') || t.includes('ChemPol'))).toBe(false);

    fireEvent.click(options.find(o => (o.textContent ?? '').includes('F-2611-07'))!);
    fireEvent.change(within(dlg()).getByRole('textbox', { name: /^Ilość/ }), { target: { value: '5' } });
    fireEvent.click(within(dlg()).getByRole('button', { name: /^(Zapisz|Dodaj)$/ }));
    expect(onSubmit).toHaveBeenCalledTimes(1);
    expect(onSubmit.mock.calls[0]![0]).toMatchObject({ batchNo: 'F-2611-07', quantity: 5, orderLineId: 'ol-7' });
  });

  it('a plain WZ line (no order line) still offers every batch', async () => {
    setup({ ...WZ_LINE, orderLineId: undefined, id: 'plain' }, 'WZ');
    fireEvent.keyDown(within(screen.getByRole('dialog', { name: 'Pozycja WZ' })).getByRole('combobox'), { key: 'Enter' });
    await waitFor(() =>
      expect(screen.getAllByRole('option').some(o => (o.textContent ?? '').includes('Taśma'))).toBe(true)
    );
  });
});
