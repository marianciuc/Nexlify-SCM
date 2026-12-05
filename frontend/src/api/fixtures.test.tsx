import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { usePlanUsage, useSubscription, useChangeSubscription } from './company';
import { resetAllFixtures } from './fixture-store';
import { FIXTURES_OVERRIDE_KEY, fixturesEnabled, setFixturesOverride } from './fixtures-mode';
import { useConfirmReceiptMutation, usePurchaseOrdersQuery } from './orders/purchase-queries';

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
    const { result } = renderHook(() => usePurchaseOrdersQuery(), { wrapper: wrapper() });
    await waitFor(() => expect(result.current.isError).toBe(true));
    expect(result.current.data).toBeUndefined();
  });

  it('fixture mutations update the store and the screen data', async () => {
    setFixturesOverride(true);
    global.fetch = vi.fn();
    const Wrapper = wrapper();
    const { result } = renderHook(
      () => ({ orders: usePurchaseOrdersQuery(), confirm: useConfirmReceiptMutation() }),
      { wrapper: Wrapper },
    );
    await waitFor(() => expect(result.current.orders.isSuccess).toBe(true));
    const delivered = result.current.orders.data!.find((o) => o.status === 'DELIVERED');
    expect(delivered).toBeDefined();
    const orderId = delivered!.id;

    await act(() => result.current.confirm.mutateAsync({ orderId }));

    await waitFor(() =>
      expect(result.current.orders.data!.find((o) => o.id === orderId)?.status).toBe('COMPLETED'),
    );
    expect(global.fetch).not.toHaveBeenCalled();
  });

  it('demo subscription is MAGAZYN_PRO with the MARKET module and can be changed', async () => {
    setFixturesOverride(true);
    global.fetch = vi.fn();
    const { result } = renderHook(
      () => ({ sub: useSubscription(), usage: usePlanUsage(), change: useChangeSubscription() }),
      { wrapper: wrapper() },
    );
    await waitFor(() => expect(result.current.sub.isSuccess).toBe(true));
    expect(result.current.sub.data).toMatchObject({ plan: 'MAGAZYN_PRO', modules: ['MARKET'] });
    await waitFor(() => expect(result.current.usage.isSuccess).toBe(true));

    await act(() => result.current.change.mutateAsync({ plan: 'START', modules: [] }));
    await waitFor(() => expect(result.current.sub.data).toMatchObject({ plan: 'START', modules: [], maxWarehouses: 1 }));
    expect(global.fetch).not.toHaveBeenCalled();
  });
});
