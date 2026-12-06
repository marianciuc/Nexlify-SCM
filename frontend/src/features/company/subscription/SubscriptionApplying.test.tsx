import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { PLAN_CATALOG_FIXTURE, type PlanUsage, type Subscription } from '@/api/company';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { APPLY_MAX_MS, APPLY_POLL_MS, SubscriptionScreen } from './SubscriptionScreen';

const state = vi.hoisted(() => ({
  subscription: null as unknown,
  usage: null as unknown,
  usageForbidden: false,
  toastSuccess: vi.fn(),
}));

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/components/overlays/toast', () => ({ toast: { success: state.toastSuccess, error: vi.fn() } }));
vi.mock('@/api/http', async (importOriginal) => {
  const original = await importOriginal<typeof import('@/api/http')>();
  return {
    ...original,
    http: vi.fn(async (path: string, options?: { method?: string }) => {
      if (path === '/api/v1/plans') return PLAN_CATALOG_FIXTURE;
      if (path === '/api/v1/inventory/plan-usage') {
        if (state.usageForbidden) throw new original.ApiError({ status: 403, code: 'ACCESS_DENIED', detail: 'x' });
        return state.usage;
      }
      if (options?.method === 'PUT') {
        state.subscription = { ...(state.subscription as object), plan: 'MAGAZYN', maxWarehouses: 3, maxUsers: 3, maxDocumentsPerMonth: null };
        return state.subscription;
      }
      return state.subscription;
    }),
  };
});
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

const START_SUB: Subscription = {
  plan: 'START',
  modules: [],
  features: [],
  maxWarehouses: 1,
  maxUsers: 1,
  maxDocumentsPerMonth: 50,
  usedUsers: 1,
  changedAt: '2026-12-06T10:00:00Z',
};
const usageFor = (maxWarehouses: number | null, maxDocumentsPerMonth: number | null, marketEnabled?: boolean): PlanUsage => ({
  warehouses: 1,
  maxWarehouses,
  documentsThisMonth: 0,
  maxDocumentsPerMonth,
  period: '2026-12',
  ...(marketEnabled === undefined ? {} : { marketEnabled }),
});

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

const refreshToken = vi.fn(async (_options?: { quiet?: boolean }) => true);
const realRefreshToken = useAuthStore.getState().refreshToken;

beforeAll(() => initTestI18n('pl'));
beforeEach(() => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  state.subscription = { ...START_SUB };
  state.usage = usageFor(1, 50);
  state.usageForbidden = false;
  state.toastSuccess.mockClear();
  refreshToken.mockClear();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'c1', roles: ['COMPANY_ADMIN'] },
    refreshToken,
  });
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

async function choosePlan() {
  render(<SubscriptionScreen />, { wrapper });
  const card = await screen.findByTestId('plan-MAGAZYN');
  await act(async () => {
    fireEvent.click(within(card).getByRole('button', { name: 'Wybierz plan' }));
    await vi.advanceTimersByTimeAsync(50);
  });
}

