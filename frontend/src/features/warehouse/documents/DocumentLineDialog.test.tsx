import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import type { StockDocLineInput } from '@/api/warehouse/documents';
import { productFixtures } from '@/api/warehouse/products';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { DocumentLineDialog } from './DocumentLineDialog';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

const client = () =>
  new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });

function setup(
  onSubmit = vi.fn<(line: StockDocLineInput) => void>(),
  line: StockDocLineInput | null = null
) {
  render(
    <QueryClientProvider client={client()}>
      <DocumentLineDialog
        open
        onOpenChange={vi.fn()}
        docType='PZ'
        warehouseCode='SZC1'
        date='2026-11-25'
        line={line}
        takenBatchNos={[]}
        onSubmit={onSubmit}
      />
    </QueryClientProvider>
  );
  return onSubmit;
}

const dialog = () => screen.getByRole('dialog', { name: 'Pozycja PZ' });
const picker = () => within(dialog()).getByRole('combobox', { name: /^Towar/ });
const quantity = () =>
  within(dialog()).getByRole('textbox', { name: /^Ilość/ }) as HTMLInputElement;
const price = () =>
  within(dialog()).getByRole('textbox', { name: /^Cena zakupu netto/ }) as HTMLInputElement;
const batchNo = () =>
  within(dialog()).getByRole('textbox', { name: /^Numer partii/ }) as HTMLInputElement;
const add = () => fireEvent.click(within(dialog()).getByRole('button', { name: /^Dodaj$/ }));
const searchBox = () => screen.getByPlaceholderText('Szukaj towaru (nazwa, SKU, GTIN)');

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: {
      id: 'u1',
      email: '',
      firstName: '',
      lastName: '',
      companyId: 'cmp-nowak',
      roles: ['COMPANY_ADMIN'],
    },
  });
});
afterEach(cleanup);

