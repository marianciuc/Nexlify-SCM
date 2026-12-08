import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { directInvoiceFixtures } from '@/api/billing';
import type { DirectInvoiceView, LineView } from '@/api/billing/direct-invoices-types';
import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { orderWrapper as wrapper, signIn } from '../orders/order-test-utils';

import { InvoiceScreen } from './InvoiceScreen';

vi.setConfig({ testTimeout: 20_000 });

const download = vi.hoisted(() => vi.fn());
const navigate = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
// as in a browser, not every refetch after a write answers in the same tick: the correction proposal comes last
vi.mock('@/api/fixture-store', async importOriginal => {
  const actual = await importOriginal<typeof import('@/api/fixture-store')>();
  const isProposal = (v: unknown) => typeof v === 'object' && v !== null && 'invoiceId' in v && 'changed' in v;
  return {
    ...actual,
    fixtureResponse: <T,>(value: T | (() => T)) => {
      const result = typeof value === 'function' ? (value as () => T)() : value;
      return actual.fixtureResponse(result, isProposal(result) ? 50 : 0);
    },
  };
});
vi.mock('@/api/billing/direct-invoices', async importOriginal => {
  const actual = await importOriginal<typeof import('@/api/billing/direct-invoices')>();
  return { ...actual, downloadInvoiceFile: download };
});
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
  Link: ({ children, to, ...rest }: { children: React.ReactNode; to: string }) => (
    <a href={to} {...rest}>
      {children}
    </a>
  ),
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
  download.mockReset();
  navigate.mockReset();
  signIn(['COMPANY_ADMIN']);
});
afterEach(() => cleanup());

const base = () => directInvoiceFixtures.all().find(i => i.id === 'inv-fv-1')!;
const add = (over: Partial<DirectInvoiceView>) => directInvoiceFixtures.upsert({ ...base(), ...over } as DirectInvoiceView, v => v.id);
const open = (id: string) => render(<InvoiceScreen invoiceId={id} />, { wrapper });
const noActions = { canCancel: false, canCorrect: false, canRetryKsef: false };

