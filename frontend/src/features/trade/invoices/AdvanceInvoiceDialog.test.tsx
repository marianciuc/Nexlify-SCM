import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, signIn, type Call } from '../orders/order-test-utils';

import { AdvanceInvoiceDialog, advanceErrors, normalizeAmount } from './AdvanceInvoiceDialog';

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

let calls: Call[] = [];
let answers: Array<() => Response> = [];

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['SALES_MANAGER']);
  calls = [];
  answers = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      calls.push({
        url: String(input),
        method: init?.method ?? 'GET',
        body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null,
        headers: (init?.headers ?? {}) as Record<string, string>,
      });
      return init?.method === 'POST' && answers.length > 0 ? answers.shift()!() : json(404, {});
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function renderDialog() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <AdvanceInvoiceDialog open onOpenChange={() => undefined} salesOrderId='so-1' orderGross='1230.00' advancesGross='615.00' />
    </QueryClientProvider>
  );
}

describe('AdvanceInvoiceDialog', () => {
  it('amountAboveRemainingOrderGrossIsBlocked', async () => {
    renderDialog();
    // 1230.00 - 615.00 = 615.00 may still be taken as advances
    expect(screen.getByText(/Do wystawienia zaliczek zostało/).textContent).toContain('615,00');
    const amount = screen.getByRole('textbox', { name: 'Kwota zaliczki brutto' });
    fireEvent.change(amount, { target: { value: '615,01' } });
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę zaliczkową' }));
    expect(await screen.findByText(/Kwota przewyższa to, co zostało do wystawienia zaliczek/)).toBeTruthy();
    expect(calls.filter(c => c.method === 'POST')).toHaveLength(0);
    // exactly the remainder is fine as far as the amount goes
    fireEvent.change(amount, { target: { value: '615.00' } });
    await waitFor(() => expect(screen.queryByText(/Kwota przewyższa to/)).toBeNull());
  });

  it('paidAtRequiredAndNotInFuture', async () => {
    renderDialog();
    fireEvent.change(screen.getByRole('textbox', { name: 'Kwota zaliczki brutto' }), { target: { value: '100' } });
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę zaliczkową' }));
    expect(await screen.findByText('Podaj datę wpłaty.')).toBeTruthy();
    expect(calls.filter(c => c.method === 'POST')).toHaveLength(0);

    const base = { amount: '100.00', remaining: '615.00', today: '2026-12-07' };
    expect(advanceErrors({ ...base, paidAt: '' })).toEqual({ paidAt: 'paidAtRequired' });
    expect(advanceErrors({ ...base, paidAt: '2026-12-08' })).toEqual({ paidAt: 'paidAtFuture' });
    expect(advanceErrors({ ...base, paidAt: '2026-12-07' })).toEqual({});
    expect(advanceErrors({ ...base, paidAt: '2026-11-30' })).toEqual({});
  });

  it('amount parsing is exact and needs a positive value with at most two decimals', () => {
    expect(normalizeAmount('1 230,5')).toBe('1230.50');
    expect(normalizeAmount('0.30')).toBe('0.30');
    for (const bad of ['', '0', '0,00', '-5', '12.345', 'abc', '1e3']) expect(normalizeAmount(bad), bad).toBeNull();
    expect(advanceErrors({ amount: '', paidAt: '2026-12-01', remaining: null, today: '2026-12-07' })).toEqual({ amount: 'amountRequired' });
    // a role without prices has no remaining to compare with: the server decides
    expect(advanceErrors({ amount: '99999.00', paidAt: '2026-12-01', remaining: null, today: '2026-12-07' })).toEqual({});
  });

  const SUBMIT = /^(Wystaw fakturę zaliczkową|Spróbuj ponownie)$/;
  it('sends the body with the Idempotency-Key; the key survives a 503 and changes after a 4xx', async () => {
    answers = [() => json(503, { code: 'DEPENDENCY_UNAVAILABLE' }), () => json(409, { code: 'INVOICE_ORDER_STATUS_INVALID' }), () => json(503, {})];
    renderDialog();
    fireEvent.change(screen.getByRole('textbox', { name: 'Kwota zaliczki brutto' }), { target: { value: '100,5' } });
    fireEvent.change(screen.getByLabelText('Data wpłaty'), { target: { value: '2026-12-01' } });
    const submit = async (n: number) => {
      fireEvent.click(screen.getByRole('button', { name: SUBMIT }));
      await waitFor(() => expect(calls.filter(c => c.method === 'POST')).toHaveLength(n));
      // the answer has been handled once the dialog shows its error
      await waitFor(() => expect(screen.getAllByRole('alert').length).toBeGreaterThan(0));
      await new Promise(r => setTimeout(r, 40));
      await waitFor(() => expect((screen.getByRole('button', { name: SUBMIT }) as HTMLButtonElement).disabled).toBe(false));
      if (n === 2) {
        // a 409 is a definite answer: the fields are editable again
        expect(screen.queryByTestId('outcome-unknown')).toBeNull();
        expect((screen.getByRole('textbox', { name: 'Kwota zaliczki brutto' }) as HTMLInputElement).disabled).toBe(false);
      }
      if (n === 1) {
        // the outcome of the 503 is unknown: the fields are locked and only the same request may go again
        expect(screen.getByTestId('outcome-unknown')).toBeTruthy();
        expect((screen.getByRole('textbox', { name: 'Kwota zaliczki brutto' }) as HTMLInputElement).disabled).toBe(true);
        expect(screen.queryByRole('button', { name: 'Wystaw fakturę zaliczkową' })).toBeNull();
      }
    };
    for (let n = 1; n <= 3; n += 1) await submit(n);
    const posts = calls.filter(c => c.method === 'POST');
    expect(posts[0]!.body).toEqual({ salesOrderId: 'so-1', kind: 'ADVANCE', amountGross: '100.50', paidAt: '2026-12-01' });
    const keys = posts.map(c => c.headers['Idempotency-Key']);
    expect(keys[1]).toBe(keys[0]); // 503
    expect(keys[2]).not.toBe(keys[1]); // after the 409
  });
});
