import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from '@tanstack/react-router';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { HistoryScreen, validateHistorySearch } from './HistoryScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

/** The table renders each row twice (desktop row, mobile card): take the table row. */
async function rowOf(text: string) {
  const row = (await screen.findAllByText(text)).map(el => el.closest('tr')).find(Boolean);
  if (!row) throw new Error(`no table row for ${text}`);
  return row;
}

function renderAt(url: string) {
  const root = createRootRoute({
    component: () => (
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <HistoryScreen />
      </QueryClientProvider>
    ),
  });
  const history = createRoute({ getParentRoute: () => root, path: '/transport/history', validateSearch: validateHistorySearch });
  const router = createRouter({
    routeTree: root.addChildren([history]),
    history: createMemoryHistory({ initialEntries: [url] }),
  });
  render(<RouterProvider router={router} />);
  return router;
}

beforeAll(() => initTestI18n('pl'));
beforeEach(resetAllFixtures);
afterEach(cleanup);

describe('HistoryScreen (SCR-TR12)', () => {
  it('rowsShowBeforeAfterAndAuthor', async () => {
    renderAt('/transport/history');
    const row = await rowOf('Zmieniono pojazd · ZS 4521K');
    expect(within(row).getByText('jan.kowalski@mega-trade.pl')).toBeTruthy();
    // before -> after of the changed fields: depot SZC1 -> WAW1
    const diff = within(row).getByTestId('change-diff');
    expect(within(diff).getByText('SZC1')).toBeTruthy();
    expect(within(diff).getByText('WAW1')).toBeTruthy();
    expect(within(diff).getAllByLabelText('zmieniono na').length).toBe(2);
    // a creation lists the new values only
    const created = await rowOf('Dodano pojazd · ZS 4521K');
    expect(within(created).queryByLabelText('zmieniono na')).toBeNull();
  });

  it('filtersInSearchParams', async () => {
    const router = renderAt('/transport/history?type=DRIVER');
    await rowOf('Powiązano kierowcę · Tomasz Mazur');
    expect(screen.queryByText('Zmieniono pojazd · ZS 4521K')).toBeNull();

    // the author box writes to the URL (after its pause) and narrows the list
    fireEvent.change(screen.getByLabelText('Autor'), { target: { value: 'system' } });
    await waitFor(() => expect(router.state.location.search).toMatchObject({ type: 'DRIVER', actor: 'system' }), { timeout: 3000 });
    await rowOf('Powiązano kierowcę · Tomasz Mazur');
  });

  it('dropsMalformedSearchValues', () => {
    expect(validateHistorySearch({ type: 'BOGUS', from: '08.12.2026', to: '2026-12-08', actor: 'a@b.pl' })).toEqual({
      to: '2026-12-08',
      actor: 'a@b.pl',
    });
  });
});
