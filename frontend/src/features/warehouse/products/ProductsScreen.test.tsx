import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import {
  cleanup,
  fireEvent,
  render,
  renderHook,
  screen,
  waitFor,
  within,
} from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { subscriptionFixtures } from '@/api/company';
import { resetAllFixtures } from '@/api/fixture-store';
import { productFixtures, usePublishProductMutation } from '@/api/warehouse/products';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { ProductCardScreen } from './ProductCardScreen';
import { ProductsScreen } from './ProductsScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => (
    <a href={to}>{children}</a>
  ),
}));
vi.mock('@/components/navigation/BackLink', () => ({
  BackLink: ({ children }: { children: React.ReactNode }) => <a href='/back'>{children}</a>,
}));
vi.mock('@/components/navigation/crumb-label', () => ({ useCrumbLabel: () => undefined }));
// `?dialog=` needs a router; the dialogs themselves are what is under test.
vi.mock('@/components/overlays/useUrlDialog', async () => {
  const react = await import('react');
  return {
    useUrlDialog: () => {
      const [open, setOpen] = react.useState(false);
      return {
        open,
        openDialog: () => setOpen(true),
        closeDialog: () => setOpen(false),
        onOpenChange: setOpen,
      };
    },
  };
});

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

const signIn = (roles: string[]) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles },
  });

const FOLIA = 'Folia stretch 23 µm, 500 mm, 2,4 kg';
const TASMA = 'Taśma pakowa 48 mm × 66 m, brązowa';
const KARTON = 'Karton klapowy 600×400×400 mm, 5-warstwowy';

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  signIn(['COMPANY_ADMIN']);
});
afterEach(cleanup);

/** DataTable also renders a stacked mobile list; the desktop table is the one asserted on. */
const table = () => screen.getByRole('table', { name: 'Lista towarów' });
const inTable = (name: string) => within(table()).getByText(name);
const rowOf = (name: string) => inTable(name).closest('tr') as HTMLElement;

async function openRowMenu(name: string) {
  const row = await waitFor(() => rowOf(name));
  fireEvent.keyDown(within(row).getByRole('button', { name: 'Akcje wiersza' }), { key: 'Enter' });
}

