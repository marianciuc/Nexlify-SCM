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

const refreshToken = vi.fn(async () => true);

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

/** A cheaper plan is chosen (MAGAZYN_PRO -> MAGAZYN): upgrades are paid first (checkout, see SubscriptionPayment.test.tsx). */
async function choosePlan() {
  state.subscription = { ...START_SUB, plan: 'MAGAZYN_PRO' };
  render(<SubscriptionScreen />, { wrapper });
  const card = await screen.findByTestId('plan-MAGAZYN');
  await act(async () => {
    fireEvent.click(within(card).getByRole('button', { name: 'Wybierz plan' }));
    await vi.advanceTimersByTimeAsync(50);
  });
}

describe('SubscriptionScreen: applying the change (inventory projection lags)', () => {
  it('shows "applying", disables controls, clears when usage reports the new limits, no token refresh', async () => {
    await choosePlan();
    expect(screen.getByTestId('plan-applying').textContent).toContain('Zmiany planu są wprowadzane');
    expect(within(screen.getByTestId('module-MARKET')).getByRole('switch').hasAttribute('disabled')).toBe(true);
    expect(state.toastSuccess).not.toHaveBeenCalled();

    state.usage = usageFor(3, null); // the event arrived
    await act(async () => {
      await vi.advanceTimersByTimeAsync(APPLY_POLL_MS * 2);
    });
    expect(screen.queryByTestId('plan-applying')).toBeNull();
    expect(state.toastSuccess).toHaveBeenCalledTimes(1);
    expect(refreshToken).not.toHaveBeenCalled();
    expect(state.toastSuccess).toHaveBeenCalledWith('Plan i moduły zostały zapisane', undefined); // plan-only: no note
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
    expect(refreshToken).not.toHaveBeenCalled();
  });

  it('does not wait when the limits already match (module toggle on the same plan limits)', async () => {
    state.usage = usageFor(3, null);
    await choosePlan();
    expect(screen.queryByTestId('plan-applying')).toBeNull();
    expect(state.toastSuccess).toHaveBeenCalledTimes(1);
    expect(state.toastSuccess.mock.calls[0]?.[1]).toBeUndefined(); // plan-only change: no permissions note
    expect(refreshToken).not.toHaveBeenCalled();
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
    expect(state.toastSuccess).toHaveBeenCalledWith('Plan i moduły zostały zapisane', {
      description: 'Nowe uprawnienia pojawią się w ciągu kilku minut lub po ponownym zalogowaniu.',
    });
    expect(refreshToken).not.toHaveBeenCalled();
  });
});
