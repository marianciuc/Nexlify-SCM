import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, render, renderHook, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { useMarketEnabled } from '@/api/company';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import { WarehousesScreen } from '@/features/warehouse/warehouses/WarehousesScreen';

import { useCompanyBannerVisible } from './CompanyStatusBanner';

const state = vi.hoisted(() => ({ modules: [] as string[], fail: false }));

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/http', async (importOriginal) => {
  const original = await importOriginal<typeof import('@/api/http')>();
  return {
    ...original,
    http: vi.fn(async () => {
      if (state.fail) throw new original.ApiError({ status: 403, code: 'ACCESS_DENIED', detail: 'x' });
      return { plan: 'START', modules: state.modules, features: [], maxWarehouses: 1, maxUsers: 1, maxDocumentsPerMonth: 50, usedUsers: 1, changedAt: '2026-12-06T10:00:00Z' };
    }),
  };
});
vi.mock('@/api/warehouse/warehouses', () => ({
  useSellerWarehousesQuery: () => ({ data: [], isLoading: false, isError: false, refetch: vi.fn() }),
  useSaveSellerWarehouseMutation: () => ({ mutate: vi.fn(), reset: vi.fn(), isPending: false, error: null }),
}));
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  useSearch: () => ({}),
  useRouterState: () => ({ location: { pathname: '/', search: {}, hash: '' } }),
}));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

beforeAll(() => initTestI18n('pl'));
beforeEach(() => {
  state.modules = [];
  state.fail = false;
});
afterEach(cleanup);

describe('KYB banner visibility (warehouse works without verification)', () => {
  it('hidden for a company without MARKET', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const shared = ({ children }: { children: React.ReactNode }) => <QueryClientProvider client={client}>{children}</QueryClientProvider>;
    const { result } = renderHook(() => ({ visible: useCompanyBannerVisible(), market: useMarketEnabled() }), { wrapper: shared });
    expect(result.current.visible).toBe(false); // loading: no flash
    await waitFor(() => expect(result.current.market).toBe(false)); // subscription read: no MARKET
    expect(result.current.visible).toBe(false);
  });

  it('shown, unchanged, for a company with MARKET', async () => {
    state.modules = ['MARKET'];
    const { result } = renderHook(() => useCompanyBannerVisible(), { wrapper });
    await waitFor(() => expect(result.current).toBe(true));
  });

  it('shown when the subscription cannot be read', async () => {
    state.fail = true;
    const { result } = renderHook(() => useCompanyBannerVisible(), { wrapper });
    await waitFor(() => expect(result.current).toBe(true));
  });
});

describe('empty warehouse list copy', () => {
  it('does not mention selling without MARKET', async () => {
    render(<WarehousesScreen />, { wrapper });
    await waitFor(() => expect(screen.getByText('Dodaj pierwszy magazyn')).toBeTruthy());
    expect(screen.queryByText(/sprzedawać/)).toBeNull();
  });

  it('keeps "aby sprzedawać" with MARKET', async () => {
    state.modules = ['MARKET'];
    render(<WarehousesScreen />, { wrapper });
    await waitFor(() => expect(screen.getByText('Dodaj pierwszy magazyn, aby sprzedawać')).toBeTruthy());
  });
});
