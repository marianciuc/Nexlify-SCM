import { cleanup, fireEvent, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { ApiError } from '@/api/http';
import { salesOrderFixtures } from '@/api/trade';
import { documentFixtures } from '@/api/warehouse/documents';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { orderWrapper as wrapper, signIn } from '../orders/order-test-utils';
import { useTradeError } from '../trade-errors';

import { NEW_ORDER, SalesOrderScreen } from './SalesOrderScreen';

// The screens are driven through Radix selects (pickers); on a loaded CI host the default 5 s is too tight.
vi.setConfig({ testTimeout: 20_000 });

const navigate = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));
vi.mock('@/components/navigation/BackLink', () => ({
  BackLink: ({ children }: { children: React.ReactNode }) => <a href='/back'>{children}</a>,
}));
vi.mock('@/components/navigation/crumb-label', () => ({ useCrumbLabel: () => undefined }));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  navigate.mockReset();
  signIn(['COMPANY_ADMIN']);
});
afterEach(cleanup);

const NOWAK = /Hurtownia Bracia Nowak/;
const FOLIA = 'Folia stretch 23 µm, 500 mm, 2,4 kg';
const TASMA = 'Taśma pakowa 48 mm × 66 m, brązowa';

const table = () => screen.getByRole('table', { name: 'Pozycje zamówienia' });
const rowOf = (name: string) => within(table()).getByText(name).closest('tr') as HTMLElement;
const priceInput = (name: string) => screen.getByRole('textbox', { name: `Cena netto: ${name}` }) as HTMLInputElement;

async function pickCustomer() {
  fireEvent.click(screen.getByRole('combobox', { name: 'Klient' }));
  fireEvent.click(await screen.findByRole('option', { name: NOWAK }));
}
async function addProduct(name: RegExp | string) {
  fireEvent.click(screen.getByRole('combobox', { name: 'Dodaj towar' }));
  fireEvent.click(await screen.findByRole('option', { name }));
}

