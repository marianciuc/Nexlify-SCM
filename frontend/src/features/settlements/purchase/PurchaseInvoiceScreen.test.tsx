import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { AllocationView, OpenItemView, PurchaseInvoiceView } from '@/api/billing/settlements-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { json, signIn, type Call } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { PurchaseInvoiceScreen } from './PurchaseInvoiceScreen';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));
vi.mock('@/components/navigation/BackLink', () => ({ BackLink: ({ children }: { children: React.ReactNode }) => <a href='/back'>{children}</a> }));
vi.mock('@/components/navigation/crumb-label', () => ({ useCrumbLabel: () => undefined }));
vi.mock('@/features/trade/counterparties/CounterpartyPicker', () => ({
  CounterpartyPicker: ({ value, disabled }: { value: string | null; disabled?: boolean }) => <span data-testid='picker' data-disabled={String(Boolean(disabled))}>{value}</span>,
}));
vi.mock('@/components/forms/DatePicker', () => ({
  DatePicker: ({ value, onChange, 'aria-label': label, disabled }: { value?: Date; onChange: (d: Date | undefined) => void; 'aria-label'?: string; disabled?: boolean }) => (
    <input
      type='date'
      aria-label={label}
      disabled={disabled}
      value={value ? `${value.getFullYear()}-${String(value.getMonth() + 1).padStart(2, '0')}-${String(value.getDate()).padStart(2, '0')}` : ''}
      onChange={e => onChange(e.target.value ? new Date(`${e.target.value}T12:00:00`) : undefined)}
    />
  ),
}));

const allocation = (over: Partial<AllocationView> = {}): AllocationView => ({
  id: 'al-2', paymentId: 'pay-pb-2', paymentNumber: 'PB/2026/00002', paymentDate: '2026-11-25', paymentMethod: 'BANK_TRANSFER', targetType: 'PURCHASE_INVOICE', targetId: 'pi-118',
  targetNumber: 'DR/11/2026/118', amount: '1000.00', status: 'LIVE', origin: 'USER', createdAt: '2026-11-25T08:00:00Z', createdByEmail: 'anna@example.pl', releasedAt: null, releasedByEmail: null,
  releaseReason: null, actions: { canRelease: true }, targetKind: 'INVOICE', targetFaKind: null, ...over,
});
const invoice = (over: Partial<PurchaseInvoiceView> = {}): PurchaseInvoiceView => ({
  id: 'pi-118', kind: 'INVOICE', status: 'REGISTERED', number: 'DR/11/2026/118', ksefNumber: null, counterparty: { id: 'cp-rolny', name: 'Dostawca Rolny Sp. z o.o.', nip: '7010012345' },
  issueDate: '2026-11-05', receivedDate: '2026-11-06', dueDate: '2026-11-20', net: '4000.00', vat: '920.00', gross: '4920.00', adjustments: '0.00', payable: '4920.00', settled: '1000.00',
  open: '3920.00', paymentStatus: 'PARTIALLY_PAID', daysOverdue: 18, splitPayment: false, purchaseOrder: null, note: 'Nawóz', corrections: [], allocations: [allocation()], createdAt: '2026-11-06T08:00:00Z',
  createdByEmail: 'anna@example.pl', cancelledAt: null, cancelReason: null, actions: { canEdit: true, canEditAmounts: false, canCorrect: true, canCancel: true, canPay: true, canRefund: false }, ...over,
});
const OPEN_ITEM: OpenItemView = {
  side: 'PAYABLE', targetType: 'PURCHASE_INVOICE', id: 'pi-118', number: 'DR/11/2026/118', kind: 'INVOICE', faKind: null, counterpartyId: 'cp-rolny', counterpartyName: 'Dostawca Rolny Sp. z o.o.',
  issueDate: '2026-11-05', dueDate: '2026-11-20', payable: '4920.00', settled: '1000.00', open: '3920.00', paymentStatus: 'PARTIALLY_PAID', daysOverdue: 18, bucket: 'D1_30', interestEstimate: null, splitPayment: false,
};

