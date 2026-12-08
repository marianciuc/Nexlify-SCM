import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { PurchaseInvoiceView } from '@/api/billing/settlements-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { json, signIn, type Call } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { PurchaseCorrectionDialog } from './PurchaseCorrectionDialog';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/components/forms/DatePicker', () => ({
  DatePicker: ({ value, onChange, 'aria-label': label, disabledDays }: { value?: Date; onChange: (d: Date | undefined) => void; 'aria-label'?: string; disabledDays?: unknown }) => (
    <input
      type='date'
      aria-label={label}
      data-disabled={JSON.stringify(disabledDays ?? null)}
      value={value ? `${value.getFullYear()}-${String(value.getMonth() + 1).padStart(2, '0')}-${String(value.getDate()).padStart(2, '0')}` : ''}
      onChange={e => onChange(e.target.value ? new Date(`${e.target.value}T12:00:00`) : undefined)}
    />
  ),
}));

export const INVOICE: PurchaseInvoiceView = {
  id: 'pi-118', kind: 'INVOICE', status: 'REGISTERED', number: 'DR/11/2026/118', ksefNumber: null, counterparty: { id: 'cp-rolny', name: 'Dostawca Rolny Sp. z o.o.', nip: '7010012345' },
  issueDate: '2026-11-05', receivedDate: '2026-11-06', dueDate: '2026-11-20', net: '4000.00', vat: '920.00', gross: '4920.00', adjustments: '0.00', payable: '4920.00', settled: '0.00', open: '4920.00',
  paymentStatus: 'UNPAID', daysOverdue: 18, splitPayment: false, purchaseOrder: null, note: null, corrections: [], allocations: [], createdAt: '2026-11-06T08:00:00Z', createdByEmail: 'anna@example.pl',
  cancelledAt: null, cancelReason: null, actions: { canEdit: true, canEditAmounts: true, canCorrect: true, canCancel: true, canPay: true, canRefund: false },
};

let calls: Call[] = [];

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_ADMIN']);
  calls = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      calls.push({ url: String(input), method: init?.method ?? 'GET', body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null, headers: (init?.headers ?? {}) as Record<string, string> });
      return json(200, INVOICE);
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function show() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  const close = vi.fn();
  render(
    <QueryClientProvider client={client}>
      <PurchaseCorrectionDialog open onOpenChange={close} invoice={INVOICE} />
    </QueryClientProvider>
  );
  return { close, dialog: screen.getByRole('dialog') };
}
const fill = (dialog: HTMLElement, label: string, value: string) => fireEvent.change(within(dialog).getByRole('textbox', { name: label }), { target: { value } });
const posts = () => calls.filter(c => c.method === 'POST');

function fillAll(dialog: HTMLElement, net: string, vat: string, gross: string) {
  fill(dialog, 'Numer korekty', 'KOR/11/2026/7');
  fireEvent.change(within(dialog).getByLabelText('Data wystawienia'), { target: { value: '2026-11-25' } });
  fill(dialog, 'Netto', net);
  fill(dialog, 'VAT', vat);
  fill(dialog, 'Brutto', gross);
  fill(dialog, 'Powód korekty', 'Zwrot części towaru');
}

describe('PurchaseCorrectionDialog', () => {
  it('signedSumCheckedInGrosze', async () => {
    const { dialog, close } = show();
    fillAll(dialog, '-200.00', '-46.00', '-246.01');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zapisz korektę' }));
    expect(await within(dialog).findByText('Netto + VAT musi dać brutto: −246,00 zł.')).toBeTruthy();
    expect(posts()).toHaveLength(0);

    fill(dialog, 'Brutto', '-246.00');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zapisz korektę' }));
    await waitFor(() => expect(posts()).toHaveLength(1));
    expect(posts()[0]!.url).toContain('/purchase-invoices/pi-118/corrections');
    expect(posts()[0]!.body).toEqual({ number: 'KOR/11/2026/7', issueDate: '2026-11-25', net: '-200.00', vat: '-46.00', gross: '-246.00', reason: 'Zwrot części towaru' });
    expect(posts()[0]!.headers['Idempotency-Key']).toBeTruthy();
    await waitFor(() => expect(close).toHaveBeenCalledWith(false));
  });

  it('acceptsCommaDecimalsAndPositiveCorrections', async () => {
    const { dialog } = show();
    fillAll(dialog, '100,5', '23,12', '123,62');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zapisz korektę' }));
    await waitFor(() => expect(posts()).toHaveLength(1));
    expect(posts()[0]!.body).toMatchObject({ net: '100.50', vat: '23.12', gross: '123.62' });
  });

  it('refusesAllZeroAndMissingReasonAndBadAmounts', async () => {
    const { dialog } = show();
    fillAll(dialog, '0', '0', '0');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zapisz korektę' }));
    expect(await within(dialog).findByText('Korekta, która niczego nie zmienia, nie jest rejestrowana.')).toBeTruthy();
    fillAll(dialog, '1e3', '1', '2');
    fill(dialog, 'Powód korekty', '   ');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Zapisz korektę' }));
    expect((await within(dialog).findAllByText('Kwota: do 2 miejsc po przecinku, ze znakiem minus dla zmniejszenia.')).length).toBeGreaterThan(0);
    expect(within(dialog).getByText('Podaj powód.')).toBeTruthy();
    expect(posts()).toHaveLength(0);
  });

  it('correctionCannotBeDatedBeforeTheInvoiceOrInTheFuture', () => {
    const { dialog } = show();
    const picker = within(dialog).getByLabelText('Data wystawienia');
    const disabled = JSON.parse(picker.getAttribute('data-disabled')!) as Array<{ before?: string; after?: string }>;
    expect(disabled.some(d => d.before !== undefined && new Date(d.before).getTime() === new Date(2026, 10, 5, 12).getTime())).toBe(true);
    expect(disabled.some(d => d.after !== undefined)).toBe(true);
  });
});
