import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { AllocationView, AuditEntryView, CashRegisterView, PaymentView } from '@/api/billing/settlements-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { json, signIn, type Call } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { PaymentScreen } from './PaymentScreen';

vi.setConfig({ testTimeout: 20_000 });
const download = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/billing/settlements', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/billing/settlements')>()),
  downloadSettlementFile: download,
}));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));
vi.mock('@/components/navigation/BackLink', () => ({ BackLink: ({ children }: { children: React.ReactNode }) => <a href='/back'>{children}</a> }));
vi.mock('@/components/navigation/crumb-label', () => ({ useCrumbLabel: () => undefined }));
vi.mock('@/components/forms/DatePicker', () => ({
  DatePicker: ({ value, onChange, 'aria-label': label }: { value?: Date; onChange: (d: Date | undefined) => void; 'aria-label'?: string }) => (
    <input
      type='date'
      aria-label={label}
      value={value ? `${value.getFullYear()}-${String(value.getMonth() + 1).padStart(2, '0')}-${String(value.getDate()).padStart(2, '0')}` : ''}
      onChange={e => onChange(e.target.value ? new Date(`${e.target.value}T12:00:00`) : undefined)}
    />
  ),
}));

const allocation = (over: Partial<AllocationView> = {}): AllocationView => ({
  id: 'al-1', paymentId: 'pay-pb-1', paymentNumber: 'PB/2026/00001', paymentDate: '2026-12-02', paymentMethod: 'BANK_TRANSFER', targetType: 'SALES_INVOICE', targetId: 'inv-1',
  targetNumber: 'FZ/2026/12/0001', amount: '1000.00', status: 'LIVE', origin: 'USER', createdAt: '2026-12-02T09:00:00Z', createdByEmail: 'anna@example.pl', releasedAt: null,
  releasedByEmail: null, releaseReason: null, actions: { canRelease: true }, targetKind: null, targetFaKind: null, ...over,
});
const transfer = (over: Partial<PaymentView> = {}): PaymentView => ({
  id: 'pay-pb-1', number: 'PB/2026/00001', direction: 'IN', method: 'BANK_TRANSFER', purpose: 'COUNTERPARTY', docType: null, status: 'POSTED', amount: '1000.00', allocated: '1000.00',
  unallocated: '0.00', date: '2026-12-02', register: null, counterparty: { id: 'cp-polnoc', name: 'Hurtownia Północ Sp. z o.o.', nip: '5842751079' }, partyName: null,
  description: 'Zaliczka do zamówienia', bankReference: 'PL61 1090 1014 0000 0712 1981 2874', splitPayment: false, warnings: [], reverses: null, reversedBy: null,
  createdAt: '2026-12-02T09:00:00Z', createdByEmail: 'anna@example.pl', cancelledAt: null, cancelledByEmail: null, cancelReason: null, allocations: [allocation()],
  actions: { canCancel: true, canStorno: false, canAllocate: false, canPrint: false }, ...over,
});
const cash = (over: Partial<PaymentView> = {}): PaymentView =>
  transfer({
    id: 'pay-kp-1', number: 'KP/K1/2026/0001', method: 'CASH', docType: 'KP', amount: '800.00', allocated: '0.00', unallocated: '800.00', register: { id: 'reg-k1', code: 'K1', name: 'Kasa główna' },
    bankReference: null, allocations: [], actions: { canCancel: false, canStorno: true, canAllocate: true, canPrint: true }, ...over,
  });
