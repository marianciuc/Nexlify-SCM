import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { CashRegisterView, PaymentSummary } from '@/api/billing/settlements-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, signIn, type Call } from '../orders/order-test-utils';

import { AdvanceInvoiceDialog, advanceDefaultAmount, advanceErrors, normalizeAmount } from './AdvanceInvoiceDialog';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
// the calendar popup is not drivable in jsdom: a plain date input stands in (same value contract)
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

const payment = (over: Partial<PaymentSummary> = {}): PaymentSummary => ({
  id: 'pay-1', number: 'PB/2026/00007', direction: 'IN', method: 'BANK_TRANSFER', docType: null, status: 'POSTED', amount: '1000.00',
  unallocated: '1000.00', date: '2026-11-30', registerCode: null, counterpartyId: 'cp-1', counterpartyName: 'Klient', partyName: null,
  description: null, warnings: [], createdByEmail: 'a@b.pl', reversesNumber: null, reversedByNumber: null, ...over,
});
const register = (over: Partial<CashRegisterView> = {}): CashRegisterView => ({
  id: 'reg-k1', code: 'K1', name: 'Kasa główna', status: 'ACTIVE', currency: 'PLN', openingDate: '2026-12-01', openingBalance: '2000.00',
  balance: '2650.00', openFrom: '2026-12-03', lastReport: null, today: { in: '0.00', out: '0.00' }, documentCount: 2,
  actions: { canOperate: true, canEdit: false, canArchive: false, canCloseReport: false }, note: null, ...over,
});

let calls: Call[] = [];
let answers: Array<() => Response> = [];
let payments: PaymentSummary[] = [];
let registers: CashRegisterView[] = [];
let totalPayments: number | null = null;
let failJournal = false;

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['SALES_MANAGER']);
  calls = [];
  answers = [];
  payments = [payment(), payment({ id: 'pay-2', number: 'KP/K1/2026/0003', method: 'CASH', docType: 'KP', amount: '200.00', unallocated: '200.00', date: '2026-12-02', registerCode: 'K1' })];
  registers = [register()];
  totalPayments = null;
  failJournal = false;
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      calls.push({
        url,
        method,
        body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null,
        headers: (init?.headers ?? {}) as Record<string, string>,
      });
      if (method === 'GET' && url.includes('/payment-journal')) return failJournal ? json(500, {}) : json(200, { content: payments, page: 0, size: 100, totalElements: totalPayments ?? payments.length, totalPages: 1 });
      if (method === 'GET' && url.includes('/cash-registers')) return json(200, registers);
      return method === 'POST' && answers.length > 0 ? answers.shift()!() : json(404, {});
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function renderDialog(props: Partial<React.ComponentProps<typeof AdvanceInvoiceDialog>> = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <AdvanceInvoiceDialog open onOpenChange={() => undefined} salesOrderId='so-1' counterpartyId='cp-1' orderGross='1230.00' advancesGross='615.00' {...props} />
    </QueryClientProvider>
  );
}
const posts = () => calls.filter(c => c.method === 'POST');
const amountField = () => screen.getByRole('textbox', { name: 'Kwota zaliczki brutto' }) as HTMLInputElement;
const SUBMIT = /^(Wystaw fakturę zaliczkową|Spróbuj ponownie)$/;
const pickPayment = async (number: RegExp | string) => fireEvent.click(await screen.findByRole('radio', { name: number }));

