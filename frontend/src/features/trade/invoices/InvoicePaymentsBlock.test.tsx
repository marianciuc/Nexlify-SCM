import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { DirectInvoiceView } from '@/api/billing/direct-invoices-types';
import type { AllocationView } from '@/api/billing/settlements-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, signIn, type Call } from '../orders/order-test-utils';

import { InvoicePaymentsBlock } from './InvoicePaymentsBlock';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to, ...rest }: { children: React.ReactNode; to: string }) => (
    <a href={to} {...rest}>
      {children}
    </a>
  ),
}));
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
vi.mock('@/features/trade/counterparties/CounterpartyPicker', () => ({
  CounterpartyPicker: ({ value }: { value?: string | null }) => <span data-testid='picker'>{value}</span>,
}));

const invoice = (over: Partial<DirectInvoiceView> = {}): DirectInvoiceView =>
  ({
    id: 'inv-1',
    number: 'FV/2026/11/00101',
    kind: 'DIRECT',
    faKind: 'VAT',
    status: 'ISSUED',
    counterpartyId: 'cp-1',
    dueDate: '2026-11-24',
    payable: '1230.00',
    settled: '300.00',
    open: '930.00',
    paymentStatus: 'PARTIALLY_PAID',
    daysOverdue: 12,
    ...over,
  }) as DirectInvoiceView;

const allocation = (over: Partial<AllocationView> = {}): AllocationView => ({
  id: 'al-1',
  paymentId: 'pay-1',
  paymentNumber: 'PB/2026/00007',
  paymentDate: '2026-11-30',
  paymentMethod: 'BANK_TRANSFER',
  targetType: 'SALES_INVOICE',
  targetId: 'inv-1',
  targetNumber: 'FV/2026/11/00101',
  amount: '300.00',
  status: 'LIVE',
  origin: 'USER',
  createdAt: '2026-11-30T10:00:00Z',
  createdByEmail: 'a@b.pl',
  releasedAt: null,
  releasedByEmail: null,
  releaseReason: null,
  actions: { canRelease: true },
  targetKind: 'DIRECT',
  targetFaKind: 'VAT',
  ...over,
});

let calls: Call[] = [];
let allocations: AllocationView[] = [];

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_FINANCE']);
  calls = [];
  allocations = [allocation()];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      calls.push({
        url,
        method: init?.method ?? 'GET',
        body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null,
        headers: (init?.headers ?? {}) as Record<string, string>,
      });
      if (url.includes('/invoices/inv-1/allocations')) return json(200, allocations);
      if (url.includes('/cash-registers')) return json(200, []);
      if (url.includes('/settlements/open-items')) return json(200, { content: [], page: 0, size: 100, totalElements: 0, totalPages: 0 });
      return json(404, {});
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function renderBlock(inv: DirectInvoiceView) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <InvoicePaymentsBlock invoice={inv} />
    </QueryClientProvider>
  );
}

