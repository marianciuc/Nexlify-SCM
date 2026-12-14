import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from '@tanstack/react-router';
import { cleanup, fireEvent, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { useRetireVehicleMutation } from '@/api/logistics';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { FleetScreen } from './FleetScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
const scope = vi.hoisted(() => ({
  data: {
    kind: 'PARTNER',
    carrierId: 'c1',
    companyName: 'Mega-Trade Kraków',
    module: { enabled: true },
    activeVehicles: 2,
    pricePerVehicle: '39.00',
  },
}));
vi.mock('@/api/logistics/scope', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/logistics/scope')>()),
  useCarrierScope: () => ({ data: scope.data }),
}));

const client = () => new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });

function renderFleet() {
  const queryClient = client();
  const root = createRootRoute({
    component: () => (
      <QueryClientProvider client={queryClient}>
        <FleetScreen />
      </QueryClientProvider>
    ),
  });
  const router = createRouter({
    routeTree: root.addChildren([createRoute({ getParentRoute: () => root, path: '/$' })]),
    history: createMemoryHistory({ initialEntries: ['/transport/fleet'] }),
  });
  render(<RouterProvider router={router} />);
}

const table = () => screen.getByRole('table', { name: /Flota|Pojazdy|pojazdów/i });
const rowOf = (plate: string) => within(table()).getByText(plate).closest('tr') as HTMLElement;

beforeAll(() => initTestI18n('pl'));
beforeEach(resetAllFixtures);
afterEach(cleanup);

describe('FleetScreen of a partner (SCR-TR07)', () => {
  it('retireActionAndPriceLine', async () => {
    renderFleet();
    // price line: vehicles x per-vehicle price = month (non-breaking spaces are spaces to the reader)
    const line = await screen.findByTestId('vehicle-price-line');
    expect(line.textContent?.replace(/\s/g, ' ')).toContain('2 pojazdy × 39 zł = 78 zł/mies.');

    // a vehicle without a trip can be retired after confirming; it stays in the list as "Wycofany"
    await waitFor(() => expect(within(table()).getByText('KR 9902A')).toBeTruthy());
    fireEvent.keyDown(within(rowOf('KR 9902A')).getByRole('button', { name: 'Akcje wiersza' }), { key: 'Enter' });
    fireEvent.click(await screen.findByRole('menuitem', { name: 'Wycofaj' }));
    expect(await screen.findByText('Wycofać pojazd KR 9902A?')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Wycofaj pojazd' }));
    await waitFor(() => expect(within(rowOf('KR 9902A')).getByText('Wycofany')).toBeTruthy());

    // a retired vehicle offers no second "Wycofaj"
    fireEvent.keyDown(within(rowOf('KR 9902A')).getByRole('button', { name: 'Akcje wiersza' }), { key: 'Enter' });
    await screen.findByRole('menuitem', { name: 'Edytuj' });
    expect(screen.queryByRole('menuitem', { name: 'Wycofaj' })).toBeNull();
  });

  it('refusesToRetireAVehicleWithATrip', async () => {
    const wrapper = ({ children }: { children: React.ReactNode }) => (
      <QueryClientProvider client={client()}>{children}</QueryClientProvider>
    );
    const { result } = renderHook(() => useRetireVehicleMutation(), { wrapper });
    await expect(result.current.mutateAsync('zs-4521k')).rejects.toMatchObject({
      status: 409,
      code: 'VEHICLE_ALREADY_ASSIGNED',
    });
  });
});