const REGISTER: CashRegisterView = {
  id: 'reg-k1', code: 'K1', name: 'Kasa główna', status: 'ACTIVE', currency: 'PLN', openingDate: '2026-12-01', openingBalance: '2000.00', balance: '2650.00', openFrom: '2026-12-03',
  lastReport: null, today: { in: '0.00', out: '0.00' }, documentCount: 2, actions: { canOperate: true, canEdit: false, canArchive: false, canCloseReport: false }, note: null,
};
const AUDIT: AuditEntryView[] = [
  { id: 'a1', at: '2026-12-02T09:00:00Z', actorEmail: 'anna@example.pl', action: 'PAYMENT_POSTED', entityType: 'PAYMENT', entityId: 'pay-pb-1', entityNumber: 'PB/2026/00001', details: { amount: '1000.00' } },
  { id: 'a2', at: '2026-12-02T09:05:00Z', actorEmail: 'jan@example.pl', action: 'PAYMENT_CANCELLED', entityType: 'PAYMENT', entityId: 'pay-pb-1', entityNumber: 'PB/2026/00001', details: { reason: 'Pomyłka w kwocie' } },
  { id: 'a3', at: '2026-12-02T09:06:00Z', actorEmail: 'jan@example.pl', action: 'SOMETHING_NEW', entityType: 'PAYMENT', entityId: 'pay-pb-1', entityNumber: 'PB/2026/00001', details: {} },
];

let payment: PaymentView = transfer();
let calls: Call[] = [];
let posts: Array<() => Response> = [];

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_ADMIN']);
  payment = transfer();
  calls = [];
  posts = [];
  download.mockReset();
  download.mockResolvedValue({ truncated: false });
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      calls.push({ url, method, body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null, headers: (init?.headers ?? {}) as Record<string, string> });
      if (method === 'POST') return posts.length > 0 ? posts.shift()!() : json(200, payment);
      if (url.includes('/finance-audit')) return json(200, { content: AUDIT, page: 0, size: 20, totalElements: 3, totalPages: 1 });
      if (url.includes('/settlements/open-items')) return json(200, { content: [], page: 0, size: 100, totalElements: 0, totalPages: 0 });
      if (url.includes('/cash-registers/reg-k1')) return json(200, REGISTER);
      if (url.includes('/payment-journal/')) return json(200, payment);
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
  return render(
    <QueryClientProvider client={client}>
      <PaymentScreen paymentId={payment.id} />
    </QueryClientProvider>
  );
}
const loaded = () => screen.findByRole('heading', { level: 1, name: payment.number });
const posted = () => calls.filter(c => c.method === 'POST');
const text = () => document.body.textContent?.replace(/\s/g, '') ?? '';