describe('InvoicePaymentsBlock', () => {
  it('showsPayableSettledOpenStatusDueAndDays', async () => {
    renderBlock(invoice());
    const block = await screen.findByTestId('invoice-payments');
    expect(within(block).getByText('Do zapłaty').nextElementSibling?.textContent).toMatch(/1\s230,00/);
    expect(within(block).getByText('Zapłacono').nextElementSibling?.textContent).toMatch(/300,00/);
    expect(within(block).getByText('Pozostało').nextElementSibling?.textContent).toMatch(/930,00/);
    expect(within(block).getByText('Częściowo opłacona')).toBeTruthy();
    expect(within(block).getByTestId('payments-due').textContent).toMatch(/24\.11\.2026/);
    expect(within(block).getByTestId('payments-due').textContent).toMatch(/12 dni po terminie/);
    // the allocation behind the settled amount, with its payment
    const row = await within(block).findByTestId('invoice-allocation-al-1');
    expect(within(row).getByText('PB/2026/00007')).toBeTruthy();
    expect(row.textContent).toMatch(/300,00/);
  });

  it('paidInvoiceShowsNoDaysOverdue', async () => {
    renderBlock(invoice({ settled: '1230.00', open: '0.00', paymentStatus: 'PAID', daysOverdue: 0 }));
    const block = await screen.findByTestId('invoice-payments');
    expect(within(block).getByText('Opłacona')).toBeTruthy();
    expect(block.textContent).not.toMatch(/po terminie/);
  });

  it('buttonsByStatusAndPermission', async () => {
    const { unmount } = renderBlock(invoice({ settled: '0.00', open: '1230.00', paymentStatus: 'UNPAID' }));
    await screen.findByTestId('invoice-payments');
    expect(screen.getByRole('button', { name: 'Zarejestruj wpłatę' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Przyjmij gotówkę (KP)' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Zwróć' })).toBeNull();
    unmount();

    // overpaid by a correction: the money goes back, nothing more is taken
    const refund = renderBlock(invoice({ payable: '-100.00', settled: '0.00', open: '-100.00', paymentStatus: 'TO_REFUND', daysOverdue: 0 }));
    await screen.findByTestId('invoice-payments');
    expect(screen.getByRole('button', { name: 'Zwróć' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Zarejestruj wpłatę' })).toBeNull();
    refund.unmount();

    const paid = renderBlock(invoice({ settled: '1230.00', open: '0.00', paymentStatus: 'PAID', daysOverdue: 0 }));
    await screen.findByTestId('invoice-payments');
    expect(screen.queryByRole('button', { name: /Zarejestruj wpłatę|Przyjmij gotówkę|Zwróć/ })).toBeNull();
    paid.unmount();

    // no finance role at all: the block is not there and nothing is asked of the server
    signIn(['WAREHOUSE_OPERATOR']);
    calls = [];
    renderBlock(invoice({ settled: '0.00', open: '1230.00', paymentStatus: 'UNPAID' }));
    expect(screen.queryByTestId('invoice-payments')).toBeNull();
    expect(calls).toHaveLength(0);
  });

  it('hiddenForProformaAndCorrections', () => {
    for (const over of [
      { kind: 'PROFORMA', faKind: null, payable: null, settled: null, open: null, paymentStatus: 'NOT_APPLICABLE', daysOverdue: null },
      { kind: 'DIRECT_CORRECTION', faKind: 'KOR', payable: null, settled: null, open: null, paymentStatus: 'NOT_APPLICABLE', daysOverdue: null },
      { status: 'CANCELLED', payable: null, settled: null, open: null, paymentStatus: 'NOT_APPLICABLE', daysOverdue: null },
    ] as Array<Partial<DirectInvoiceView>>) {
      const view = renderBlock(invoice(over));
      expect(screen.queryByTestId('invoice-payments')).toBeNull();
      view.unmount();
    }
    expect(calls).toHaveLength(0);
  });

  it('kpOpensTheDialogForTheOpenAmountOnTheInvoiceInCash', async () => {
    renderBlock(invoice({ settled: '0.00', open: '1230.00', paymentStatus: 'UNPAID' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Przyjmij gotówkę (KP)' }));
    const dialog = await screen.findByRole('dialog');
    expect((within(dialog).getByRole('textbox', { name: 'Kwota' }) as HTMLInputElement).value).toBe('1230.00');
    expect(within(dialog).getByRole('radio', { name: 'Gotówka' }).getAttribute('aria-checked')).toBe('true');
    expect(within(dialog).getByTestId('picker').textContent).toBe('cp-1');
  });

  it('refundOpensAnOutgoingDialogWithTheInvoiceAsAVisibleFixedRow', async () => {
    renderBlock(invoice({ payable: '-100.00', settled: '0.00', open: '-100.00', paymentStatus: 'TO_REFUND', daysOverdue: 0 }));
    fireEvent.click(await screen.findByRole('button', { name: 'Zwróć' }));
    const dialog = await screen.findByRole('dialog');
    const row = await within(dialog).findByTestId('fixed-row-inv-1');
    expect(row.textContent).toContain('FV/2026/11/00101');
    expect(row.textContent).toContain('Zwrot');
    expect(row.textContent).toMatch(/100,00/);
    expect((within(dialog).getByRole('textbox', { name: 'Kwota' }) as HTMLInputElement).value).toBe('100.00');
  });

  it('releaseAsksForAReasonAndFollowsTheServersFlag', async () => {
    renderBlock(invoice());
    const row = await screen.findByTestId('invoice-allocation-al-1');
    fireEvent.click(within(row).getByRole('button', { name: /Zwolnij/ }));
    const dialog = await screen.findByRole('dialog');
    fireEvent.change(within(dialog).getByRole('textbox'), { target: { value: 'pomyłka' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zwolnij' }));
    await waitFor(() => expect(calls.some(c => c.method === 'POST' && c.url.includes('/payment-allocations/al-1/release'))).toBe(true));
    expect(calls.find(c => c.method === 'POST')!.body).toEqual({ reason: 'pomyłka' });

    cleanup();
    allocations = [allocation({ actions: { canRelease: false } })];
    renderBlock(invoice());
    const locked = await screen.findByTestId('invoice-allocation-al-1');
    expect(within(locked).queryByRole('button', { name: /Zwolnij/ })).toBeNull();
  });
});
