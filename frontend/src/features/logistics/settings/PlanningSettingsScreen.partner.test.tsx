import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from '@tanstack/react-router';
import { cleanup, render, renderHook, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { usePlanningSettingsQuery } from '@/api/logistics';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { PlanningSettingsScreen } from './PlanningSettingsScreen';

const mocks = vi.hoisted(() => ({
  fixtures: true,
  kind: 'PARTNER' as 'PARTNER' | 'PLATFORM',
  http: vi.fn(),
}));
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => mocks.fixtures }));
vi.mock('@/api/http', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/http')>()),
  http: mocks.http,
}));
vi.mock('@/api/logistics/scope', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/logistics/scope')>()),
  useCarrierScope: () => ({
    data: { kind: mocks.kind, carrierId: 'c1', companyName: 'Mega-Trade', module: { enabled: true }, activeVehicles: 2, pricePerVehicle: '39.00' },
  }),
}));

const client = () => new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
const wrapper = ({ children }: { children: React.ReactNode }) => <QueryClientProvider client={client()}>{children}</QueryClientProvider>;

beforeAll(() => initTestI18n('pl'));
beforeEach(() => {
  resetAllFixtures();
  mocks.fixtures = true;
  mocks.kind = 'PARTNER';
  mocks.http.mockReset();
});
afterEach(cleanup);

describe('planning settings of a partner scope', () => {
  it('doesNotRequestThePlatformSettings', async () => {
    mocks.fixtures = false;
    mocks.http.mockResolvedValue({});
    const { result } = renderHook(() => usePlanningSettingsQuery(), { wrapper });
    await new Promise(resolve => setTimeout(resolve, 20));
    expect(result.current.fetchStatus).toBe('idle');
    expect(mocks.http).not.toHaveBeenCalledWith(expect.stringContaining('/planning/settings'));
  });

  it('requestsThemForThePlatform', async () => {
    mocks.fixtures = false;
    mocks.kind = 'PLATFORM';
    mocks.http.mockResolvedValue({ runTime: '15:00' });
    renderHook(() => usePlanningSettingsQuery(), { wrapper });
    await waitFor(() => expect(mocks.http).toHaveBeenCalledWith(expect.stringContaining('/planning/settings')));
  });

  it('screenShowsThePartnerRulesWithoutAnErrorBlock', async () => {
    const queryClient = client();
    const root = createRootRoute({
      component: () => (
        <QueryClientProvider client={queryClient}>
          <PlanningSettingsScreen />
        </QueryClientProvider>
      ),
    });
    const router = createRouter({
      routeTree: root.addChildren([createRoute({ getParentRoute: () => root, path: '/$' })]),
      history: createMemoryHistory({ initialEntries: ['/transport/settings'] }),
    });
    render(<RouterProvider router={router} />);
    const card = await screen.findByTestId('partner-planning-rules');
    expect(card.textContent).toContain('tylko ręcznie');
    expect(card.textContent?.replace(/\s/g, ' ')).toContain('10 s');
    expect(card.textContent).toContain('do 80 przesyłek');
    expect(card.textContent).toContain('jeden przebieg na 2 min');
    expect(screen.queryByText('Coś poszło nie tak')).toBeNull();
    expect(await screen.findByText('Stawki załogi')).toBeTruthy();
  });
});
