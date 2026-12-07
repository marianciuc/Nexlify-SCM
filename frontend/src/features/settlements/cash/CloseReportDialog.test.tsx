import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { CashRegisterView } from '@/api/billing/settlements-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { json, signIn, type Call } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { CloseReportDialog } from './CloseReportDialog';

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

const register = { id: 'reg-k1', code: 'K1', name: 'Kasa', openFrom: '2026-12-03' } as CashRegisterView;
let calls: Call[] = [];
let posts: Array<() => Response> = [];

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_ADMIN']);
  calls = [];
  posts = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      calls.push({ url: String(input), method: init?.method ?? 'GET', body: typeof init?.body === 'string' ? JSON.parse(init.body) : null, headers: (init?.headers ?? {}) as Record<string, string> });
      return init?.method === 'POST' && posts.length > 0 ? posts.shift()!() : json(404, {});
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const renderDialog = (onClosed = vi.fn()) => {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <CloseReportDialog open onOpenChange={() => undefined} register={register} onClosed={onClosed} />
    </QueryClientProvider>
  );
  return onClosed;
};
const SUBMIT = /^(Zamknij raport|Spróbuj ponownie)$/;
const posted = () => calls.filter(c => c.method === 'POST');

describe('CloseReportDialog', () => {
  it('refusesADayBeforeTheOpenPeriod', async () => {
    renderDialog();
    fireEvent.change(screen.getByLabelText('Ostatni dzień raportu'), { target: { value: '2026-12-01' } });
    fireEvent.click(screen.getByRole('button', { name: SUBMIT }));
    expect(await screen.findByText('Raport nie może kończyć się przed 03.12.2026.')).toBeTruthy();
    expect(posted()).toHaveLength(0);
  });

  it('sendsThePeriodEndAndKeepsTheKeyWhileTheOutcomeIsUnknown', async () => {
    posts = [() => json(503, {}), () => json(201, { id: 'rk', number: 'RK/K1/2026/002' })];
    const onClosed = renderDialog();
    fireEvent.click(screen.getByRole('button', { name: SUBMIT }));
    await waitFor(() => expect(screen.getByTestId('outcome-unknown')).toBeTruthy());
    fireEvent.click(await screen.findByRole('button', { name: 'Spróbuj ponownie' }));
    await waitFor(() => expect(onClosed).toHaveBeenCalled());
    const [first, second] = posted();
    expect(first!.body).toHaveProperty('periodTo');
    expect(second!.body).toEqual(first!.body);
    expect(second!.headers['Idempotency-Key']).toBe(first!.headers['Idempotency-Key']);
  });

  it('showsPolishCopyForARefusal', async () => {
    posts = [() => json(409, { code: 'CASH_REPORT_PERIOD_INVALID' })];
    renderDialog();
    fireEvent.click(screen.getByRole('button', { name: SUBMIT }));
    expect(await screen.findByText('Nieprawidłowy koniec okresu raportu')).toBeTruthy();
  });
});
