import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from '@tanstack/react-router';
import { cleanup, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { FleetScreen } from '../fleet/FleetScreen';

import { logisticsBaseOf } from './base';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

function renderAt(path: string) {
  const root = createRootRoute({
    component: () => (
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <FleetScreen />
      </QueryClientProvider>
    ),
  });
  const router = createRouter({
    routeTree: root.addChildren([createRoute({ getParentRoute: () => root, path: '/$' })]),
    history: createMemoryHistory({ initialEntries: [path] }),
  });
  render(<RouterProvider router={router} />);
}

beforeAll(() => initTestI18n('pl'));
beforeEach(resetAllFixtures);
afterEach(cleanup);

describe('logistics base path (WS-6)', () => {
  it('resolvesTheBaseFromTheWorkspace', () => {
    expect(logisticsBaseOf('/transport/fleet')).toBe('/transport');
    expect(logisticsBaseOf('/logistics/fleet')).toBe('/logistics');
  });

  it('fleetScreenUnderTransportLinksToTransport', async () => {
    renderAt('/transport/fleet');
    const depots = await screen.findByRole('link', { name: /Bazy/ });
    expect(depots.getAttribute('href')).toBe('/transport/depots');
    // the vehicle-class catalogue is platform-only: no link in the partner twin
    expect(document.querySelector('a[href*="/fleet/types"]')).toBeNull();
    await waitFor(() => expect(document.querySelectorAll('a[href^="/logistics"]').length).toBe(0));
  });

  it('fleetScreenUnderLogisticsKeepsLogistics', async () => {
    renderAt('/logistics/fleet');
    const depots = await screen.findByRole('link', { name: /Bazy/ });
    expect(depots.getAttribute('href')).toBe('/logistics/depots');
    expect(document.querySelector('a[href="/logistics/fleet/types"]')).not.toBeNull();
  });
});