describe('AdvanceInvoiceDialog', () => {
  it('amountAboveRemainingOrderGrossIsBlocked', async () => {
    renderDialog();
    // 1230.00 - 615.00 = 615.00 may still be taken as advances
    expect(screen.getByText(/Do wystawienia zaliczek zostało/).textContent).toContain('615,00');
    await pickPayment(/PB\/2026\/00007/);
    fireEvent.change(amountField(), { target: { value: '615,01' } });
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę zaliczkową' }));
    expect(await screen.findByText(/Kwota przewyższa to, co zostało do wystawienia zaliczek/)).toBeTruthy();
    expect(posts()).toHaveLength(0);
    // exactly the remainder is fine as far as the amount goes
    fireEvent.change(amountField(), { target: { value: '615.00' } });
    await waitFor(() => expect(screen.queryByText(/Kwota przewyższa to/)).toBeNull());
  });

  it('rendersWithoutReactWarnings', async () => {
    // Field injects id/aria props into its only child: a Fragment there makes React log "Invalid prop `id` supplied to React.Fragment"
    const errors = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    renderDialog();
    await screen.findByRole('radio', { name: /PB\/2026\/00007/ });
    expect(errors.mock.calls.map(c => String(c[0]))).toEqual([]);
    errors.mockRestore();
  });

  it('fromRegisteredPaymentListsUnallocatedPayments', async () => {
    renderDialog();
    // only the counterparty's posted IN payments with something left are asked for, and shown with their remainder
    const radio = await screen.findByRole('radio', { name: /PB\/2026\/00007/ });
    const journal = calls.find(c => c.url.includes('/payment-journal'))!;
    expect(journal.url).toContain('counterpartyId=cp-1');
    expect(journal.url).toContain('direction=IN');
    expect(journal.url).toContain('unallocatedOnly=true');
    expect(radio.closest('label')?.textContent).toMatch(/30\.11\.2026/);
    expect(radio.closest('label')?.textContent).toMatch(/1\s?000,00/);
    expect(screen.getByRole('radio', { name: /KP\/K1\/2026\/0003/ }).closest('label')?.textContent).toMatch(/200,00/);
    // both ways of naming the money are offered, "from a payment" first; nothing is sent without choosing a payment
    expect(screen.getByRole('radio', { name: 'Z zarejestrowanej wpłaty' }).getAttribute('aria-checked')).toBe('true');
    expect(screen.getByRole('radio', { name: 'Zarejestruj wpłatę teraz' })).toBeTruthy();
    fireEvent.change(amountField(), { target: { value: '100' } });
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę zaliczkową' }));
    expect(await screen.findByText('Wybierz wpłatę, z której wystawiasz fakturę.')).toBeTruthy();
    expect(posts()).toHaveLength(0);
  });

  it('noPaymentsLeftOffersToRegisterOne', async () => {
    payments = [];
    renderDialog();
    await waitFor(() => expect(screen.getByRole('radio', { name: 'Zarejestruj wpłatę teraz' }).getAttribute('aria-checked')).toBe('true'));
    fireEvent.click(screen.getByRole('radio', { name: 'Z zarejestrowanej wpłaty' }));
    expect(await screen.findByText(/nie ma nierozliczonych wpłat/)).toBeTruthy();
  });

  it('saysWhenThePaymentListIsCutOrFailed', async () => {
    totalPayments = 140;
    renderDialog();
    expect((await screen.findByTestId('payments-capped')).textContent).toMatch(/Pokazano pierwsze 2 z 140/);
    cleanup();
    totalPayments = null;
    failJournal = true;
    renderDialog();
    expect((await screen.findByTestId('payments-error')).textContent).toMatch(/Nie udało się wczytać wpłat/);
    // the fallback is to register one now
    expect(screen.getByRole('radio', { name: 'Zarejestruj wpłatę teraz' }).getAttribute('aria-checked')).toBe('true');
  });

  it('registerNowNeedsMethodRegisterAndDate', async () => {
    // two registers: none is guessed
    registers = [register(), register({ id: 'reg-k2', code: 'K2', name: 'Kasa sklepowa' })];
    renderDialog();
    fireEvent.click(await screen.findByRole('radio', { name: 'Zarejestruj wpłatę teraz' }));
    fireEvent.change(amountField(), { target: { value: '100' } });
    // cash needs a register and a date the register is open for
    fireEvent.click(screen.getByRole('radio', { name: 'Gotówka' }));
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę zaliczkową' }));
    expect(await screen.findByText('Wybierz kasę.')).toBeTruthy();
    fireEvent.change(screen.getByLabelText('Data płatności'), { target: { value: '' } });
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę zaliczkową' }));
    expect(await screen.findByText('Podaj datę płatności.')).toBeTruthy();
    fireEvent.change(screen.getByLabelText('Data płatności'), { target: { value: '2999-01-01' } });
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę zaliczkową' }));
    expect(await screen.findByText('Data nie może być z przyszłości.')).toBeTruthy();
    expect(posts()).toHaveLength(0);
    // a transfer needs no register but may carry the bank reference
    fireEvent.click(screen.getByRole('radio', { name: 'Przelew' }));
    expect(screen.queryByText('Kasa')).toBeNull();
    expect(screen.getByRole('textbox', { name: 'Numer operacji bankowej' })).toBeTruthy();
  });

  it('amountDefaultsToMinimumInGrosze', async () => {
    renderDialog();
    // payment of 1 000,00 and 615,00 left for advances: 615,00; a payment of 200,00: its own remainder
    await pickPayment(/PB\/2026\/00007/);
    expect(amountField().value).toBe('615.00');
    await pickPayment(/KP\/K1\/2026\/0003/);
    expect(amountField().value).toBe('200.00');
    // exact decimal arithmetic, no float residue
    expect(advanceDefaultAmount('0.30', '0.20')).toBe('0.20');
    expect(advanceDefaultAmount('0.10', '0.30')).toBe('0.10');
    expect(advanceDefaultAmount('0.30', '0.30')).toBe('0.30');
    expect(advanceDefaultAmount('1234567890123.99', '1234567890123.98')).toBe('1234567890123.98');
    // a role without prices has no remainder to compare with: the payment's own
    expect(advanceDefaultAmount('200.00', null)).toBe('200.00');
    // nothing left to take as an advance: no default
    expect(advanceDefaultAmount('200.00', '0.00')).toBe('');
    expect(advanceDefaultAmount('200.00', '-5.00')).toBe('');
  });

  it('amountAbovePaymentRemainderIsBlocked', async () => {
    renderDialog();
    await pickPayment(/KP\/K1\/2026\/0003/);
    fireEvent.change(amountField(), { target: { value: '200,01' } });
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę zaliczkową' }));
    expect(await screen.findByText(/Kwota przewyższa nierozliczoną część wpłaty/)).toBeTruthy();
    expect(posts()).toHaveLength(0);
  });

  it('sendsPaymentIdOrPaymentNeverBoth', async () => {
    answers = [() => json(404, {}), () => json(404, {})];
    renderDialog();
    await pickPayment(/PB\/2026\/00007/);
    fireEvent.click(screen.getByRole('button', { name: SUBMIT }));
    await waitFor(() => expect(posts()).toHaveLength(1));
    // an existing payment: no paidAt, no payment method (the invoice follows the payment), no `payment`
    expect(posts()[0]!.body).toEqual({ salesOrderId: 'so-1', kind: 'ADVANCE', amountGross: '615.00', paymentId: 'pay-1' });
    await waitFor(() => expect(screen.getAllByRole('alert').length).toBeGreaterThan(0));

    // switching to a new payment drops the chosen one
    fireEvent.click(screen.getByRole('radio', { name: 'Zarejestruj wpłatę teraz' }));
    fireEvent.change(amountField(), { target: { value: '100,5' } });
    fireEvent.change(screen.getByLabelText('Data płatności'), { target: { value: '2026-12-01' } });
    fireEvent.change(screen.getByRole('textbox', { name: 'Numer operacji bankowej' }), { target: { value: ' ABC-1 ' } });
    fireEvent.click(screen.getByRole('button', { name: SUBMIT }));
    await waitFor(() => expect(posts()).toHaveLength(2));
    expect(posts()[1]!.body).toEqual({
      salesOrderId: 'so-1', kind: 'ADVANCE', amountGross: '100.50', payment: { method: 'BANK_TRANSFER', date: '2026-12-01', bankReference: 'ABC-1' },
    });
    for (const post of posts()) {
      expect('paymentId' in post.body! && 'payment' in post.body!).toBe(false);
      // the invoice's payment method follows the payment; the old paidAt is not needed
      expect(post.body).not.toHaveProperty('paymentMethod');
      expect(post.body).not.toHaveProperty('paidAt');
    }
  });

  it('cashPaymentCarriesTheRegisterAndNoReference', async () => {
    answers = [() => json(404, {})];
    renderDialog();
    fireEvent.click(await screen.findByRole('radio', { name: 'Zarejestruj wpłatę teraz' }));
    fireEvent.click(screen.getByRole('radio', { name: 'Gotówka' }));
    // the only register is chosen for the user
    await waitFor(() => expect(screen.getByRole('combobox').textContent).toMatch(/K1/));
    fireEvent.change(amountField(), { target: { value: '50' } });
    fireEvent.change(screen.getByLabelText('Data płatności'), { target: { value: '2026-12-04' } });
    fireEvent.click(screen.getByRole('button', { name: SUBMIT }));
    await waitFor(() => expect(posts()).toHaveLength(1));
    expect(posts()[0]!.body).toEqual({
      salesOrderId: 'so-1', kind: 'ADVANCE', amountGross: '50.00', payment: { method: 'CASH', date: '2026-12-04', registerId: 'reg-k1' },
    });
  });

  it('cashDateBeforeTheOpenPeriodOfTheRegisterIsBlockedInline', async () => {
    renderDialog();
    fireEvent.click(await screen.findByRole('radio', { name: 'Zarejestruj wpłatę teraz' }));
    fireEvent.click(screen.getByRole('radio', { name: 'Gotówka' }));
    await waitFor(() => expect(screen.getByRole('combobox').textContent).toMatch(/K1/));
    fireEvent.change(amountField(), { target: { value: '50' } });
    fireEvent.change(screen.getByLabelText('Data płatności'), { target: { value: '2026-12-02' } });
    expect(await screen.findByText(/Okres kasy do dnia przed 03\.12\.2026 jest zamknięty/)).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę zaliczkową' }));
    expect(posts()).toHaveLength(0);
  });

  it('amount parsing is exact and needs a positive value with at most two decimals', () => {
    expect(normalizeAmount('1 230,5')).toBe('1230.50');
    expect(normalizeAmount('0.30')).toBe('0.30');
    for (const bad of ['', '0', '0,00', '-5', '12.345', 'abc', '1e3']) expect(normalizeAmount(bad), bad).toBeNull();
    expect(advanceErrors({ amount: '', remaining: null, paymentLeft: null })).toEqual({ amount: 'amountRequired' });
    // a role without prices has no remaining to compare with: the server decides
    expect(advanceErrors({ amount: '99999.00', remaining: null, paymentLeft: null })).toEqual({});
    expect(advanceErrors({ amount: '99999.00', remaining: null, paymentLeft: '100.00' })).toEqual({ amount: 'amountAbovePayment' });
    expect(advanceErrors({ amount: '100.00', remaining: '50.00', paymentLeft: '100.00' })).toEqual({ amount: 'amountAbove' });
  });

  it('sends the body with the Idempotency-Key; the key survives a 503 and changes after a 4xx', async () => {
    answers = [() => json(503, { code: 'DEPENDENCY_UNAVAILABLE' }), () => json(409, { code: 'INVOICE_ORDER_STATUS_INVALID' }), () => json(503, {})];
    renderDialog();
    await pickPayment(/PB\/2026\/00007/);
    fireEvent.change(amountField(), { target: { value: '100,5' } });
    const submit = async (n: number) => {
      fireEvent.click(screen.getByRole('button', { name: SUBMIT }));
      await waitFor(() => expect(posts()).toHaveLength(n));
      // the answer has been handled once the dialog shows its error
      await waitFor(() => expect(screen.getAllByRole('alert').length).toBeGreaterThan(0));
      await new Promise(r => setTimeout(r, 40));
      await waitFor(() => expect((screen.getByRole('button', { name: SUBMIT }) as HTMLButtonElement).disabled).toBe(false));
      if (n === 2) {
        // a 409 is a definite answer: the fields are editable again
        expect(screen.queryByTestId('outcome-unknown')).toBeNull();
        expect(amountField().disabled).toBe(false);
      }
      if (n === 1) {
        // the outcome of the 503 is unknown: the fields are locked and only the same request may go again
        expect(screen.getByTestId('outcome-unknown')).toBeTruthy();
        expect(amountField().disabled).toBe(true);
        expect((screen.getByRole('radio', { name: 'Zarejestruj wpłatę teraz' }) as HTMLButtonElement).disabled).toBe(true);
        expect(screen.queryByRole('button', { name: 'Wystaw fakturę zaliczkową' })).toBeNull();
      }
    };
    for (let n = 1; n <= 3; n += 1) await submit(n);
    expect(posts()[0]!.body).toEqual({ salesOrderId: 'so-1', kind: 'ADVANCE', amountGross: '100.50', paymentId: 'pay-1' });
    const keys = posts().map(c => c.headers['Idempotency-Key']);
    expect(keys[1]).toBe(keys[0]); // 503
    expect(keys[2]).not.toBe(keys[1]); // after the 409
    expect(posts()[2]!.body).toEqual(posts()[0]!.body);
  });

  it('warningsAcknowledgement', async () => {
    answers = [
      () => json(422, { code: 'PAYMENT_WARNINGS_NOT_ACKNOWLEDGED', warnings: ['CASH_LIMIT'] }),
      () => json(404, {}),
    ];
    renderDialog();
    fireEvent.click(await screen.findByRole('radio', { name: 'Zarejestruj wpłatę teraz' }));
    fireEvent.click(screen.getByRole('radio', { name: 'Gotówka' }));
    await waitFor(() => expect(screen.getByRole('combobox').textContent).toMatch(/K1/));
    fireEvent.change(amountField(), { target: { value: '615' } });
    fireEvent.change(screen.getByLabelText('Data płatności'), { target: { value: '2026-12-04' } });
    fireEvent.click(screen.getByRole('button', { name: SUBMIT }));
    // the warning is shown, in view, with the box; the button waits for it
    const warning = await screen.findByTestId('payment-warnings');
    expect(warning.textContent).toMatch(/limit płatności gotówkowych/);
    expect(posts()[0]!.body).not.toHaveProperty('payment.acknowledgedWarnings');
    const sendButton = () => screen.getByRole('button', { name: 'Wystaw fakturę zaliczkową' }) as HTMLButtonElement;
    await waitFor(() => expect(sendButton().disabled).toBe(true));
    fireEvent.click(within(warning).getByRole('checkbox'));
    await waitFor(() => expect(sendButton().disabled).toBe(false));
    fireEvent.click(sendButton());
    await waitFor(() => expect(posts()).toHaveLength(2));
    expect((posts()[1]!.body!.payment as Record<string, unknown>).acknowledgedWarnings).toEqual(['CASH_LIMIT']);
    // a definite answer (422) takes a new Idempotency-Key for the acknowledged resend
    expect(posts()[1]!.headers['Idempotency-Key']).not.toBe(posts()[0]!.headers['Idempotency-Key']);
  });
});
