import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { useSimulateRepaymentMutation } from '@/api/billing/financing';
import { resetAllFixtures } from '@/api/fixture-store';
import { purchaseOrdersFixtures } from '@/api/orders/purchase-fixtures';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { PayOrderDialog } from './PayOrderDialog';

const navigate = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
}));

const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
function wrapper({ children }: { children: React.ReactNode }) {
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

/** Settles the demo's overdue agreement so the offer is eligible. */
function RepayOverdue() {
  const repay = useSimulateRepaymentMutation();
  React.useEffect(() => repay.mutate('agr-seed-1'), []); // eslint-disable-line react-hooks/exhaustive-deps
  return null;
}

const order = () => purchaseOrdersFixtures.all().find((o) => o.number === 'ZAM/2026/11/0112')!;

beforeAll(async () => {
  globalThis.ResizeObserver ??= class {
    observe() {}
    unobserve() {}
    disconnect() {}
  } as unknown as typeof ResizeObserver;
  await initTestI18n('pl');
});
beforeEach(() => {
  resetAllFixtures();
  client.clear();
  navigate.mockClear();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['COMPANY_ADMIN'] },
  });
});
afterEach(cleanup);

describe('PayOrderDialog', () => {
  it('offers BLIK as its own method', async () => {
    render(<PayOrderDialog open onOpenChange={() => undefined} order={order()} />, { wrapper });
    expect(await screen.findByTestId('pay-blik-option')).toBeTruthy();
    expect(screen.getByRole('radio', { name: /BLIK/ })).toBeTruthy();
  });

  it('deferred payment is disabled with the reason while an agreement is overdue', async () => {
    render(<PayOrderDialog open onOpenChange={() => undefined} order={order()} />, { wrapper });
    const option = await screen.findByTestId('pay-deferred-option');
    await waitFor(() => expect(option.textContent).toContain('przeterminowaną płatność odroczoną'));
    expect((option as HTMLButtonElement).disabled).toBe(true);
  });

  it('eligible order: pick the term, see the simulation notice, submit creates the agreement and opens the order', async () => {
    render(
      <>
        <RepayOverdue />
        <PayOrderDialog open onOpenChange={() => undefined} order={order()} />
      </>,
      { wrapper },
    );
    const option = await screen.findByTestId('pay-deferred-option');
    await waitFor(() => expect((option as HTMLButtonElement).disabled).toBe(false));
    fireEvent.click(option);

    expect(await screen.findByTestId('pay-deferred-term-14')).toBeTruthy();
    expect(screen.getByTestId('pay-deferred-term-30')).toBeTruthy();
    expect(screen.getByTestId('pay-deferred-simulation').textContent).toContain('symulacja');
    // the whole balance is financed: no partial-payment choice
    expect(screen.queryByText('Wpisz kwotę ≥', { exact: false })).toBeNull();

    fireEvent.click(screen.getByTestId('pay-deferred-term-30'));
    expect(screen.getByTestId('pay-deferred-summary').textContent).toContain('opłatę');
    fireEvent.click(screen.getByTestId('pay-deferred-submit'));

    await waitFor(() => expect(navigate).toHaveBeenCalledWith({ to: '/buyer/orders/$orderId', params: { orderId: order().id } }));
    expect(purchaseOrdersFixtures.find((o) => o.id === order().id)?.paidGross).toBe(order().totalGross);
  });
});
