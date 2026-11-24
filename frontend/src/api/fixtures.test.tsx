import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from './fixture-store';
import { FIXTURES_OVERRIDE_KEY, fixturesEnabled, setFixturesOverride } from './fixtures-mode';
import { useCreateClaimMutation, useClaimsQuery, useOrdersQuery } from './orders';

function wrapper() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  function TestQueryProvider({ children }: { children: ReactNode }) {
    return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
  }
  return TestQueryProvider;
}

describe('fixtures mode', () => {
  const originalFetch = global.fetch;

  beforeEach(() => {
    localStorage.clear();
    resetAllFixtures();
  });

  afterEach(() => {
    global.fetch = originalFetch;
    vi.restoreAllMocks();
  });

  it('is off by default in unit tests and toggled by the dev override', () => {
    expect(fixturesEnabled()).toBe(false);
    setFixturesOverride(true);
    expect(localStorage.getItem(FIXTURES_OVERRIDE_KEY)).toBe('true');
    expect(fixturesEnabled()).toBe(true);
    setFixturesOverride(null);
    expect(fixturesEnabled()).toBe(false);
  });

  it('surfaces API errors instead of falling back to fixtures', async () => {
    global.fetch = vi.fn().mockResolvedValue(new Response('', { status: 500 }));
    const { result } = renderHook(() => useOrdersQuery(), { wrapper: wrapper() });
    await waitFor(() => expect(result.current.isError).toBe(true));
    expect(result.current.data).toBeUndefined();
  });

  it('fixture mutations update the store and the screen data', async () => {
    setFixturesOverride(true);
    global.fetch = vi.fn();
    const Wrapper = wrapper();
    const { result } = renderHook(
      () => ({ claims: useClaimsQuery(), orders: useOrdersQuery(), create: useCreateClaimMutation() }),
      { wrapper: Wrapper },
    );
    await waitFor(() => expect(result.current.claims.isSuccess && result.current.orders.isSuccess).toBe(true));
    const before = result.current.claims.data!.length;
    const orderNumber = result.current.orders.data![0]!.orderNumber;

    await act(() => result.current.create.mutateAsync({ orderNumber, reason: 'Uszkodzona paleta' }));

    await waitFor(() => expect(result.current.claims.data!.length).toBe(before + 1));
    await waitFor(() =>
      expect(result.current.orders.data!.find((o) => o.orderNumber === orderNumber)?.status).toBe('DISPUTED'),
    );
    expect(global.fetch).not.toHaveBeenCalled();
  });
});