let current: PurchaseInvoiceView = invoice();
let calls: Call[] = [];

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_ADMIN']);
  current = invoice();
  calls = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      calls.push({ url, method, body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null, headers: (init?.headers ?? {}) as Record<string, string> });
      if (url.includes('/finance-audit')) return json(200, { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 });
      if (url.includes('/settlements/open-items') && url.includes('side=RECEIVABLE')) return json(200, { content: [], page: 0, size: 100, totalElements: 0, totalPages: 0 });
      if (url.includes('/settlements/open-items')) return json(200, { content: [OPEN_ITEM], page: 0, size: 100, totalElements: 1, totalPages: 1 });
      if (url.includes('/cash-registers')) return json(200, []);
      if (url.includes('/purchase-invoices/pi-118')) return json(method === 'GET' ? 200 : 200, current);
      if (url.includes('/payment-journal') && method === 'POST') return json(201, { id: 'pay-new', number: 'PB/2026/00009' });
      return json(404, {});
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function show() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <PurchaseInvoiceScreen invoiceId='pi-118' />
    </QueryClientProvider>
  );
}
const loaded = () => screen.findByRole('heading', { level: 1, name: 'DR/11/2026/118' });
const flat = (el: HTMLElement) => el.textContent?.replace(/\s/g, '') ?? '';
const posted = () => calls.filter(c => c.method === 'POST');