describe('SalesOrderScreen (SCR-T07)', () => {
  it('priceAppearsWithSourceBadgeAfterPickingProduct', async () => {
    render(<SalesOrderScreen orderId={NEW_ORDER} />, { wrapper });
    await pickCustomer();
    await addProduct(/Folia stretch/);
    await waitFor(() => expect(priceInput(FOLIA).value).toBe('15,90'));
    expect(within(rowOf(FOLIA)).getByText('Cena indywidualna')).toBeTruthy();

    // a list price carries the customer's 3 % discount already: the badge says where it came from and the hint says so
    await addProduct(/Taśma pakowa/);
    await waitFor(() => expect(priceInput(TASMA).value).toBe('2,328'));
    expect(within(rowOf(TASMA)).getByText('Cennik')).toBeTruthy();
    expect(within(rowOf(TASMA)).getByText('zawiera rabat klienta 3 %')).toBeTruthy();
    expect(within(rowOf(FOLIA)).queryByText(/zawiera rabat klienta/)).toBeNull();
  });

  it('editingPriceSwitchesSourceToManual', async () => {
    render(<SalesOrderScreen orderId={NEW_ORDER} />, { wrapper });
    await pickCustomer();
    await addProduct(/Folia stretch/);
    await waitFor(() => expect(priceInput(FOLIA).value).toBe('15,90'));

    fireEvent.change(priceInput(FOLIA), { target: { value: '14,5' } });
    expect(within(rowOf(FOLIA)).getByText('Ręczna')).toBeTruthy();
    expect(within(rowOf(FOLIA)).queryByText('Cena indywidualna')).toBeNull();

    // a new quantity re-resolves the other lines but never overwrites a hand-typed price
    // (fake timers: the 250 ms debounce and the fixture latency run on the test clock, not on the wall clock)
    vi.useFakeTimers();
    try {
      fireEvent.change(screen.getByRole('textbox', { name: `Ilość: ${FOLIA}` }), { target: { value: '5' } });
      await vi.advanceTimersByTimeAsync(2000);
    } finally {
      vi.useRealTimers();
    }
    expect(priceInput(FOLIA).value).toBe('14,5');
    expect(within(rowOf(FOLIA)).getByText('Ręczna')).toBeTruthy();
  });

  it('shortageBadgeShownWhenAvailabilityAfterOthersBelowQuantity', async () => {
    render(<SalesOrderScreen orderId='so-1' />, { wrapper });
    await screen.findByText('ZS/2026/11/0003');
    // Taśma: 300 ordered, 60 on hand; Folia: 120 ordered, 400 on hand
    expect(within(rowOf(TASMA)).getByText('Brak towaru')).toBeTruthy();
    expect(within(rowOf(TASMA)).getByText('Dostępne teraz: 60')).toBeTruthy();
    expect(within(rowOf(FOLIA)).queryByText('Brak towaru')).toBeNull();
    expect(screen.getByText(/zamówienie nie rezerwuje towaru/)).toBeTruthy();
  });

  it('hides availability once the order is closed', async () => {
    render(<SalesOrderScreen orderId='so-2' />, { wrapper });
    await screen.findByText('ZS/2026/11/0001');
    expect(within(table()).queryByText('Dostępność')).toBeNull();
    expect(screen.queryByText(/nie rezerwuje towaru/)).toBeNull();
  });

  it('marginShownOnlyWhenCostFieldsPresent', async () => {
    render(<SalesOrderScreen orderId='so-1' />, { wrapper });
    await screen.findByText('ZS/2026/11/0003');
    expect(within(table()).getByText('Marża')).toBeTruthy();
    expect(within(rowOf(FOLIA)).getByText('22 %')).toBeTruthy();
    cleanup();

    // a role that sees prices but not cost gets the order without cost keys: no margin column
    signIn(['PURCHASER']);
    render(<SalesOrderScreen orderId='so-1' />, { wrapper });
    await screen.findByText('ZS/2026/11/0003');
    expect(within(table()).getByText('Cena netto')).toBeTruthy();
    expect(within(table()).queryByText('Marża')).toBeNull();
  });

  it('flags a price typed below cost on a draft line', async () => {
    render(<SalesOrderScreen orderId='so-draft' />, { wrapper });
    await waitFor(() => expect(priceInput('Karton klapowy 600×400×400 mm, 5-warstwowy').value).toBe('4,75'));
    expect(screen.queryByText('Poniżej kosztu')).toBeNull();
    fireEvent.change(priceInput('Karton klapowy 600×400×400 mm, 5-warstwowy'), { target: { value: '2' } });
    expect(screen.getByText('Poniżej kosztu')).toBeTruthy();
  });

  it('operatorViewRendersNoPriceColumns', async () => {
    signIn(['WAREHOUSE_OPERATOR']);
    render(<SalesOrderScreen orderId='so-1' />, { wrapper });
    await screen.findByText('ZS/2026/11/0003');
    const headers = within(table()).getAllByRole('columnheader').map(h => h.textContent);
    expect(headers).toEqual(expect.arrayContaining(['Towar', 'Ilość', 'Dostępność']));
    for (const price of ['Cena netto', 'Rabat', 'Wartość netto', 'Marża']) expect(headers).not.toContain(price);
    expect(screen.queryByText('Podsumowanie')).toBeNull();
    expect(document.body.textContent).not.toMatch(/zł|0,00/);
    expect(screen.getByText('Potwierdzone')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Wydaj' })).toBeTruthy();
  });

  it('confirmedOrderIsReadOnlyAndShowsIssueButtonForWarehouseRoles', async () => {
    signIn(['WAREHOUSE_SUPERVISOR']);
    render(<SalesOrderScreen orderId='so-1' />, { wrapper });
    await screen.findByText('ZS/2026/11/0003');
    // read-only: no inputs, no save / confirm
    expect(screen.queryByRole('textbox', { name: /^Ilość/ })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Zapisz szkic' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Zatwierdź' })).toBeNull();
    expect((screen.getByRole('button', { name: 'Wydaj' }) as HTMLButtonElement).disabled).toBe(false);
    expect(screen.getByRole('button', { name: 'Anuluj' })).toBeTruthy();
    cleanup();

    // a sole company admin has no warehouse role: the button is there, disabled, and says why
    signIn(['COMPANY_ADMIN']);
    render(<SalesOrderScreen orderId='so-1' />, { wrapper });
    await screen.findByText('ZS/2026/11/0003');
    expect((screen.getByRole('button', { name: 'Wydaj' }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.focus(screen.getByTestId('disabled-reason'));
    expect((await screen.findAllByText(/wymaga roli magazynowej/)).length).toBeGreaterThan(0);
  });

  it('cancelExplainsAdvances', async () => {
    // a confirmed order cancels; with live advances the button is disabled and the hint says what to do instead
    const before = render(<SalesOrderScreen orderId='so-1' />, { wrapper });
    await screen.findByText('ZS/2026/11/0003');
    expect((screen.getByRole('button', { name: 'Anuluj' }) as HTMLButtonElement).disabled).toBe(false);
    expect(screen.queryByTestId('cancel-blocked-by-advances')).toBeNull();
    before.unmount();

    salesOrderFixtures.update(o => o.id === 'so-1', o => ({ ...o, advanceGross: 615 }));
    render(<SalesOrderScreen orderId='so-1' />, { wrapper });
    await screen.findByText('ZS/2026/11/0003');
    expect((screen.getByRole('button', { name: 'Anuluj' }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.focus(screen.getByTestId('cancel-blocked-by-advances'));
    const hint = await screen.findAllByText(/Skoryguj faktury zaliczkowe do zera lub je anuluj/);
    expect(hint.length).toBeGreaterThan(0);
    // the same words answer the server's 409, never its code
    const { result } = renderHook(() => useTradeError());
    const copy = result.current(new ApiError({ status: 409, code: 'SALES_ORDER_HAS_ADVANCES', detail: 'x' }));
    expect(copy.title).toBe('Nie można anulować zamówienia z zaliczkami');
    expect(copy.description).toMatch(/Skoryguj faktury zaliczkowe do zera lub je anuluj/);
    expect(copy.description).not.toContain('SALES_ORDER_HAS_ADVANCES');
  });

  it('issueNavigatesToDraftDocument', async () => {
    signIn(['WAREHOUSE_SUPERVISOR']);
    render(<SalesOrderScreen orderId='so-1' />, { wrapper });
    await screen.findByText('ZS/2026/11/0003');
    fireEvent.click(screen.getByRole('button', { name: 'Wydaj' }));

    await waitFor(() => expect(navigate).toHaveBeenCalledTimes(1));
    const target = navigate.mock.calls[0]![0] as { to: string; search: { type: string; draft: string } };
    expect(target.to).toBe('/supplier/inventory/documents/new');
    expect(target.search.type).toBe('WZ');
    // the document it points at exists, is a WZ draft and belongs to the order
    const doc = documentFixtures.find(d => d.id === target.search.draft)!;
    expect(doc).toMatchObject({ type: 'WZ', status: 'DRAFT', salesOrderId: 'so-1' });
    expect(salesOrderFixtures.find(o => o.id === 'so-1')!.documents.map(d => d.id)).toContain(doc.id);
  });

  it('issueDisabledWhileDraftDocumentOpen', async () => {
    signIn(['WAREHOUSE_SUPERVISOR']);
    salesOrderFixtures.update(
      o => o.id === 'so-1',
      o => ({ ...o, documents: [{ id: 'wz-open', number: null, type: 'WZ', status: 'DRAFT' }] })
    );
    render(<SalesOrderScreen orderId='so-1' />, { wrapper });
    await screen.findByText('ZS/2026/11/0003');
    expect((screen.getByRole('button', { name: 'Wydaj' }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole('button', { name: 'Anuluj' }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.focus(screen.getAllByTestId('disabled-reason')[0]!);
    expect((await screen.findAllByText(/otwarty szkic WZ/)).length).toBeGreaterThan(0);
    fireEvent.click(screen.getByRole('button', { name: 'Wydaj' }));
    expect(navigate).not.toHaveBeenCalled();
  });

  it('shows the server message when a line has no price at confirmation', async () => {
    render(<SalesOrderScreen orderId={NEW_ORDER} />, { wrapper });
    await pickCustomer();
    fireEvent.click(screen.getByRole('combobox', { name: 'Magazyn' }));
    fireEvent.click(await screen.findByRole('option', { name: /SZC1/ }));
    await addProduct(/ChemPol/);
    await waitFor(() => expect(within(rowOf('Środek czyszczący ChemPol Pro 5 l')).getByText('Brak ceny')).toBeTruthy());

    fireEvent.click(screen.getByRole('button', { name: 'Zatwierdź' }));
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toContain('Pozycja nie ma ceny');
    expect(alert.textContent).toContain('Line 1 has no price');
  });
});