describe('DocumentLineDialog (DLG-305) — products', () => {
  it('searches by API instead of a fixed list and sends productId in the line', async () => {
    // not one of the five demo items: only an API-backed list can offer it
    productFixtures.upsert(
      {
        ...productFixtures.all()[0]!,
        id: 'prd-nowy',
        sku: 'NOW-1',
        name: 'Zupełnie nowy towar z magazynu',
        gtin: null,
        unitCost: 7.5,
      },
      p => p.id
    );
    const onSubmit = setup();

    fireEvent.click(picker());
    fireEvent.change(searchBox(), { target: { value: 'zupełnie' } });
    const option = await screen.findByRole('option', { name: /Zupełnie nowy towar z magazynu/ });
    expect(screen.queryByRole('option', { name: /Folia stretch/ })).toBeNull();
    fireEvent.click(option);

    await waitFor(() => expect(price().value).toBe('7,50')); // suggested from the product's cost
    fireEvent.change(quantity(), { target: { value: '40' } });
    add();

    expect(onSubmit).toHaveBeenCalledTimes(1);
    expect(onSubmit.mock.calls[0]![0]).toMatchObject({
      productId: 'prd-nowy',
      productName: 'Zupełnie nowy towar z magazynu',
      quantity: 40,
      price: '7.50',
      unit: 'szt.',
    });
    expect(onSubmit.mock.calls[0]![0].enteredUnit).toBeNull();
  });

  it('creates a product from the dialog and keeps the entered quantity', async () => {
    const onSubmit = setup();
    fireEvent.change(quantity(), { target: { value: '25' } });

    fireEvent.click(picker());
    fireEvent.click(await screen.findByRole('option', { name: /Nowy towar/ }));
    const created = await screen.findByRole('dialog', { name: 'Nowy towar' });
    fireEvent.change(within(created).getByRole('textbox', { name: /^SKU/ }), {
      target: { value: 'wor-30' },
    });
    fireEvent.change(within(created).getByRole('textbox', { name: /^Nazwa/ }), {
      target: { value: 'Worek foliowy 30 l' },
    });
    fireEvent.click(within(created).getByRole('button', { name: /Zapisz towar/ }));

    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Nowy towar' })).toBeNull());
    // the product dialog's submit did not submit (or close) the line dialog behind it
    expect(onSubmit).not.toHaveBeenCalled();
    await waitFor(() => expect(picker().textContent).toContain('Worek foliowy 30 l'));
    expect(quantity().value).toBe('25');
    expect(batchNo().value).toMatch(/^W-2611-/);

    fireEvent.change(price(), { target: { value: '1,20' } });
    add();
    const id = productFixtures.find(p => p.sku === 'WOR-30')!.id;
    expect(onSubmit.mock.calls[0]![0]).toMatchObject({
      productId: id,
      quantity: 25,
      price: '1.20',
    });
  });

  it('offers the base unit and the product\'s additional units; shows the base equivalent "3 karton = 36 szt."', async () => {
    const onSubmit = setup();
    fireEvent.click(picker());
    fireEvent.click(await screen.findByRole('option', { name: /Folia stretch/ }));

    const unit = await within(dialog()).findByRole('combobox', { name: /^Jednostka/ });
    fireEvent.keyDown(unit, { key: 'Enter' });
    const options = (await screen.findAllByRole('option')).map(o => o.textContent);
    expect(options).toEqual(['szt. (bazowa)', 'karton = 12 szt.', 'paleta = 480 szt.']);
    fireEvent.click(screen.getByRole('option', { name: 'karton = 12 szt.' }));

    fireEvent.change(quantity(), { target: { value: '3' } });
    expect(within(dialog()).getByText('3 karton = 36 szt.')).toBeTruthy();
    expect(price().value).toBe('148,80'); // cost per base unit × 12

    add();
    expect(onSubmit.mock.calls[0]![0]).toMatchObject({
      productId: 'prd-folia',
      quantity: 36,
      unit: 'szt.',
      price: '12.4000',
      enteredQuantity: 3,
      enteredUnit: 'karton',
      enteredUnitLabel: 'karton',
      enteredPrice: '148.80',
    });
  });

  it('rejects a quantity above the API integer range, also after conversion to the base unit', async () => {
    const onSubmit = setup();
    fireEvent.click(picker());
    fireEvent.click(await screen.findByRole('option', { name: /Folia stretch/ }));
    fireEvent.change(quantity(), { target: { value: '2147483648' } });
    fireEvent.change(price(), { target: { value: '1' } });
    add();
    expect(
      await within(dialog()).findByText(/nie może przekroczyć 2\s?147\s?483\s?647/)
    ).toBeTruthy();
    expect(onSubmit).not.toHaveBeenCalled();

    // 5 000 000 karton x 12 = 60 000 000 fits; 200 000 000 x 12 does not
    const unit = await within(dialog()).findByRole('combobox', { name: /^Jednostka/ });
    fireEvent.keyDown(unit, { key: 'Enter' });
    fireEvent.click(await screen.findByRole('option', { name: 'karton = 12 szt.' }));
    fireEvent.change(quantity(), { target: { value: '200000000' } });
    add();
    expect(await within(dialog()).findByText(/nie może przekroczyć/)).toBeTruthy();
    expect(onSubmit).not.toHaveBeenCalled();
    fireEvent.change(quantity(), { target: { value: '5000000' } });
    add();
    expect(onSubmit.mock.calls[0]![0]).toMatchObject({
      quantity: 60_000_000,
      enteredQuantity: 5_000_000,
    });
  });

  it('editing a saved line (as the backend returns it, with productId) keeps its product selected', async () => {
    const onSubmit = setup(vi.fn(), {
      id: 'l-saved',
      productId: 'prd-folia',
      productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
      shortName: 'Folia',
      unit: 'szt.',
      batchNo: 'F-SAVED-1',
      expiresAt: null,
      quantity: 10,
      price: '12.40',
      weightKgPerUnit: 2.4,
    });
    await waitFor(() => expect(picker().textContent).toContain('Folia stretch'));
    expect(within(dialog()).queryByRole('button', { name: 'Wybierz towar ponownie' })).toBeNull();
    fireEvent.click(within(dialog()).getByRole('button', { name: /^Zapisz$/ }));
    expect(onSubmit.mock.calls[0]![0]).toMatchObject({
      id: 'l-saved',
      productId: 'prd-folia',
      batchNo: 'F-SAVED-1',
      quantity: 10,
    });
  });

  it('a saved line without productId (no product resolved) shows its product name read-only with a "pick again" action', async () => {
    const onSubmit = setup(vi.fn(), {
      id: 'l-old',
      productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg',
      shortName: 'Folia',
      unit: 'szt.',
      batchNo: 'F-OLD-1',
      expiresAt: null,
      quantity: 10,
      price: '12.40',
      weightKgPerUnit: 2.4,
    });
    const name = within(dialog()).getByRole('textbox', { name: /^Towar/ }) as HTMLInputElement;
    expect(name.value).toBe('Folia stretch 23 µm, 500 mm, 2,4 kg');
    expect(name.readOnly).toBe(true);
    expect(within(dialog()).queryByRole('combobox', { name: /^Towar/ })).toBeNull();

    // saving as it is explains what to do instead of a bare "required"
    fireEvent.click(within(dialog()).getByRole('button', { name: /^Zapisz$/ }));
    expect(await within(dialog()).findAllByText(/nie ma powiązanego towaru/)).not.toHaveLength(0);
    expect(within(dialog()).queryByText('Uzupełnij to pole')).toBeNull();
    expect(onSubmit).not.toHaveBeenCalled();

    fireEvent.click(within(dialog()).getByRole('button', { name: 'Wybierz towar ponownie' }));
    fireEvent.click(picker());
    fireEvent.click(await screen.findByRole('option', { name: /Folia stretch/ }));
    fireEvent.click(within(dialog()).getByRole('button', { name: /^Zapisz$/ }));
    expect(onSubmit.mock.calls[0]![0]).toMatchObject({
      id: 'l-old',
      productId: 'prd-folia',
      quantity: 10,
    });
  });

  it('a cost-blind role must type a price on a NEW line, and a stored hidden-price line stays priceless', async () => {
    useAuthStore.setState({
      isAuthenticated: true,
      userData: { id: 'u2', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['WAREHOUSE_OPERATOR'] },
    });
    const onSubmit = setup();
    fireEvent.click(picker());
    fireEvent.click(await screen.findByRole('option', { name: /Folia stretch/ }));
    fireEvent.change(quantity(), { target: { value: '5' } });
    fireEvent.change(batchNo(), { target: { value: 'OP-1' } });
    fireEvent.change(price(), { target: { value: '' } });
    add();
    expect(onSubmit).not.toHaveBeenCalled();
    expect(within(dialog()).getByText('Podaj cenę większą od zera.')).toBeTruthy();
    fireEvent.change(price(), { target: { value: '3,20' } });
    add();
    expect(onSubmit.mock.calls[0]![0]).toMatchObject({ price: '3.20', quantity: 5 });
    expect(onSubmit.mock.calls[0]![0].priceHidden).toBeUndefined();
  });
});