describe('SubscriptionScreen: applying the change (inventory projection lags)', () => {
  it('shows "applying", disables controls, clears when usage reports the new limits, refreshes the token', async () => {
    await choosePlan();
    expect(screen.getByTestId('plan-applying').textContent).toContain('Zmiany planu są wprowadzane');
    expect(refreshToken).not.toHaveBeenCalled(); // the token is refreshed once the change is applied
    expect(within(screen.getByTestId('module-MARKET')).getByRole('switch').hasAttribute('disabled')).toBe(true);
    expect(state.toastSuccess).not.toHaveBeenCalled();

    state.usage = usageFor(3, null); // the event arrived
    await act(async () => {
      await vi.advanceTimersByTimeAsync(APPLY_POLL_MS * 2);
    });
    expect(screen.queryByTestId('plan-applying')).toBeNull();
    expect(state.toastSuccess).toHaveBeenCalledTimes(1);
    expect(refreshToken).toHaveBeenCalledTimes(1);
    expect(refreshToken).toHaveBeenCalledWith({ quiet: true });
    expect(within(screen.getByTestId('module-MARKET')).getByRole('switch').hasAttribute('disabled')).toBe(false);
  });

  it('is bounded: after the limit a neutral "may take a moment longer" note replaces it', async () => {
    await choosePlan();
    expect(screen.getByTestId('plan-applying')).toBeTruthy();
    await act(async () => {
      await vi.advanceTimersByTimeAsync(APPLY_MAX_MS + APPLY_POLL_MS);
    });
    expect(screen.queryByTestId('plan-applying')).toBeNull();
    expect(screen.getByTestId('plan-applying-slow').textContent).toContain('może potrwać jeszcze chwilę');
    expect(state.toastSuccess).not.toHaveBeenCalled();
  });

  it('skips the polling when usage is not available for the role (403): success right away', async () => {
    state.usageForbidden = true;
    await choosePlan();
    expect(screen.queryByTestId('plan-applying')).toBeNull();
    expect(state.toastSuccess).toHaveBeenCalledTimes(1);
    expect(refreshToken).toHaveBeenCalledTimes(1);
    expect(refreshToken).toHaveBeenCalledWith({ quiet: true });
  });

  it('does not wait when the limits already match (module toggle on the same plan limits)', async () => {
    state.usage = usageFor(3, null);
    await choosePlan();
    expect(screen.queryByTestId('plan-applying')).toBeNull();
    expect(state.toastSuccess).toHaveBeenCalledTimes(1);
  });

  it('MARKET-only toggle (limits unchanged) waits until inventory reports MARKET', async () => {
    state.usage = usageFor(1, 50, false);
    render(<SubscriptionScreen />, { wrapper });
    const toggle = within(await screen.findByTestId('module-MARKET')).getByRole('switch');
    await act(async () => {
      fireEvent.click(toggle);
      await vi.advanceTimersByTimeAsync(50);
    });
    expect(screen.getByTestId('plan-applying')).toBeTruthy();
    expect(state.toastSuccess).not.toHaveBeenCalled();

    state.usage = usageFor(1, 50, true);
    await act(async () => {
      await vi.advanceTimersByTimeAsync(APPLY_POLL_MS * 2);
    });
    expect(screen.queryByTestId('plan-applying')).toBeNull();
    expect(state.toastSuccess).toHaveBeenCalledTimes(1);
  });

  it('a failing token refresh after the change keeps the user signed in and shows the success state', async () => {
    sessionStorage.setItem('nexlify_refresh_token', 'opq_ref_1');
    useAuthStore.setState({ accessToken: 'opq_acc_1', refreshToken: realRefreshToken });
    // the store's own (lazily imported) http client: right after a MARKET change the identity sync may still run
    const fetchMock = vi.fn(async () =>
      new Response(JSON.stringify({ status: 503, code: 'AUTH_IDENTITY_SYNC_FAILED', detail: 'sync' }), {
        status: 503,
        headers: { 'Content-Type': 'application/problem+json' },
      })
    );
    vi.stubGlobal('fetch', fetchMock);
    state.usage = usageFor(3, null);

    await choosePlan();
    await act(async () => {
      await vi.waitFor(() => expect(fetchMock).toHaveBeenCalled());
      await vi.waitFor(() => expect(useAuthStore.getState().isTokenRefreshing).toBeNull());
      await vi.advanceTimersByTimeAsync(50);
    });

    expect(state.toastSuccess).toHaveBeenCalledTimes(1);
    expect(String((fetchMock.mock.calls[0] as unknown[])[0])).toContain('/api/v1/auth/refresh'); // real refresh, 503
    expect(useAuthStore.getState().isAuthenticated).toBe(true);
    expect(useAuthStore.getState().accessToken).toBe('opq_acc_1');
    expect(sessionStorage.getItem('nexlify_refresh_token')).toBe('opq_ref_1');
    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.getByTestId('plan-MAGAZYN')).toBeTruthy();
  });
});
