import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from '@tanstack/react-router';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { CourierListScreen } from './CourierListScreen';

const access = vi.hoisted(() => ({ allowed: true }));
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('./access', () => ({ useCourierAccess: () => access.allowed }));

/** The table renders each row twice (desktop row, mobile card): take the table rows. */
const tableRows = () => screen.getAllByRole('row').filter(r => within(r).queryAllByRole('cell').length > 0);

function renderList() {
  const root = createRootRoute({
    component: () => (
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <CourierListScreen />
      </QueryClientProvider>
    ),
  });
  const list = createRoute({ getParentRoute: () => root, path: '/supplier/couriers' });
  const detail = createRoute({ getParentRoute: () => root, path: '/supplier/couriers/$id', component: () => <p>Karta przesyłki</p> });
  const router = createRouter({
    routeTree: root.addChildren([list, detail]),
    history: createMemoryHistory({ initialEntries: ['/supplier/couriers'] }),
  });
  render(<RouterProvider router={router} />);
  return router;
}

beforeAll(async () => {
  globalThis.ResizeObserver ??= class {
    observe() {}
    unobserve() {}
    disconnect() {}
  } as unknown as typeof ResizeObserver;
  await initTestI18n('pl');
});
beforeEach(() => {
  resetAllFixtures();
  access.allowed = true;
});
afterEach(cleanup);

describe('CourierListScreen (WS-7)', () => {
  it('listsParcelsWithStatusAndDestination', async () => {
    renderList();
    expect(await screen.findByRole('heading', { name: 'Przesyłki kurierskie' })).toBeTruthy();
    await waitFor(() => expect(tableRows()).toHaveLength(2));
    const [first] = tableRows();
    expect(within(first!).getByText('KUR/2026/12/0002')).toBeTruthy();
    expect(within(first!).getByText('W drodze')).toBeTruthy();
    expect(within(first!).getByText('Paczkomat · KRA010')).toBeTruthy();
    expect(screen.getByTestId('courier-simulation-notice')).toBeTruthy();
  });

  it('filtersByStatus', async () => {
    renderList();
    await waitFor(() => expect(tableRows()).toHaveLength(2));
    fireEvent.keyDown(screen.getByRole('button', { name: /^Status/ }), { key: 'Enter' });
    fireEvent.click(await screen.findByRole('menuitemradio', { name: 'Doręczona' }));
    await waitFor(() => expect(tableRows()).toHaveLength(1));
    expect(within(tableRows()[0]!).getByText('KUR/2026/12/0001')).toBeTruthy();
  });

  it('aRowOpensTheParcel', async () => {
    const router = renderList();
    await waitFor(() => expect(tableRows()).toHaveLength(2));
    fireEvent.click(within(tableRows()[0]!).getByText('KUR/2026/12/0002'));
    await waitFor(() => expect(router.state.location.pathname).toBe('/supplier/couriers/cr-fixture-2'));
  });

  it('newParcelOpensTheForm', async () => {
    renderList();
    fireEvent.click(await screen.findByRole('button', { name: 'Nowa przesyłka' }));
    expect(await screen.findByRole('dialog', { name: 'Nowa przesyłka kurierska' })).toBeTruthy();
  });

  it('withoutTheModuleNothingIsListed', async () => {
    access.allowed = false;
    renderList();
    expect((await screen.findAllByText('Ta sekcja nie jest dostępna dla Twojej roli lub planu.')).length).toBeGreaterThan(0);
    expect(screen.queryByRole('button', { name: 'Nowa przesyłka' })).toBeNull();
  });
});
