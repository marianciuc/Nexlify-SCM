import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import {
  RouterProvider,
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
} from '@tanstack/react-router';
import { cleanup, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { stocktakeFixtures } from '@/api/warehouse/stocktakes';
import { useCrumbLabelStore } from '@/components/navigation/crumb-label';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { StocktakeSheetScreen } from './StocktakeSheetScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

const ME = '11111111-1111-4111-8111-111111111111';
const ID = 'INW/SZC1/2026/11/0004';

function renderSheet() {
  const root = createRootRoute({
    component: () => (
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <StocktakeSheetScreen stocktakeId={ID} />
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
beforeEach(() => {
  resetAllFixtures();
  useCrumbLabelStore.setState({ labels: {} });
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: ME, email: 'jan@example.com', firstName: 'Jan', lastName: 'Kowalski', companyId: 'c1', roles: ['WAREHOUSE_SUPERVISOR'] },
  });
});
afterEach(cleanup);

describe('StocktakeSheetScreen (SCR-312)', () => {
  it('captions an added line with who added it and when', async () => {
    stocktakeFixtures.update(
      s => s.id === ID,
      s => ({
        ...s,
        lines: [
          ...s.lines,
          {
            id: 'added-1',
            location: 'A-01-1',
            batchNo: 'INW-1',
            productName: 'Taśma znaleziona na półce',
            expected: 0,
            counted: 5,
            unitCost: '0.00',
            added: true,
            addedBy: ME,
            addedAt: '2026-11-22T10:15:00Z',
          },
        ],
      })
    );
    renderSheet();
    const caption = (await screen.findAllByTestId('added-line'))[0]!;
    expect(caption.textContent).toContain('Dodana ręcznie');
    expect(caption.textContent).toContain('Jan Kowalski');
    expect(caption.textContent).toMatch(/2026/);
    expect(caption.textContent).not.toContain(ME);
  });

  it('puts the stocktake number, not the URL id, into the breadcrumb label', async () => {
    renderSheet();
    await waitFor(() => expect(Object.values(useCrumbLabelStore.getState().labels)).toContain(ID));
  });
});