describe('InvoiceScreen (SCR-T12)', () => {
  it('acceptedShowsKsefNumberAndUpoDownload', async () => {
    open('inv-fv-1');
    expect(await screen.findByTestId('ksef-number')).toHaveProperty('textContent', '5260250274-20261110-AAAAAAAAAAAA-01');
    expect(screen.getByTestId('ksef-badge-ACCEPTED')).toBeTruthy();
    expect(screen.getByText(/Przyjęta w KSeF/, { selector: 'dt' })).toBeTruthy();
    const files = screen.getByTestId('invoice-files');
    fireEvent.click(within(files).getByRole('button', { name: 'Pobierz UPO' }));
    fireEvent.click(within(files).getByRole('button', { name: 'Pobierz XML (FA(3))' }));
    fireEvent.click(within(files).getByRole('button', { name: 'Pobierz PDF' }));
    await waitFor(() => expect(download.mock.calls).toEqual([['inv-fv-1', 'upo'], ['inv-fv-1', 'xml'], ['inv-fv-1', 'pdf']]));
    // an accepted invoice is corrected, not cancelled, and cannot be sent again
    expect(screen.getByRole('button', { name: 'Koryguj' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Anuluj' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Wyślij ponownie' })).toBeNull();
  });

  it('aNewCorrectionOpensItsCardEvenThoughTheOriginalCanNoLongerBeCorrected', async () => {
    // the server answers canCorrect=false for the original while the new correction waits for KSeF; the dialog
    // must outlive that refetch, or the success callback (the navigation) never runs
    open('inv-fv-1');
    fireEvent.click(await screen.findByRole('button', { name: 'Koryguj' }));
    const dialog = await screen.findByRole('dialog');
    const quantity = (await within(dialog).findByRole('textbox', { name: 'Ilość po korekcie: Folia stretch 23 µm' })) as HTMLInputElement;
    await waitFor(() => expect(quantity.value).toBe('90'));
    fireEvent.click(within(dialog).getByRole('button', { name: 'Wystaw korektę' }));
    await waitFor(() => expect(navigate).toHaveBeenCalledTimes(1));
    const created = directInvoiceFixtures.all().find(i => i.kind === 'DIRECT_CORRECTION' && i.correctsInvoiceId === 'inv-fv-1');
    expect(navigate).toHaveBeenCalledWith({ to: `/supplier/inventory/trade/invoices/${created?.id ?? 'none'}` });
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Koryguj' })).toBeNull());
  });

  it('rejectedShowsReasonRetryAndCancel', async () => {
    open('inv-zal-1');
    const problem = await screen.findByTestId('ksef-problem');
    expect(problem.textContent).toMatch(/KSeF nie odpowiedział w ciągu 24 godzin/);
    // the raw code is for support only: a tooltip, never the visible text
    expect(problem.getAttribute('title')).toContain('KSEF_UNREACHABLE');
    expect(problem.textContent).not.toContain('KSEF_UNREACHABLE');
    expect(screen.queryByRole('button', { name: 'Koryguj' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Pobierz UPO' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Anuluj' })).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Wyślij ponownie' }));
    await waitFor(() => expect(screen.getByTestId('ksef-badge-PENDING')).toBeTruthy());
    expect(screen.queryByRole('button', { name: 'Wyślij ponownie' })).toBeNull();
  });

  it('cancelAsksForConfirmation', async () => {
    open('inv-zal-1');
    fireEvent.click(await screen.findByRole('button', { name: 'Anuluj' }));
    const dialog = await screen.findByRole('alertdialog');
    expect(within(dialog).getByText('Anulować dokument FZ/2026/11/0001?')).toBeTruthy();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Anuluj dokument' }));
    await waitFor(() => expect(screen.getAllByText('Anulowana').length).toBeGreaterThan(0));
    expect(screen.queryByRole('button', { name: 'Anuluj' })).toBeNull();
  });

  it('cancelDialogWarnsAboutReleasedPayments', async () => {
    // paid in part: cancelling puts the assigned money back to the counterparty's unallocated payments
    add({ id: 'inv-part', number: 'FV/2026/12/00003', ksefStatus: 'NOT_APPLICABLE', ksefNumber: null, hasUpo: false, settled: '300.00', open: '1077.60', paymentStatus: 'PARTIALLY_PAID', actions: { ...noActions, canCancel: true } });
    open('inv-part');
    fireEvent.click(await screen.findByRole('button', { name: 'Anuluj' }));
    const dialog = await screen.findByRole('alertdialog');
    const warning = within(dialog).getByTestId('cancel-releases-payments');
    expect(warning.textContent).toMatch(/Przypisane płatności \(300,00\s*zł\) wrócą do nierozliczonych wpłat kontrahenta/);
    cleanup();

    // nothing assigned: nothing to warn about
    add({ id: 'inv-none', number: 'FV/2026/12/00004', ksefStatus: 'NOT_APPLICABLE', ksefNumber: null, hasUpo: false, settled: '0.00', open: '1377.60', paymentStatus: 'UNPAID', actions: { ...noActions, canCancel: true } });
    open('inv-none');
    fireEvent.click(await screen.findByRole('button', { name: 'Anuluj' }));
    const second = await screen.findByRole('alertdialog');
    expect(within(second).queryByTestId('cancel-releases-payments')).toBeNull();
    cleanup();

    // a negative assigned amount was paid out: nothing "returns"
    add({ id: 'inv-neg', number: 'FV/2026/12/00005', ksefStatus: 'NOT_APPLICABLE', ksefNumber: null, hasUpo: false, payable: '-100.00', settled: '-60.00', open: '-40.00', paymentStatus: 'TO_REFUND', actions: { ...noActions, canCancel: true } });
    open('inv-neg');
    fireEvent.click(await screen.findByRole('button', { name: 'Anuluj' }));
    expect(within(await screen.findByRole('alertdialog')).queryByTestId('cancel-releases-payments')).toBeNull();
  });

  it('showsThePaymentsBlockOfAnInvoiceWithItsStatus', async () => {
    open('inv-fv-1');
    const block = await screen.findByTestId('invoice-payments');
    expect(within(block).getByText('Opłacona')).toBeTruthy();
    cleanup();
    add({ id: 'inv-pro2', number: 'PRO/2026/12/0002', kind: 'PROFORMA', faKind: null, ksefStatus: 'NOT_APPLICABLE', ksefNumber: null, hasXml: false, hasUpo: false, lines: [], totals: [], advances: [], actions: noActions });
    open('inv-pro2');
    await screen.findByTestId('invoice-details');
    expect(screen.queryByTestId('invoice-payments')).toBeNull();
  });

  it('pendingHidesCancel', async () => {
    add({ id: 'inv-pending', number: 'FV/2026/12/00001', ksefStatus: 'PENDING', ksefNumber: null, hasUpo: false, actions: noActions });
    open('inv-pending');
    expect(await screen.findByTestId('ksef-badge-PENDING')).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Anuluj' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Koryguj' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Wyślij ponownie' })).toBeNull();
  });

  it('proformaHasNoXmlDownload', async () => {
    add({
      id: 'inv-pro', number: 'PRO/2026/12/0001', kind: 'PROFORMA', faKind: null, ksefStatus: 'NOT_APPLICABLE', ksefNumber: null,
      hasXml: false, hasUpo: false, lines: [], totals: [], advances: [], actions: { ...noActions, canCancel: true },
    });
    open('inv-pro');
    const files = await screen.findByTestId('invoice-files');
    expect(within(files).getByRole('button', { name: 'Pobierz PDF' })).toBeTruthy();
    expect(within(files).queryByRole('button', { name: /XML/ })).toBeNull();
    expect(within(files).queryByRole('button', { name: /UPO/ })).toBeNull();
    expect(screen.queryByTestId('invoice-ksef')).toBeNull();
    expect(screen.getByRole('button', { name: 'Anuluj' })).toBeTruthy();
  });

  it('showsAPolishErrorWhenADownloadFails', async () => {
    const { ApiError } = await import('@/api/http');
    download.mockRejectedValueOnce(new ApiError({ status: 404, code: 'INVOICE_UPO_NOT_AVAILABLE', detail: 'x' }));
    open('inv-fv-1');
    fireEvent.click(await screen.findByRole('button', { name: 'Pobierz UPO' }));
    expect(await screen.findByText('Brak UPO')).toBeTruthy();
  });

  it('correctionShowsBeforeAfterRows', async () => {
    const line = (over: Partial<LineView>): LineView => ({
      id: 'r1', lineNo: 1, salesOrderLineId: 'sol-prd-folia-1', sku: 'FOL-STR-23', name: 'Folia stretch 23 µm', quantity: '90', unit: 'szt',
      unitPriceNet: '16.2000', vatCode: '23', net: '1458.00', vat: '335.34', gross: '1793.34', beforeQuantity: '100', beforeUnitPriceNet: '16.2000',
      beforeVatCode: '23', beforeNet: '1620.00', correctsLineId: 'inv-fv-1-l1', ...over,
    });
    add({
      id: 'inv-kor', number: 'FK/2026/12/00001', kind: 'DIRECT_CORRECTION', faKind: 'KOR', correctsInvoiceId: 'inv-fv-1',
      correctsNumber: 'FV/2026/11/00101', reason: 'Zwrot 10 sztuk', net: '-162.00', vat: '-37.26', gross: '-199.26', advances: [], corrections: [],
      lines: [line({}), line({ id: 'r2', lineNo: 2, name: 'Stara stawka', vatCode: '8', beforeVatCode: '23', beforeQuantity: '2', quantity: '2', net: '10.00', beforeNet: '10.00' })],
      // an old correction that moved amounts between codes has no VAT / gross per rate
      totals: [
        { vatCode: '23', net: '-172.00', vat: null as unknown as string, gross: null as unknown as string },
        { vatCode: '8', net: '10.00', vat: '0.80', gross: '10.80' },
      ],
      hasUpo: false, actions: noActions,
    });
    open('inv-kor');
    expect(await screen.findByTestId('correction-before-r1')).toBeTruthy();
    const before = screen.getByTestId('correction-before-r1');
    const after = screen.getByTestId('correction-after-r1');
    expect(before.textContent).toContain('Przed korektą');
    expect(before.textContent).toMatch(/100/);
    expect(before.textContent).toMatch(/1\s?620,00/);
    expect(after.textContent).toContain('Po korekcie');
    expect(after.textContent).toMatch(/90/);
    expect(after.textContent).toMatch(/1\s?458,00/);
    // totals per rate are the stored difference; a missing VAT / gross is a dash, not a crash
    expect(within(screen.getByTestId('rate-23')).getAllByText('—')).toHaveLength(2);
    expect(within(screen.getByTestId('rate-8')).getByText(/10,80/)).toBeTruthy();
    expect(screen.getByText('Zwrot 10 sztuk')).toBeTruthy();
    expect(screen.getByTestId('corrects-link').getAttribute('href')).toBe('/supplier/inventory/trade/invoices/inv-fv-1');
    expect(screen.queryByRole('button', { name: 'Koryguj' })).toBeNull();
  });

  it('rozShowsDeductions', async () => {
    open('inv-fv-1');
    const deductions = await screen.findByTestId('invoice-deductions');
    expect(within(deductions).getByText('FZ/2026/11/0002').getAttribute('href')).toBe('/supplier/inventory/trade/invoices/inv-zal-2');
    expect(screen.getByText('Faktura rozliczeniowa', { selector: 'dd' })).toBeTruthy();
    expect(screen.getByTestId('order-link').getAttribute('href')).toBe('/supplier/inventory/trade/sales-orders/so-2');
  });

  it('rozLabelsTheValueOfTheDeliveryTheDeductionAndTheAmountDueNeverMixingThem', async () => {
    // backend: the rate rows hold the FULL delivered value (1992,60), the header gross is what is DUE (1377,60)
    open('inv-fv-1');
    const deductions = await screen.findByTestId('invoice-deductions');
    const row = (label: string) => within(deductions).getByText(label).closest('div')!;
    expect(row('Wartość dostawy (brutto)').textContent).toMatch(/1\s?992,60/);
    expect(row('Odliczone zaliczki (brutto)').textContent).toMatch(/615,00/);
    expect(row('Do zapłaty po odliczeniu').textContent).toMatch(/1\s?377,60/);
    expect(row('Do zapłaty po odliczeniu').textContent).not.toMatch(/1\s?992,60/);
    // the totals table of a settlement sums the rows: the value of the delivery, not the amount due
    const total = screen.getByTestId('invoice-total');
    expect(total.textContent).toContain('Razem (wartość dostawy)');
    expect(total.textContent).toMatch(/1\s?992,60/);
    expect(total.textContent).not.toMatch(/1\s?377,60/);
    expect(screen.getByText('Wartość dostawy według stawek VAT')).toBeTruthy();
  });

  it('aPlainInvoiceTotalIsTheHeaderAndShowsNoDeductions', async () => {
    add({ id: 'inv-plain', number: 'FV/2026/12/00009', faKind: 'VAT', advances: [], advanceDeductedGross: '0.00' });
    open('inv-plain');
    const total = await screen.findByTestId('invoice-total');
    expect(total.textContent).toContain('Razem');
    expect(total.textContent).not.toContain('wartość dostawy');
    expect(screen.queryByTestId('invoice-deductions')).toBeNull();
  });

  it('toleratesAnAnswerWithoutTheArrays', async () => {
    add({ id: 'inv-bare', number: 'FV/2026/12/00010', faKind: 'VAT', advances: undefined, corrections: undefined, totals: undefined, lines: undefined } as unknown as Partial<DirectInvoiceView>);
    open('inv-bare');
    expect(await screen.findByTestId('invoice-details')).toBeTruthy();
    expect(screen.getByText('Dokument nie ma pozycji.')).toBeTruthy();
  });

  it('showsNotFoundForAnUnknownId', async () => {
    open('nope');
    await waitFor(() => expect(screen.queryByTestId('invoice-details')).toBeNull());
    expect(await screen.findAllByText(/nie znaleziono|Nie znaleziono|nie istnieje/i)).not.toHaveLength(0);
  });
});
