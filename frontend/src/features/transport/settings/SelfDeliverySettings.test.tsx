import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import i18n from 'i18next';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { selfDeliveryFixtures, DEFAULT_SELF_DELIVERY } from '@/api/logistics/self-delivery';
import type { MapPanelProps } from '@/components/domain/logistics';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { SelfDeliverySettings, selfDeliveryExample, selfDeliveryPriceNet, zoneCircle } from './SelfDeliverySettings';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
// Leaflet does not draw in jsdom: the map shows what it was given
vi.mock('@/components/domain/logistics', () => ({
  MapPanel: (props: MapPanelProps) => (
    <div data-testid='map' data-zones={JSON.stringify(props.zones ?? [])} data-depots={JSON.stringify(props.depots ?? [])} />
  ),
}));

const plain = (text: string | null | undefined) => (text ?? '').replace(/\s/g, ' ');

function renderSettings() {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <SelfDeliverySettings />
    </QueryClientProvider>
  );
}

beforeAll(async () => {
  // Radix Checkbox measures itself; jsdom has no ResizeObserver.
  globalThis.ResizeObserver ??= class {
    observe() {}
    unobserve() {}
    disconnect() {}
  } as unknown as typeof ResizeObserver;
  await initTestI18n('pl');
});
beforeEach(() => {
  resetAllFixtures();
  selfDeliveryFixtures.set([{ ...DEFAULT_SELF_DELIVERY, depotCode: 'POZ1', basePriceNet: '60.00', pricePerKmNet: '2.20' }]);
});
afterEach(cleanup);

describe('SelfDeliverySettings (WS-6 §5.12, §14.1)', () => {
  it('exampleCalculation', async () => {
    // §14.1: 60,00 + 2,20 × 8,4 km = 78,48 zł netto
    expect(selfDeliveryPriceNet(60, 2.2, 8.4)).toBe(78.48);
    expect(plain(selfDeliveryExample(i18n.t.bind(i18n), 60, 2.2))).toBe('Przykład: 60,00 + 2,20 × 8,4 km = 78,48 zł netto');

    renderSettings();
    const example = await screen.findByTestId('self-delivery-example');
    expect(plain(example.textContent)).toBe('Przykład: 60,00 + 2,20 × 8,4 km = 78,48 zł netto');

    // the example follows the form
    fireEvent.change(screen.getByLabelText(/Cena za km netto/), { target: { value: '3' } });
    await waitFor(() =>
      expect(plain(screen.getByTestId('self-delivery-example').textContent)).toBe('Przykład: 60,00 + 3,00 × 8,4 km = 85,20 zł netto')
    );
  });

  it('zoneCircleRadius', async () => {
    expect(zoneCircle({ code: 'KRK', lat: 50.0275, lng: 20.0167 }, 50, 'Strefa')).toEqual({
      id: 'KRK',
      lat: 50.0275,
      lng: 20.0167,
      radiusMeters: 50_000,
      name: 'Strefa',
    });

    renderSettings();
    await waitFor(() => expect(JSON.parse(screen.getByTestId('map').dataset.zones ?? '[]')).toHaveLength(1));
    const [zone] = JSON.parse(screen.getByTestId('map').dataset.zones ?? '[]') as { id: string; radiusMeters: number; lat: number }[];
    expect(zone).toMatchObject({ id: 'POZ1', radiusMeters: 50_000, lat: 52.3842 });

    fireEvent.change(screen.getByLabelText(/Promień strefy/), { target: { value: '30' } });
    await waitFor(() =>
      expect((JSON.parse(screen.getByTestId('map').dataset.zones ?? '[]') as { radiusMeters: number }[])[0]?.radiusMeters).toBe(30_000)
    );
  });

  it('savesThePricesAsDecimalStrings', async () => {
    renderSettings();
    await screen.findByTestId('self-delivery-example');
    fireEvent.click(screen.getByRole('checkbox', { name: /Włącz dostawę własną/ }));
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz' }));
    await waitFor(() => expect(selfDeliveryFixtures.all()[0]?.enabled).toBe(true));
    expect(selfDeliveryFixtures.all()[0]).toMatchObject({ depotCode: 'POZ1', basePriceNet: '60.00', pricePerKmNet: '2.20', radiusKm: 50 });
  });
});