describe('ProductsScreen (SCR-320)', () => {
  it('lists products and filters by search text', async () => {
    render(<ProductsScreen />, { wrapper });
    await waitFor(() => expect(inTable(FOLIA)).toBeTruthy());
    expect(inTable(TASMA)).toBeTruthy();

    fireEvent.change(screen.getByPlaceholderText('Szukaj po nazwie, SKU lub GTIN'), {
      target: { value: 'tasma-48' },
    });
    await waitFor(() => expect(within(table()).queryByText(FOLIA)).toBeNull());
    expect(inTable(TASMA)).toBeTruthy();
  });

  it('opens the create dialog and shows the new product without a GTIN', async () => {
    render(<ProductsScreen />, { wrapper });
    await waitFor(() => expect(inTable(FOLIA)).toBeTruthy());
    fireEvent.click(screen.getByRole('button', { name: /Dodaj towar/ }));

    const dialog = await screen.findByRole('dialog', { name: 'Nowy towar' });
    fireEvent.change(within(dialog).getByRole('textbox', { name: /^SKU/ }), {
      target: { value: 'wor-30' },
    });
    fireEvent.change(within(dialog).getByRole('textbox', { name: /^Nazwa/ }), {
      target: { value: 'Worek foliowy 30 l' },
    });
    fireEvent.click(within(dialog).getByRole('button', { name: /Zapisz towar/ }));

    const row = await waitFor(() => rowOf('Worek foliowy 30 l'));
    expect(within(row).getByText('WOR-30')).toBeTruthy();
    const [, , gtinCell] = within(row).getAllByRole('cell');
    expect(gtinCell?.textContent).toBe('—');
    expect(productFixtures.find(p => p.sku === 'WOR-30')?.gtin).toBeNull();
  }, 20_000);

  it('shows "Wystaw na rynku" only when MARKET is enabled and the product is unpublished', async () => {
    render(<ProductsScreen />, { wrapper });
    // published product (Folia): no publish action
    await openRowMenu(FOLIA);
    expect(await screen.findByRole('menuitem', { name: 'Otwórz kartę' })).toBeTruthy();
    expect(screen.queryByRole('menuitem', { name: 'Wystaw na rynku' })).toBeNull();
    fireEvent.keyDown(document.activeElement ?? document.body, { key: 'Escape' });
    cleanup();

    // unpublished product (Karton), MARKET on
    render(<ProductsScreen />, { wrapper });
    await openRowMenu(KARTON);
    expect(await screen.findByRole('menuitem', { name: 'Wystaw na rynku' })).toBeTruthy();
    cleanup();

    // unpublished product, MARKET off
    subscriptionFixtures.update(
      () => true,
      s => ({ ...s, modules: [] })
    );
    render(<ProductsScreen />, { wrapper });
    await openRowMenu(KARTON);
    expect(await screen.findByRole('menuitem', { name: 'Otwórz kartę' })).toBeTruthy();
    expect(screen.queryByRole('menuitem', { name: 'Wystaw na rynku' })).toBeNull();
  });

  it('maps PRODUCT_SKU_EXISTS to the sku field error', async () => {
    render(<ProductsScreen />, { wrapper });
    await waitFor(() => expect(inTable(FOLIA)).toBeTruthy());
    fireEvent.click(screen.getByRole('button', { name: /Dodaj towar/ }));
    const dialog = await screen.findByRole('dialog', { name: 'Nowy towar' });
    fireEvent.change(within(dialog).getByRole('textbox', { name: /^SKU/ }), {
      target: { value: 'tasma-48' },
    });
    fireEvent.change(within(dialog).getByRole('textbox', { name: /^Nazwa/ }), {
      target: { value: 'Inna taśma' },
    });
    fireEvent.click(within(dialog).getByRole('button', { name: /Zapisz towar/ }));

    const sku = within(dialog).getByRole('textbox', { name: /^SKU/ });
    await waitFor(() => expect(sku.getAttribute('aria-invalid')).toBe('true'));
    expect(within(dialog).getByText('SKU TASMA-48 jest już używane')).toBeTruthy();
    // a field error, not an operation banner above the form
    expect(within(dialog).queryByText('SKU jest już używane')).toBeNull();
  });

  it('with no products at all offers adding the first one', async () => {
    productFixtures.set([]);
    render(<ProductsScreen />, { wrapper });
    expect(
      (await screen.findAllByText('Nie dodano jeszcze żadnego towaru')).length
    ).toBeGreaterThan(0);
    expect(screen.getAllByRole('button', { name: /Dodaj pierwszy towar/ }).length).toBeGreaterThan(
      0
    );
  });

  /** Picks a category in the open product dialog (Radix Select needs the keyboard in jsdom). */
  async function chooseCategory(dialog: HTMLElement, name: string) {
    fireEvent.keyDown(within(dialog).getByRole('combobox', { name: 'Kategoria' }), {
      key: 'Enter',
    });
    fireEvent.click(await screen.findByRole('option', { name }));
  }

  it('disables "Wystaw na rynku" for a product without category, says why, and enables it once the category is saved', async () => {
    render(<ProductsScreen />, { wrapper });
    await openRowMenu(KARTON);
    const publish = await screen.findByRole('menuitem', { name: 'Wystaw na rynku' });
    expect(publish.getAttribute('aria-disabled')).toBe('true');
    // the hint is the way to the edit dialog
    fireEvent.click(
      await screen.findByRole('menuitem', {
        name: 'Uzupełnij kategorię, aby wystawić towar na rynku',
      })
    );

    const dialog = await screen.findByRole('dialog', { name: 'Towar' });
    await chooseCategory(dialog, 'Opakowania › Folie');
    fireEvent.click(within(dialog).getByRole('button', { name: /Zapisz towar/ }));
    await waitFor(() =>
      expect(productFixtures.find(p => p.sku === 'KART-600')?.categoryId).toBe('cat-pack-film')
    );
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Towar' })).toBeNull());

    await openRowMenu(KARTON);
    const enabled = await screen.findByRole('menuitem', { name: 'Wystaw na rynku' });
    expect(enabled.getAttribute('aria-disabled')).not.toBe('true');
    expect(screen.queryByRole('menuitem', { name: /^Uzupełnij/ })).toBeNull();
  });

  it('asks for the GTIN of a product that has none', async () => {
    render(<ProductsScreen />, { wrapper });
    await openRowMenu('Rękawice nitrylowe M, 100 szt.');
    expect(
      (await screen.findByRole('menuitem', { name: 'Wystaw na rynku' })).getAttribute(
        'aria-disabled'
      )
    ).toBe('true');
    expect(
      await screen.findByRole('menuitem', { name: 'Uzupełnij GTIN, aby wystawić towar na rynku' })
    ).toBeTruthy();
  });

  it('the fixture publish handler rejects a product without GTIN or category like the backend (400)', async () => {
    const client = new QueryClient({ defaultOptions: { mutations: { retry: false } } });
    const { result } = renderHook(() => usePublishProductMutation(), {
      wrapper: ({ children }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
      ),
    });
    await expect(
      result.current.mutateAsync({ productId: 'prd-karton', netPrice: '5.00' })
    ).rejects.toMatchObject({
      status: 400,
    });
    await expect(
      result.current.mutateAsync({ productId: 'prd-rekawice', netPrice: '5.00' })
    ).rejects.toMatchObject({
      status: 400,
    });
    await expect(
      result.current.mutateAsync({ productId: 'prd-chempol', netPrice: '5.00' })
    ).resolves.toBeTruthy();
  });

  it('editing only the name sends every loaded field back unchanged, category included', async () => {
    productFixtures.update(
      p => p.sku === 'KART-600',
      p => ({
        ...p,
        categoryId: 'cat-pack-tape',
        brand: 'KartPol',
        groupName: 'Kartony',
        grossWeightKg: 1.25,
        minShelfDays: 0,
        dimensionsMm: '600×400×400',
        vatRate: '8',
        batchPolicy: 'FIFO',
      })
    );
    const before = productFixtures.find(p => p.sku === 'KART-600')!;
    render(<ProductsScreen />, { wrapper });
    await openRowMenu(KARTON);
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Edytuj towar' }));
    const dialog = await screen.findByRole('dialog', { name: 'Towar' });
    fireEvent.change(within(dialog).getByRole('textbox', { name: /^Nazwa/ }), {
      target: { value: 'Karton klapowy (nowa nazwa)' },
    });
    fireEvent.click(within(dialog).getByRole('button', { name: /Zapisz towar/ }));

    await waitFor(() =>
      expect(productFixtures.find(p => p.sku === 'KART-600')?.name).toBe(
        'Karton klapowy (nowa nazwa)'
      )
    );
    expect(productFixtures.find(p => p.sku === 'KART-600')).toEqual({
      ...before,
      name: 'Karton klapowy (nowa nazwa)',
    });
  });

  it('on the card: publish is disabled with the hint, and the hint button opens the edit dialog', async () => {
    render(<ProductCardScreen productId='prd-karton' />, { wrapper });
    const publish = await screen.findByRole('button', { name: 'Wystaw na rynku' });
    expect((publish as HTMLButtonElement).disabled).toBe(true);
    expect(screen.getByText('Uzupełnij kategorię, aby wystawić towar na rynku')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Uzupełnij dane towaru' }));
    expect(await screen.findByRole('dialog', { name: 'Towar' })).toBeTruthy();
  });
});

describe('product screens follow the role matrix of the products API', () => {
  it('an operator may add a product but gets no edit or archive in the row menu', async () => {
    signIn(['WAREHOUSE_OPERATOR']);
    render(<ProductsScreen />, { wrapper });
    await waitFor(() => expect(inTable(FOLIA)).toBeTruthy());
    expect(screen.getByRole('button', { name: /Dodaj towar/ })).toBeTruthy();
    await openRowMenu(FOLIA);
    expect(await screen.findByRole('menuitem', { name: 'Otwórz kartę' })).toBeTruthy();
    expect(screen.queryByRole('menuitem', { name: 'Edytuj towar' })).toBeNull();
    expect(screen.queryByRole('menuitem', { name: 'Archiwizuj' })).toBeNull();
  });

  it('a sales manager and a finance user read the list: no add button, no edit', async () => {
    for (const role of ['SALES_MANAGER', 'COMPANY_FINANCE']) {
      signIn([role]);
      const view = render(<ProductsScreen />, { wrapper });
      await waitFor(() => expect(inTable(FOLIA)).toBeTruthy());
      expect(screen.queryByRole('button', { name: /Dodaj towar/ }), role).toBeNull();
      await openRowMenu(FOLIA);
      expect(screen.queryByRole('menuitem', { name: 'Edytuj towar' }), role).toBeNull();
      view.unmount();
    }
  });

  it('a supervisor restores an archived product from the row menu', async () => {
    signIn(['WAREHOUSE_SUPERVISOR']);
    productFixtures.update(p => p.name === KARTON, p => ({ ...p, status: 'ARCHIVED' }));
    render(<ProductsScreen />, { wrapper });
    fireEvent.keyDown(await screen.findByRole('button', { name: /Status/ }), { key: 'Enter' });
    fireEvent.click(await screen.findByRole('menuitemcheckbox', { name: /archiw/i }));
    await screen.findAllByText(KARTON, undefined, { timeout: 3000 });
    fireEvent.keyDown(document.activeElement ?? document.body, { key: 'Escape' });
    await openRowMenu(KARTON);
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Przywróć' }));
    await waitFor(() => expect(productFixtures.find(p => p.name === KARTON)?.status).toBe('ACTIVE'));
  });
});
