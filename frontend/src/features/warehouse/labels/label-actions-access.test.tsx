import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import {
  RouterProvider,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
} from '@tanstack/react-router';
import { cleanup, render, screen } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';
import { BatchTraceScreen } from '../batches/BatchTraceScreen';
import { DocumentDetailScreen } from '../documents/DocumentDetailScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

const asRole = (role: string) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: 'u1@example.com', firstName: 'Jan', lastName: 'Kowalski', companyId: 'c1', roles: [role] },
  });

/** The screens use router hooks and links: render them inside a real (memory) router. */
function wrap(node: React.ReactNode) {
  const root = createRootRoute({
    component: () => (
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        {node}
      </QueryClientProvider>
    ),
  });
  const router = createRouter({
    routeTree: root.addChildren([createRoute({ getParentRoute: () => root, path: '/' })]),
    history: createMemoryHistory({ initialEntries: ['/'] }),
  });
  render(<RouterProvider router={router} />);
}

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(resetAllFixtures);
afterEach(cleanup);

describe('label actions are offered only to roles the label endpoints accept (labels.print)', () => {
  it('a posted PZ: the supervisor gets "Drukuj etykiety", the finance role (403 on the server) does not', async () => {
    asRole('WAREHOUSE_SUPERVISOR');
    wrap(<DocumentDetailScreen docId='PZ/SZC1/2026/11/0042' />);
    expect(await screen.findByRole('button', { name: /Drukuj etykiety/ })).toBeTruthy();
    cleanup();

    asRole('COMPANY_FINANCE');
    wrap(<DocumentDetailScreen docId='PZ/SZC1/2026/11/0042' />);
    await screen.findByRole('button', { name: /PDF/ });
    expect(screen.queryByRole('button', { name: /Drukuj etykiety/ })).toBeNull();
  });

  it('a batch: the operator gets "Drukuj etykiety", the sales manager (403 on the server) does not', async () => {
    asRole('WAREHOUSE_OPERATOR');
    wrap(<BatchTraceScreen batchId='F-2611-07' />);
    expect(await screen.findByRole('button', { name: /Drukuj etykiety/ })).toBeTruthy();
    cleanup();

    asRole('SALES_MANAGER');
    wrap(<BatchTraceScreen batchId='F-2611-07' />);
    await screen.findByRole('button', { name: /Eksport|Eksportuj/ });
    expect(screen.queryByRole('button', { name: /Drukuj etykiety/ })).toBeNull();
  });
});