describe('PurchaseInvoiceScreen (SCR-F08)', () => {
  it('showsAmountsDueAndPayment', async () => {
    current = invoice({
      corrections: [{ id: 'pk-1', number: 'KOR/11/2026/7', issueDate: '2026-11-25', gross: '-246.00', reason: 'Zwrot towaru', status: 'REGISTERED' }],
      adjustments: '-246.00', payable: '4674.00', open: '3674.00',
    });
    show();
    await loaded();
    const amounts = screen.getByTestId('purchase-amounts');
    expect(flat(amounts)).toContain('4000,00zł');
    expect(flat(amounts)).toContain('920,00zł');
    expect(flat(amounts)).toContain('4920,00zł');
    expect(flat(amounts)).toContain('−246,00zł');
    expect(flat(amounts)).toContain('4674,00zł');
    expect(flat(amounts)).toContain('3674,00zł');
    const details = screen.getByTestId('purchase-details');
    expect(flat(details)).toContain('20.11.2026');
    expect(flat(details)).toContain('18dnipoterminie');
    expect(flat(details)).toContain('Nawóz');
    const corrections = screen.getByRole('region', { name: 'Korekty' });
    expect(flat(corrections)).toContain('KOR/11/2026/7');
    expect(flat(corrections)).toContain('Zwrottowaru');
    expect(within(screen.getByTestId('purchase-allocations')).getByRole('link', { name: 'PB/2026/00002' }).getAttribute('href')).toBe('/supplier/inventory/finance/payments/pay-pb-2');
  });

  it('payOpensOutDialogWithOpenAmount', async () => {
    show();
    await loaded();
    fireEvent.click(screen.getByRole('button', { name: 'Zapłać' }));
    const dialog = await screen.findByRole('dialog', { name: 'Nowa wypłata' });
    expect((within(dialog).getByRole('textbox', { name: 'Kwota' }) as HTMLInputElement).value).toBe('3920.00');
    expect(within(dialog).getByTestId('picker').textContent).toBe('cp-rolny');
    const row = await within(dialog).findByTestId('alloc-pi-118');
    expect((within(row).getByRole('textbox') as HTMLInputElement).value).toBe('3920.00');

    fireEvent.click(within(dialog).getByRole('radio', { name: 'Przelew' }));
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zapisz wypłatę' }));
    await waitFor(() => expect(posted().some(c => c.url.includes('/payment-journal'))).toBe(true));
    const body = posted().find(c => c.url.includes('/payment-journal'))!.body!;
    expect(body).toMatchObject({
      direction: 'OUT', method: 'BANK_TRANSFER', purpose: 'COUNTERPARTY', counterpartyId: 'cp-rolny', amount: '3920.00',
      allocations: [{ targetType: 'PURCHASE_INVOICE', targetId: 'pi-118', amount: '3920.00' }],
    });
  });

  it('toRefundShowsDoZwrotuAndAnInRefundNotPay', async () => {
    current = invoice({
      adjustments: '-5920.00', payable: '-1000.00', settled: '0.00', open: '-1000.00', paymentStatus: 'TO_REFUND', allocations: [], daysOverdue: 0,
      actions: { canEdit: true, canEditAmounts: false, canCorrect: true, canCancel: true, canPay: false, canRefund: true },
    });
    show();
    await loaded();
    expect(screen.queryByRole('button', { name: 'Zapłać' })).toBeNull();
    const amounts = screen.getByTestId('purchase-amounts');
    expect(flat(amounts)).toContain('Dozwrotu1000,00zł');
    expect(flat(amounts)).not.toContain('Pozostało');
    fireEvent.click(screen.getByRole('button', { name: 'Przyjmij zwrot' }));
    const dialog = await screen.findByRole('dialog', { name: 'Nowa wpłata' });
    expect((within(dialog).getByRole('textbox', { name: 'Kwota' }) as HTMLInputElement).value).toBe('1000.00');
    const row = await within(dialog).findByTestId('fixed-row-pi-118');
    expect(row.textContent).toContain('DR/11/2026/118');
    fireEvent.click(within(dialog).getByRole('radio', { name: 'Przelew' }));
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zapisz wpłatę' }));
    await waitFor(() => expect(posted().some(c => c.url.includes('/payment-journal'))).toBe(true));
    expect(posted().find(c => c.url.includes('/payment-journal'))!.body).toMatchObject({
      direction: 'IN', method: 'BANK_TRANSFER', purpose: 'COUNTERPARTY', counterpartyId: 'cp-rolny', amount: '1000.00',
      allocations: [{ targetType: 'PURCHASE_INVOICE', targetId: 'pi-118', amount: '1000.00' }],
    });
  });

  it('noRefundForAnOpenInvoice', async () => {
    show();
    await loaded();
    expect(screen.queryByRole('button', { name: 'Przyjmij zwrot' })).toBeNull();
  });

  it('noPayWhenTheServerSaysSo', async () => {
    current = invoice({ open: '0.00', settled: '4920.00', paymentStatus: 'PAID', actions: { canEdit: true, canEditAmounts: false, canCorrect: true, canCancel: true, canPay: false, canRefund: false } });
    show();
    await loaded();
    expect(screen.queryByRole('button', { name: 'Zapłać' })).toBeNull();
    expect(screen.getByRole('button', { name: 'Korekta' })).toBeTruthy();
  });

  it('amountFieldsDisabledWithAllocations', async () => {
    show();
    await loaded();
    fireEvent.click(screen.getByRole('button', { name: 'Edytuj' }));
    const dialog = await screen.findByRole('dialog', { name: /Edytuj fakturę/ });
    for (const label of ['Netto', 'VAT', 'Brutto']) expect((within(dialog).getByRole('textbox', { name: label }) as HTMLInputElement).disabled).toBe(true);
    expect(within(dialog).getByText(/Kwoty zablokowane/)).toBeTruthy();
    expect((within(dialog).getByRole('textbox', { name: 'Numer faktury' }) as HTMLInputElement).disabled).toBe(false);
    expect(within(dialog).getByTestId('picker').getAttribute('data-disabled')).toBe('true');
    fireEvent.change(within(dialog).getByRole('textbox', { name: 'Numer faktury' }), { target: { value: 'DR/11/2026/118A' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zapisz zmiany' }));
    await waitFor(() => expect(posted().length + calls.filter(c => c.method === 'PUT').length).toBe(1));
    const put = calls.find(c => c.method === 'PUT')!;
    expect(put.url).toContain('/purchase-invoices/pi-118');
    expect(put.body).toMatchObject({ counterpartyId: 'cp-rolny', number: 'DR/11/2026/118A', net: '4000.00', vat: '920.00', gross: '4920.00', issueDate: '2026-11-05', dueDate: '2026-11-20' });
  });

  it('amountFieldsEnabledWhenTheServerAllows', async () => {
    current = invoice({ allocations: [], settled: '0.00', open: '4920.00', paymentStatus: 'UNPAID', actions: { canEdit: true, canEditAmounts: true, canCorrect: true, canCancel: true, canPay: true, canRefund: false } });
    show();
    await loaded();
    fireEvent.click(screen.getByRole('button', { name: 'Edytuj' }));
    const dialog = await screen.findByRole('dialog', { name: /Edytuj fakturę/ });
    for (const label of ['Netto', 'VAT', 'Brutto']) expect((within(dialog).getByRole('textbox', { name: label }) as HTMLInputElement).disabled).toBe(false);
    expect(within(dialog).queryByText(/Kwoty zablokowane/)).toBeNull();
  });

  it('purchaserSeesNoPayAndNoAllocations', async () => {
    signIn(['PURCHASER']);
    current = invoice({ allocations: [] });
    show();
    await loaded();
    expect(screen.queryByRole('button', { name: 'Zapłać' })).toBeNull();
    expect(screen.queryByTestId('purchase-allocations')).toBeNull();
    expect(screen.queryByText('Rozliczenia')).toBeNull();
    expect(screen.getByRole('button', { name: 'Korekta' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Edytuj' })).toBeTruthy();
    expect(calls.some(c => c.url.includes('/finance-audit'))).toBe(false);
    // even if the view carried allocations the purchaser does not see them
    cleanup();
    current = invoice();
    show();
    await loaded();
    expect(screen.queryByTestId('purchase-allocations')).toBeNull();
    expect(screen.queryByText('PB/2026/00002')).toBeNull();
  });

  it('cancelAsksForReasonAndSendsIt', async () => {
    show();
    await loaded();
    fireEvent.click(screen.getByRole('button', { name: 'Anuluj fakturę' }));
    const dialog = await screen.findByRole('dialog', { name: /Anulować fakturę DR\/11\/2026\/118/ });
    expect(within(dialog).getByText(/zwolnione/)).toBeTruthy();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Anuluj fakturę' }));
    expect(await within(dialog).findByText('Podaj powód.')).toBeTruthy();
    fireEvent.change(within(dialog).getByRole('textbox', { name: 'Powód' }), { target: { value: 'Błąd rejestracji' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Anuluj fakturę' }));
    await waitFor(() => expect(posted().some(c => c.url.includes('/purchase-invoices/pi-118/cancel'))).toBe(true));
    expect(posted().find(c => c.url.includes('/cancel'))!.body).toEqual({ reason: 'Błąd rejestracji' });
  });

  it('aCorrectionCanBeCancelledWithAReason', async () => {
    current = invoice({ corrections: [{ id: 'pk-1', number: 'KOR/11/2026/7', issueDate: '2026-11-25', gross: '-246.00', reason: 'Zwrot towaru', status: 'REGISTERED' }], adjustments: '-246.00' });
    show();
    await loaded();
    fireEvent.click(screen.getByRole('button', { name: 'Anuluj korektę KOR/11/2026/7' }));
    const dialog = await screen.findByRole('dialog', { name: /Anulować korektę KOR\/11\/2026\/7/ });
    fireEvent.change(within(dialog).getByRole('textbox', { name: 'Powód' }), { target: { value: 'Pomyłka' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Anuluj korektę' }));
    await waitFor(() => expect(posted().some(c => c.url.includes('/purchase-invoices/pk-1/cancel'))).toBe(true));
    expect(posted().find(c => c.url.includes('/cancel'))!.body).toEqual({ reason: 'Pomyłka' });
    expect(posted().some(c => c.url.includes('/purchase-invoices/pi-118/cancel'))).toBe(false);
  });

  it('cancelledInvoiceHasNoActions', async () => {
    current = invoice({ status: 'CANCELLED', paymentStatus: 'NOT_APPLICABLE', cancelledAt: '2026-11-30T08:00:00Z', cancelReason: 'Błąd rejestracji', actions: { canEdit: false, canEditAmounts: false, canCorrect: false, canCancel: false, canPay: false, canRefund: false } });
    show();
    await loaded();
    expect(screen.getByText(/Błąd rejestracji/)).toBeTruthy();
    for (const name of ['Zapłać', 'Korekta', 'Edytuj', 'Anuluj fakturę']) expect(screen.queryByRole('button', { name })).toBeNull();
  });
});