describe('PaymentScreen (SCR-F04)', () => {
  it('showsTheDataOfThePayment', async () => {
    show();
    await loaded();
    expect(text()).toContain('HurtowniaPółnocSp.zo.o.');
    expect(text()).toContain('1000,00zł');
    expect(text()).toContain('02.12.2026');
    expect(screen.getAllByText('Przelew').length).toBeGreaterThan(0);
    expect(text()).toContain('PL61109010140000071219812874');
  });

  it('allocationsWithReleaseNeedingReason', async () => {
    payment = transfer({ allocations: [allocation(), allocation({ id: 'al-2', targetId: 'inv-2', targetNumber: 'FV/2026/10/00077', amount: '50.00', status: 'RELEASED', releasedAt: '2026-12-03T08:00:00Z', releasedByEmail: 'jan@example.pl', releaseReason: 'Błędny dokument', actions: { canRelease: false } })] });
    show();
    await loaded();
    const rows = screen.getByTestId('payment-allocations');
    // only the live allocation with `canRelease` offers "Zwolnij"
    expect(within(rows).getAllByRole('button', { name: /^Zwolnij/ })).toHaveLength(1);
    expect(within(rows).getByText('Aktywne')).toBeTruthy();
    expect(within(rows).getByText('Zwolnione')).toBeTruthy();
    expect(rows.textContent).toContain('Błędny dokument');

    fireEvent.click(within(rows).getByRole('button', { name: 'Zwolnij rozliczenie FZ/2026/12/0001' }));
    const dialog = await screen.findByRole('dialog', { name: /Zwolnić rozliczenie/ });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zwolnij' }));
    expect(await within(dialog).findByText('Podaj powód.')).toBeTruthy();
    expect(posted()).toHaveLength(0);

    fireEvent.change(within(dialog).getByRole('textbox', { name: 'Powód' }), { target: { value: '  Zła faktura  ' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zwolnij' }));
    await waitFor(() => expect(posted()).toHaveLength(1));
    expect(posted()[0]!.url).toContain('/payment-allocations/al-1/release');
    expect(posted()[0]!.body).toEqual({ reason: 'Zła faktura' });
    expect(posted()[0]!.headers['Idempotency-Key']).toBeTruthy();
  });

  it('cancelOrStornoFollowActions', async () => {
    payment = transfer({ actions: { canCancel: true, canStorno: false, canAllocate: false, canPrint: false } });
    show();
    await loaded();
    expect(screen.getByRole('button', { name: 'Anuluj' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Storno' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Rozlicz' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Anuluj' }));
    const dialog = await screen.findByRole('dialog', { name: /Anulować dokument PB\/2026\/00001/ });
    fireEvent.change(within(dialog).getByRole('textbox', { name: 'Powód' }), { target: { value: 'Pomyłka' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Anuluj dokument' }));
    await waitFor(() => expect(posted()).toHaveLength(1));
    expect(posted()[0]!.url).toContain('/payment-journal/pay-pb-1/cancel');
    expect(posted()[0]!.body).toEqual({ reason: 'Pomyłka' });
    cleanup();

    // a cash document of a closed report: storno, never cancel; a document with a storno has neither
    payment = cash({ actions: { canCancel: false, canStorno: true, canAllocate: false, canPrint: true } });
    show();
    await loaded();
    expect(screen.getByRole('button', { name: 'Storno' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Anuluj' })).toBeNull();
    cleanup();
    payment = cash({ actions: { canCancel: false, canStorno: false, canAllocate: false, canPrint: true }, reversedBy: { id: 'pay-st-1', number: 'KW/K1/2026/0002' } });
    show();
    await loaded();
    expect(screen.queryByRole('button', { name: 'Storno' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Anuluj' })).toBeNull();
    expect(screen.getByRole('link', { name: 'KW/K1/2026/0002' }).getAttribute('href')).toBe('/supplier/inventory/finance/payments/pay-st-1');
  });

  it('actionsNeedTheRoleToo', async () => {
    payment = cash({ actions: { canCancel: true, canStorno: true, canAllocate: true, canPrint: true } });
    signIn(['PURCHASER']);
    show();
    await loaded();
    expect(screen.queryByRole('button', { name: 'Anuluj' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Storno' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Rozlicz' })).toBeNull();
    expect(screen.queryByRole('button', { name: /^Zwolnij/ })).toBeNull();
  });

  it('allocateOpensTheDialogWhenTheServerAllows', async () => {
    payment = cash();
    show();
    await loaded();
    fireEvent.click(screen.getByRole('button', { name: 'Rozlicz' }));
    expect(await screen.findByRole('dialog', { name: 'Rozlicz płatność KP/K1/2026/0001' })).toBeTruthy();
  });

  it('anOverpaymentIsRefundedByTheOppositePaymentAllocatedToIt', async () => {
    payment = cash();
    show();
    await loaded();
    fireEvent.click(screen.getByRole('button', { name: 'Zwróć nadpłatę' }));
    const dialog = await screen.findByRole('dialog', { name: 'Nowa wypłata' });
    expect((within(dialog).getByRole('textbox', { name: 'Kwota' }) as HTMLInputElement).value).toBe('800.00');
    const row = await within(dialog).findByTestId('fixed-row-pay-kp-1');
    expect(row.textContent).toContain('KP/K1/2026/0001');
    expect(row.textContent).toMatch(/800,00/);
  });

  it('theRefundOfAnOverpaymentNeedsAnUnallocatedPostedCounterpartyPaymentAndTheRole', async () => {
    payment = transfer(); // fully allocated
    show();
    await loaded();
    expect(screen.queryByRole('button', { name: 'Zwróć nadpłatę' })).toBeNull();
    cleanup();
    payment = cash({ purpose: 'OTHER', counterparty: null, partyName: 'Papirus' });
    show();
    await loaded();
    expect(screen.queryByRole('button', { name: 'Zwróć nadpłatę' })).toBeNull();
    cleanup();
    signIn(['COMPANY_AUDITOR']);
    payment = cash();
    show();
    await loaded();
    expect(screen.queryByRole('button', { name: 'Zwróć nadpłatę' })).toBeNull();
  });

  it('pdfOnlyForCash', async () => {
    payment = cash();
    show();
    await loaded();
    fireEvent.click(screen.getByRole('button', { name: 'PDF' }));
    await waitFor(() => expect(download).toHaveBeenCalledWith('payment-pdf', { id: 'pay-kp-1' }));
    cleanup();
    payment = transfer();
    show();
    await loaded();
    expect(screen.queryByRole('button', { name: 'PDF' })).toBeNull();
  });

  it('historyOnlyForAudit', async () => {
    show();
    await loaded();
    const history = await screen.findByTestId('payment-history');
    expect(calls.some(c => c.url.includes('/finance-audit') && c.url.includes('entityId=pay-pb-1'))).toBe(true);
    expect(history.textContent).toContain('Płatność zaksięgowana');
    expect(history.textContent).toContain('Płatność anulowana');
    expect(history.textContent).toContain('Pomyłka w kwocie');
    // an action the screen does not know is a generic line, never the code
    expect(history.textContent).toContain('Zmiana w dokumencie');
    expect(history.textContent).not.toContain('SOMETHING_NEW');
    cleanup();
    calls = [];
    signIn(['WAREHOUSE_SUPERVISOR']);
    show();
    await loaded();
    expect(screen.queryByTestId('payment-history')).toBeNull();
    expect(calls.some(c => c.url.includes('/finance-audit'))).toBe(false);
  });

  it('targetsLinkToTheirCards', async () => {
    payment = transfer({
      allocations: [
        allocation(),
        allocation({ id: 'al-2', targetType: 'PURCHASE_INVOICE', targetId: 'pi-118', targetNumber: 'DR/11/2026/118' }),
        allocation({ id: 'al-3', targetType: 'PAYMENT', targetId: 'pay-other', targetNumber: 'KW/K1/2026/0005' }),
      ],
    });
    show();
    await loaded();
    const rows = screen.getByTestId('payment-allocations');
    expect(within(rows).getByRole('link', { name: 'FZ/2026/12/0001' }).getAttribute('href')).toBe('/supplier/inventory/trade/invoices/inv-1');
    expect(within(rows).getByRole('link', { name: 'DR/11/2026/118' }).getAttribute('href')).toBe('/supplier/inventory/finance/purchase-invoices/pi-118');
    expect(within(rows).getByRole('link', { name: 'KW/K1/2026/0005' }).getAttribute('href')).toBe('/supplier/inventory/finance/payments/pay-other');
  });

  it('anAllocationOfAnotherPaymentShowsThatPayment', async () => {
    // the storno (KW/…/0002) is allocated to this KP: the row names the storno, not this document itself
    payment = cash({
      allocated: '800.00',
      unallocated: '0.00',
      allocations: [allocation({ id: 'al-9', paymentId: 'pay-st-1', paymentNumber: 'KW/K1/2026/0002', targetType: 'PAYMENT', targetId: 'pay-kp-1', targetNumber: 'KP/K1/2026/0001', amount: '800.00', origin: 'STORNO' })],
    });
    show();
    await loaded();
    const rows = screen.getByTestId('payment-allocations');
    expect(within(rows).queryByRole('link', { name: 'KP/K1/2026/0001' })).toBeNull();
    expect(within(rows).getByRole('link', { name: 'KW/K1/2026/0002' }).getAttribute('href')).toBe('/supplier/inventory/finance/payments/pay-st-1');
    expect(within(rows).getByText('Storno')).toBeTruthy();
  });

  it('targetsNameTheirKind', async () => {
    payment = transfer({
      allocations: [
        allocation({ id: 'al-1', targetId: 'inv-z', targetNumber: 'ZAL/2026/12/0001', targetKind: 'ADVANCE', targetFaKind: 'ZAL' }),
        allocation({ id: 'al-2', targetId: 'inv-k', targetNumber: 'KOR/2026/12/0002', targetKind: 'DIRECT_CORRECTION', targetFaKind: 'KOR' }),
        allocation({ id: 'al-3', targetType: 'PURCHASE_INVOICE', targetId: 'pi-1', targetNumber: 'DR/11/2026/118', targetKind: 'DIRECT' }),
      ],
    });
    show();
    await loaded();
    const rows = screen.getByTestId('payment-allocations');
    expect(within(screen.getByTestId('allocation-al-1')).getByText('Faktura zaliczkowa')).toBeTruthy();
    expect(within(screen.getByTestId('allocation-al-2')).getByText('Korekta faktury')).toBeTruthy();
    expect(within(screen.getByTestId('allocation-al-3')).getByText('Faktura zakupu')).toBeTruthy();
    expect(rows).toBeTruthy();
  });

  it('theStornoPairOffersNoRelease', async () => {
    payment = cash({
      allocated: '800.00',
      unallocated: '0.00',
      allocations: [allocation({ id: 'al-9', paymentId: 'pay-st-1', paymentNumber: 'KW/K1/2026/0002', targetType: 'PAYMENT', targetId: 'pay-kp-1', targetNumber: 'KP/K1/2026/0001', amount: '800.00', origin: 'STORNO', actions: { canRelease: false } })],
    });
    show();
    await loaded();
    expect(within(screen.getByTestId('payment-allocations')).queryByRole('button', { name: /^Zwolnij/ })).toBeNull();
  });

  it('aRefusedReleaseShowsItOnceAndTheRetryTakesANewKey', async () => {
    posts = [
      () => json(409, { code: 'ALLOCATION_NOT_RELEASABLE', message: 'x' }),
      () => json(200, payment),
    ];
    show();
    await loaded();
    fireEvent.click(screen.getByRole('button', { name: 'Zwolnij rozliczenie FZ/2026/12/0001' }));
    const dialog = await screen.findByRole('dialog', { name: /Zwolnić rozliczenie/ });
    fireEvent.change(within(dialog).getByRole('textbox', { name: 'Powód' }), { target: { value: 'Zła faktura' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zwolnij' }));
    await within(dialog).findByText('Nie można zwolnić tego rozliczenia');
    // once: not in the page banner behind the dialog
    expect(screen.getAllByText('Nie można zwolnić tego rozliczenia')).toHaveLength(1);
    expect(posted()).toHaveLength(1);
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zwolnij' }));
    await waitFor(() => expect(posted()).toHaveLength(2));
    expect(posted()[1]!.headers['Idempotency-Key']).toBeTruthy();
    expect(posted()[1]!.headers['Idempotency-Key']).not.toBe(posted()[0]!.headers['Idempotency-Key']);
  });

  it('cancelledDocumentShowsWhyAndWho', async () => {
    payment = transfer({ status: 'CANCELLED', cancelledAt: '2026-12-03T10:00:00Z', cancelledByEmail: 'jan@example.pl', cancelReason: 'Pomyłka w kwocie', actions: { canCancel: false, canStorno: false, canAllocate: false, canPrint: false } });
    show();
    await loaded();
    expect(screen.getByText('Dokument jest anulowany')).toBeTruthy();
    expect(text()).toContain('Pomyłkawkwocie');
    expect(text()).toContain('jan@example.pl');
  });
});
