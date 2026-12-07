import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { purchaseOrderFixtures } from '@/api/trade';
import { documentFixtures } from '@/api/warehouse/documents';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { orderWrapper as wrapper, signIn } from '../orders/order-test-utils';

import { NEW_PURCHASE_ORDER, PurchaseOrderScreen } from './PurchaseOrderScreen';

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

const FOLIA = 'Folia stretch 23 µm, 500 mm, 2,4 kg';
const TASMA = 'Taśma pakowa 48 mm × 66 m, brązowa';
const table = () => screen.getByRole('table', { name: 'Pozycje zamówienia' });
const rowOf = (name: string) => within(table()).getByText(name).closest('tr') as HTMLElement;
const button = (name: string) => screen.queryByRole('button', { name }) as HTMLButtonElement | null;

describe('PurchaseOrderScreen (SCR-T09)', () => {
  it('defaultPriceComesFromServer', async () => {
    render(<PurchaseOrderScreen orderId={NEW_PURCHASE_ORDER} />, { wrapper });
    fireEvent.click(screen.getByRole('combobox', { name: 'Dostawca' }));
    fireEvent.click(await screen.findByRole('option', { name: /Stretch-Pol/ }));
    fireEvent.click(screen.getByRole('combobox', { name: 'Magazyn' }));
    fireEvent.click(await screen.findByRole('option', { name: /SZC1/ }));
    fireEvent.click(screen.getByRole('combobox', { name: 'Dodaj towar' }));
    fireEvent.click(await screen.findByRole('option', { name: /Folia stretch/ }));

    // nothing typed: the price field is empty until the server proposes the last purchase price
    const price = () => screen.getByRole('textbox', { name: `Cena netto: ${FOLIA}` }) as HTMLInputElement;
    expect(price().value).toBe('');
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz szkic' }));
    await waitFor(() => expect(price().value).toBe('12,40'));
    expect(purchaseOrderFixtures.all()[0]!.lines[0]!.netPrice).toBe(12.4);
  });

  it('overReceivedIsShown', async () => {
    render(<PurchaseOrderScreen orderId='po-1' />, { wrapper });
    await screen.findByText('ZD/2026/11/0002');
    expect(within(rowOf(FOLIA)).getByText(/Nadwyżka: 20( |$)/)).toBeTruthy();
    expect(within(rowOf(FOLIA)).getByText('520')).toBeTruthy();
    expect(within(rowOf(TASMA)).queryByText(/Nadwyżka/)).toBeNull();
  });

  it('pdfButtonOnlyAfterSend', async () => {
    render(<PurchaseOrderScreen orderId='po-draft' />, { wrapper });
    await screen.findByRole('button', { name: 'Wyślij' });
    expect(button('PDF')).toBeNull();

    fireEvent.click(screen.getByRole('button', { name: 'Wyślij' }));
    await waitFor(() => expect(button('PDF')).toBeTruthy());
    expect(screen.getByText('Wysłane')).toBeTruthy();
    expect(button('Wyślij')).toBeNull();
    cleanup();

    // a numbered order, but a role without the PDF permission (it prints prices)
    signIn(['SALES_MANAGER']);
    render(<PurchaseOrderScreen orderId='po-1' />, { wrapper });
    await screen.findByText('ZD/2026/11/0002');
    expect(button('PDF')).toBeNull();
  });

  it('receiveNavigatesToDraftPz', async () => {
    signIn(['WAREHOUSE_SUPERVISOR']);
    render(<PurchaseOrderScreen orderId='po-1' />, { wrapper });
    await screen.findByText('ZD/2026/11/0002');
    fireEvent.click(screen.getByRole('button', { name: 'Przyjmij' }));

    await waitFor(() => expect(navigate).toHaveBeenCalledTimes(1));
    const target = navigate.mock.calls[0]![0] as { to: string; search: { type: string; draft: string } };
    expect(target.to).toBe('/supplier/inventory/documents/new');
    expect(target.search.type).toBe('PZ');
    expect(documentFixtures.find(d => d.id === target.search.draft)).toMatchObject({
      type: 'PZ',
      status: 'DRAFT',
      purchaseOrderId: 'po-1',
    });
  });

  it('keeps "Przyjmij" disabled while a PZ draft is open and for a role without a warehouse role', async () => {
    signIn(['WAREHOUSE_SUPERVISOR']);
    purchaseOrderFixtures.update(
      o => o.id === 'po-1',
      o => ({ ...o, documents: [{ id: 'pz-open', number: null, type: 'PZ', status: 'DRAFT' }] })
    );
    render(<PurchaseOrderScreen orderId='po-1' />, { wrapper });
    await screen.findByText('ZD/2026/11/0002');
    expect(button('Przyjmij')!.disabled).toBe(true);
    expect(button('Zamknij')!.disabled).toBe(true);
    cleanup();

    signIn(['PURCHASER']);
    render(<PurchaseOrderScreen orderId='po-1' />, { wrapper });
    await screen.findByText('ZD/2026/11/0002');
    expect(button('Przyjmij')!.disabled).toBe(true);
  });

  it('gives an operator quantities and received amounts but no price columns, and a numbered order no PDF', async () => {
    signIn(['WAREHOUSE_OPERATOR']);
    render(<PurchaseOrderScreen orderId='po-1' />, { wrapper });
    await screen.findByText('ZD/2026/11/0002');
    const headers = within(table()).getAllByRole('columnheader').map(h => h.textContent);
    expect(headers).toEqual(expect.arrayContaining(['Ilość', 'Przyjęto']));
    expect(headers).not.toContain('Cena netto');
    expect(screen.queryByText('Podsumowanie')).toBeNull();
    expect(button('PDF')).toBeNull();
    expect(button('Przyjmij')!.disabled).toBe(false);
    expect(document.body.textContent).not.toMatch(/zł/);
  });
});
