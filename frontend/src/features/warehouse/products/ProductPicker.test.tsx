import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { http } from '@/api/http';
import type { PageResponse, ProductView } from '@/api/warehouse/products';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { ProductPicker } from './ProductPicker';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/http', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/http')>()),
  http: vi.fn(),
}));

const product = (id: string, name: string): ProductView => ({
  id,
  sku: id.toUpperCase(),
  name,
  gtin: null,
  groupName: null,
  brand: null,
  categoryId: null,
  baseUnit: 'szt',
  baseUnitLabel: 'szt.',
  vatRate: '23',
  batchPolicy: 'FEFO',
  minShelfDays: 0,
  weightKg: null,
  grossWeightKg: null,
  dimensionsMm: null,
  status: 'ACTIVE',
  unitCost: null,
  published: false,
  offerStatus: null,
});
const page = (...items: ProductView[]): PageResponse<ProductView> => ({
  content: items,
  page: 0,
  size: 20,
  totalElements: items.length,
  totalPages: 1,
});

const httpMock = vi.mocked(http);
/** Search calls (`/products?q=…`) with the `q` they asked for. */
const searches = () =>
  httpMock.mock.calls
    .map(([path]) => String(path))
    .filter(path => path.includes('/products?'))
    .map(path => new URLSearchParams(path.split('?')[1]).get('q') ?? '');

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>(r => (resolve = r));
  return { promise, resolve };
}

function Harness({
  allowCreate = false,
  clearable = false,
  onChange = vi.fn(),
}: {
  allowCreate?: boolean;
  clearable?: boolean;
  onChange?: (p: ProductView | null) => void;
}) {
  const [value, setValue] = React.useState<ProductView | null>(null);
  return (
    <QueryClientProvider
      client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
    >
      <ProductPicker
        aria-label='Towar'
        value={value}
        allowCreate={allowCreate}
        clearable={clearable}
        onChange={p => {
          setValue(p);
          onChange(p);
        }}
      />
    </QueryClientProvider>
  );
}

const trigger = () => screen.getByRole('combobox', { name: 'Towar' });
const searchBox = () => screen.getByPlaceholderText('Szukaj towaru (nazwa, SKU, GTIN)');
const open = () => fireEvent.click(trigger());
const type = (text: string) => fireEvent.change(searchBox(), { target: { value: text } });
const sleep = (ms: number) => act(() => new Promise(resolve => setTimeout(resolve, ms)));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  httpMock.mockReset();
  httpMock.mockImplementation(async path => {
    if (String(path).includes('/units')) return [];
    return page(product('fol', 'Folia stretch'));
  });
});
afterEach(cleanup);

describe('ProductPicker', () => {
  it('searches by API 250 ms after the last keystroke, once', async () => {
    render(<Harness />);
    open();
    await waitFor(() => expect(searches()).toEqual(['']));

    type('f');
    type('fo');
    type('fol');
    await sleep(150);
    expect(searches()).toEqual(['']); // nothing sent while typing
    await waitFor(() => expect(searches()).toEqual(['', 'fol']));
  });

  it('a slow earlier search never overwrites a newer one', async () => {
    const slow = deferred<PageResponse<ProductView>>();
    httpMock.mockImplementation(async path => {
      const q = new URLSearchParams(String(path).split('?')[1] ?? '').get('q');
      if (String(path).includes('/units')) return [];
      if (q === 'fol') return slow.promise; // answers last
      if (q === 'folia') return page(product('new', 'Folia stretch — nowy wynik'));
      return page();
    });
    render(<Harness />);
    open();
    type('fol');
    await waitFor(() => expect(searches()).toContain('fol'));
    type('folia');
    expect(await screen.findByRole('option', { name: /Folia stretch — nowy wynik/ })).toBeTruthy();

    await act(async () => slow.resolve(page(product('old', 'Folia stretch — stary wynik'))));
    await sleep(50);
    expect(screen.getByRole('option', { name: /nowy wynik/ })).toBeTruthy();
    expect(screen.queryByRole('option', { name: /stary wynik/ })).toBeNull();
  });

  it('is a named combobox with a listbox of options, usable from the keyboard', async () => {
    const onChange = vi.fn();
    render(<Harness onChange={onChange} />);
    expect(trigger().getAttribute('aria-haspopup')).toBe('listbox');
    expect(trigger().getAttribute('aria-expanded')).toBe('false');

    open();
    expect(trigger().getAttribute('aria-expanded')).toBe('true');
    expect(await screen.findByRole('listbox')).toBeTruthy();
    const option = await screen.findByRole('option', { name: /Folia stretch/ });
    expect(option).toBeTruthy();

    fireEvent.keyDown(searchBox(), { key: 'ArrowDown' });
    fireEvent.keyDown(searchBox(), { key: 'Enter' });
    await waitFor(() =>
      expect(onChange).toHaveBeenCalledWith(
        expect.objectContaining({ id: 'fol', name: 'Folia stretch' })
      )
    );
    expect(trigger().textContent).toContain('Folia stretch');
    expect(trigger().getAttribute('aria-expanded')).toBe('false');
  });

  it('says so when a search finds nothing', async () => {
    httpMock.mockImplementation(async path => (String(path).includes('/units') ? [] : page()));
    render(<Harness />);
    open();
    type('zzz');
    expect(await screen.findByText('Nie znaleziono towaru')).toBeTruthy();
  });

  it('with no products at all the create option is the call to add the first one', async () => {
    httpMock.mockImplementation(async path => (String(path).includes('/units') ? [] : page()));
    render(<Harness allowCreate />);
    open();
    expect(await screen.findByRole('option', { name: /Dodaj pierwszy towar/ })).toBeTruthy();
    expect(screen.getByText('Dodaj pierwszy towar — wystarczy SKU i nazwa.')).toBeTruthy();
  });

  it('offers "＋ Nowy towar" next to existing products and opens the product dialog in place', async () => {
    render(<Harness allowCreate />);
    open();
    fireEvent.click(await screen.findByRole('option', { name: /Nowy towar/ }));
    expect(await screen.findByRole('dialog', { name: 'Nowy towar' })).toBeTruthy();
  });

  it('picking the chosen product again keeps it; only the explicit clear control empties the field', async () => {
    const onChange = vi.fn();
    render(<Harness clearable onChange={onChange} />);
    open();
    fireEvent.click(await screen.findByRole('option', { name: /Folia stretch/ }));
    expect(trigger().textContent).toContain('Folia stretch');
    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({ id: 'fol' }));

    open();
    fireEvent.click(await screen.findByRole('option', { name: /Folia stretch/ })); // the same one again
    expect(trigger().textContent).toContain('Folia stretch');
    expect(onChange).not.toHaveBeenCalledWith(null);

    fireEvent.click(screen.getByRole('button', { name: 'Wyczyść wybór towaru' }));
    expect(onChange).toHaveBeenLastCalledWith(null);
    expect(screen.queryByRole('button', { name: 'Wyczyść wybór towaru' })).toBeNull();
  });

  it('has no clear control unless the field is optional', async () => {
    render(<Harness />);
    open();
    fireEvent.click(await screen.findByRole('option', { name: /Folia stretch/ }));
    expect(screen.queryByRole('button', { name: 'Wyczyść wybór towaru' })).toBeNull();
  });
});
