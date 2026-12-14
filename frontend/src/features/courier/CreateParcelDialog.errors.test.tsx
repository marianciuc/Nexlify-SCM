import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '@/api/http';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { CreateParcelDialog } from './CreateParcelDialog';

const http = vi.fn();
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/http', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/http')>()),
  http: (...args: unknown[]) => http(...args),
}));

const CONFIG = { provider: 'INPOST', live: true, simulation: false, pricePerLabel: 8.9, currency: 'PLN', services: ['LOCKER', 'COURIER'], parcelSizes: ['A', 'B', 'C'] };

function answer(create: () => Promise<unknown>) {
  http.mockImplementation((path: string, options?: { method?: string }) => {
    if (typeof path === 'string' && path.endsWith('/config')) return Promise.resolve(CONFIG);
    if (options?.method === 'POST') return create();
    return Promise.resolve({ content: [] });
  });
}

function fill() {
  const type = (label: RegExp, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
  type(/^Waga/, '1,5');
  type(/^Imię/, 'Ewa');
  type(/^Nazwisko/, 'Lis');
  type(/^E-mail/, 'ewa@example.pl');
  type(/^Telefon/, '600100200');
  type(/^Kod paczkomatu/, 'KRA010');
}

function renderDialog() {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <CreateParcelDialog open onOpenChange={() => undefined} />
    </QueryClientProvider>
  );
}

beforeAll(async () => {
  Element.prototype.scrollIntoView ??= () => undefined;
  globalThis.ResizeObserver ??= class {
    observe() {}
    unobserve() {}
    disconnect() {}
  } as unknown as typeof ResizeObserver;
  await initTestI18n('pl');
});
beforeEach(() => http.mockReset());
afterEach(cleanup);

describe('CreateParcelDialog server answers (WS-7)', () => {
  it('namesTheCarrierAndThePriceOfTheLabel', async () => {
    answer(() => Promise.resolve({}));
    renderDialog();
    expect(await screen.findByText(/Przewoźnik: InPost ShipX\. Pierwsze pobranie etykiety kosztuje 8,90/)).toBeTruthy();
  });

  it('aFieldErrorOfTheServerStaysUnderItsField', async () => {
    answer(() =>
      Promise.reject(new ApiError({ status: 400, code: 'VALIDATION_FAILED', detail: 'x', errors: [{ field: 'receiver.email', message: 'Niepoprawny adres e-mail' }] }))
    );
    renderDialog();
    fill();
    fireEvent.click(screen.getByRole('button', { name: 'Utwórz przesyłkę' }));
    expect(await screen.findByText('Niepoprawny adres e-mail')).toBeTruthy();
    expect(screen.queryByText('Nie udało się wykonać operacji')).toBeNull();
  });

  it('aCarrierRejectionIsAPolishBannerWithTheCarriersText', async () => {
    answer(() => Promise.reject(new ApiError({ status: 422, code: 'COURIER_PROVIDER_REJECTED', detail: 'target_point: not found' })));
    renderDialog();
    fill();
    fireEvent.click(screen.getByRole('button', { name: 'Utwórz przesyłkę' }));
    expect(await screen.findByText('Przewoźnik odrzucił przesyłkę')).toBeTruthy();
    expect(screen.getByText(/Odpowiedź przewoźnika: target_point: not found/)).toBeTruthy();
    expect(screen.queryByText(/COURIER_PROVIDER_REJECTED/)).toBeNull();
  });

  it('theCreateRequestCarriesWholeGramsAndTheLocker', async () => {
    answer(() => Promise.resolve({ id: 'cr-9' }));
    renderDialog();
    fill();
    fireEvent.click(screen.getByRole('button', { name: 'Utwórz przesyłkę' }));
    await waitFor(() => expect(http.mock.calls.some(c => (c[1] as { method?: string } | undefined)?.method === 'POST')).toBe(true));
    const post = http.mock.calls.find(c => (c[1] as { method?: string } | undefined)?.method === 'POST')!;
    expect(post[0]).toBe('/api/v1/logistics/courier/shipments');
    expect(post[1].body).toMatchObject({ sourceType: 'MANUAL', service: 'LOCKER', parcelSize: 'A', weightGrams: 1500, lockerCode: 'KRA010', receiver: { firstName: 'Ewa', phone: '600100200' } });
  });

  it('theTransportPoolIsOnlyCalledOnceTheOrderSourceIsChosen', async () => {
    http.mockImplementation((path: string) => {
      if (typeof path === 'string' && path.endsWith('/config')) return Promise.resolve(CONFIG);
      if (typeof path === 'string' && path.endsWith('/logistics/pool')) {
        return Promise.resolve([
          { id: 'sh-1', number: 'DW/2026/12/0001', receiver: 'Sklep Kraków', kind: 'ORDER', status: 'READY_FOR_PLANNING' },
          { id: 'sh-2', number: 'DW/2026/12/0002', receiver: 'Inny', kind: 'DIRECT', status: 'READY_FOR_PLANNING' },
        ]);
      }
      return Promise.resolve({ content: [] });
    });
    renderDialog();
    await screen.findByRole('radio', { name: 'Bez powiązania' });
    const poolCalls = () => http.mock.calls.filter(c => String(c[0]).endsWith('/logistics/pool')).length;
    expect(poolCalls()).toBe(0);
    fireEvent.click(screen.getByRole('radio', { name: 'Zamówienie rynkowe z dostawą własną' }));
    await waitFor(() => expect(poolCalls()).toBe(1));
    fireEvent.keyDown(screen.getByRole('combobox', { name: 'Przesyłka z puli' }), { key: 'Enter' });
    expect(await screen.findByRole('option', { name: 'DW/2026/12/0001 · Sklep Kraków' })).toBeTruthy();
    // only seller-carried marketplace shipments are offered
    expect(screen.queryByRole('option', { name: /DW\/2026\/12\/0002/ })).toBeNull();
  });
});
