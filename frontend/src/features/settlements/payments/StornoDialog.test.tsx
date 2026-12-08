import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { CashRegisterView, PaymentView } from '@/api/billing/settlements-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { json, signIn, type Call } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { warsawToday } from './payment-dialog-model';
import { StornoDialog } from './StornoDialog';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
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

const payment = {
  id: 'pay-kp-1', number: 'KP/K1/2026/0001', direction: 'IN', method: 'CASH', docType: 'KP', amount: '800.00', register: { id: 'reg-k1', code: 'K1', name: 'Kasa główna' },
} as PaymentView;
let openFrom = '2026-12-03';
let registerLoads = true;
let calls: Call[] = [];
let posts: Array<() => Response> = [];

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_ADMIN']);
  openFrom = '2026-12-03';
  registerLoads = true;
  calls = [];
  posts = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const method = init?.method ?? 'GET';
      calls.push({ url: String(input), method, body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null, headers: (init?.headers ?? {}) as Record<string, string> });
      if (method === 'POST') return posts.length > 0 ? posts.shift()!() : json(201, payment);
      if (String(input).includes('/cash-registers/reg-k1')) return !registerLoads ? json(404, {}) : json(200, { id: 'reg-k1', code: 'K1', openFrom } as CashRegisterView);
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
      <StornoDialog payment={payment} open onOpenChange={() => undefined} />
    </QueryClientProvider>
  );
}
const dialog = () => screen.getByRole('dialog');
const send = () => fireEvent.click(within(dialog()).getByRole('button', { name: 'Wystaw storno' }));
const posted = () => calls.filter(c => c.method === 'POST');

describe('StornoDialog', () => {
  it('dateIsTodayByDefaultWithTheOpenPeriodHint', async () => {
    show();
    expect(await screen.findByText(/Okres kasy otwarty od 03\.12\.2026/)).toBeTruthy();
    expect((screen.getByLabelText('Data storna') as HTMLInputElement).value).toBe(warsawToday());
  });

  it('sendsDateAndTrimmedReasonUnderOneKey', async () => {
    show();
    await screen.findByText(/Okres kasy otwarty od/);
    fireEvent.change(within(dialog()).getByRole('textbox', { name: 'Powód' }), { target: { value: ' Błędna kwota ' } });
    send();
    await waitFor(() => expect(posted()).toHaveLength(1));
    expect(posted()[0]!.url).toContain('/payment-journal/pay-kp-1/storno');
    expect(posted()[0]!.body).toEqual({ date: warsawToday(), reason: 'Błędna kwota' });
    expect(posted()[0]!.headers['Idempotency-Key']).toBeTruthy();
  });

  it('refusesAReasonlessOrClosedPeriodDateInline', async () => {
    show();
    await screen.findByText(/Okres kasy otwarty od/);
    send();
    expect(await within(dialog()).findByText('Podaj powód.')).toBeTruthy();
    fireEvent.change(within(dialog()).getByRole('textbox', { name: 'Powód' }), { target: { value: 'Błąd' } });
    fireEvent.change(screen.getByLabelText('Data storna'), { target: { value: '2026-12-02' } });
    expect(await within(dialog()).findByText(/zamknięty; wybierz datę od 03\.12\.2026/)).toBeTruthy();
    send();
    expect(posted()).toHaveLength(0);
    fireEvent.change(screen.getByLabelText('Data storna'), { target: { value: '2999-01-01' } });
    expect(await within(dialog()).findByText('Data nie może być z przyszłości.')).toBeTruthy();
  });

  it('showsAClosedTodayPeriodAsASentenceNotACode', async () => {
    openFrom = '2999-01-01';
    show();
    expect(await screen.findByText(/Raport tej kasy jest zamknięty do dziś/)).toBeTruthy();
    fireEvent.change(within(dialog()).getByRole('textbox', { name: 'Powód' }), { target: { value: 'Błąd' } });
    send();
    expect(posted()).toHaveLength(0);
  });

  it('serverRefusalIsPlainPolish', async () => {
    show();
    await screen.findByText(/Okres kasy otwarty od/);
    posts = [() => json(409, { status: 409, code: 'CASH_STORNO_NOT_ALLOWED', title: 'x' })];
    fireEvent.change(within(dialog()).getByRole('textbox', { name: 'Powód' }), { target: { value: 'Błąd' } });
    send();
    expect(await within(dialog()).findByText('Nie można wystawić storna')).toBeTruthy();
    expect(dialog().textContent).not.toContain('CASH_STORNO_NOT_ALLOWED');
  });

  it('stillSendsWhenTheRegisterCouldNotBeLoadedAndTheServerDecides', async () => {
    registerLoads = false;
    show();
    fireEvent.change(within(dialog()).getByRole('textbox', { name: 'Powód' }), { target: { value: 'Błąd' } });
    send();
    await waitFor(() => expect(posted()).toHaveLength(1));
    expect(posted()[0]!.body).toEqual({ date: warsawToday(), reason: 'Błąd' });
  });
});
