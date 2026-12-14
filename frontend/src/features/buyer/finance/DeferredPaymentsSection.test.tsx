import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { AGREEMENT_TONE, DeferredPaymentsSection } from './DeferredPaymentsSection';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

beforeAll(() => initTestI18n('pl'));
beforeEach(() => {
  resetAllFixtures();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['COMPANY_ADMIN'] },
  });
});
afterEach(cleanup);

describe('DeferredPaymentsSection', () => {
  it('OVERDUE uses the destructive tone, the others do not', () => {
    expect(AGREEMENT_TONE.OVERDUE).toBe('danger');
    expect(AGREEMENT_TONE.ACTIVE).not.toBe('danger');
    expect(AGREEMENT_TONE.REPAID).not.toBe('danger');
  });

  it('lists the agreements, says repayment is simulated and "Spłać" settles an overdue one', async () => {
    render(<DeferredPaymentsSection />, { wrapper });
    const status = (await screen.findAllByTestId('deferred-status-agr-seed-1'))[0]!;
    expect(status.getAttribute('data-status')).toBe('OVERDUE');
    expect(screen.getByTestId('buyer-deferred-list').textContent).toContain('symulacją');
    expect(screen.getByTestId('buyer-deferred-list').textContent).toContain('ZAM/2026/11/0098');

    fireEvent.click(screen.getAllByTestId('deferred-repay-agr-seed-1')[0]!);
    // "Spłać" only starts the payment: still OVERDUE until the (simulated) provider confirms.
    const simulate = (await screen.findAllByTestId('deferred-simulate-agr-seed-1'))[0]!;
    expect(screen.getAllByTestId('deferred-status-agr-seed-1')[0]!.getAttribute('data-status')).toBe('OVERDUE');
    fireEvent.click(simulate);
    await waitFor(() => expect(screen.getAllByTestId('deferred-status-agr-seed-1')[0]!.getAttribute('data-status')).toBe('REPAID'));
    expect(screen.queryAllByTestId('deferred-repay-agr-seed-1')).toHaveLength(0);
    expect(screen.queryAllByTestId('deferred-simulate-agr-seed-1')).toHaveLength(0);
  });
});
