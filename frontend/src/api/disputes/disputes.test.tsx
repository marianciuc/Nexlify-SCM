import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import * as React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { useBlockCompanyMutation, useCompaniesQuery } from '@/api/platform/companies-queries';

import { disputesFixtures, registerDispute } from './fixtures';
import { useDisputeStatsQuery, useResolveDisputeMutation } from './queries';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

const party = (companyId: string, name: string) => ({ companyId, name });

describe('PF-08 disputes + SCR-721/722 companies (fixtures)', () => {
  beforeEach(() => resetAllFixtures());

  it('registers a buyer dispute once per order (409 DISPUTE_EXISTS)', () => {
    const input = {
      orderId: 'ZAM/2026/11/0199',
      orderNumber: 'ZAM/2026/11/0199',
      buyer: party('cmp-nowak', 'Hurtownia Bracia Nowak'),
      seller: party('cmp-chempol', 'ChemPol S.A.'),
      reason: 'shortage' as const,
      description: 'Brak 1 kartonu',
      quantity: 1,
      claimAmount: '12.30',
    };
    const created = registerDispute(input);
    expect(created.number).toBe('SPR/2026/11/0009');
    expect(created.status).toBe('OPEN');
    expect(() => registerDispute(input)).toThrowError(/already has a dispute/);
  });

  it('matches the Figma KPIs and resolves with a credit note; 422 above the invoice', async () => {
    const { result: stats } = renderHook(() => useDisputeStatsQuery(), { wrapper });
    await waitFor(() => expect(stats.current.isSuccess).toBe(true));
    expect(stats.current.data).toMatchObject({ open: 3, overdue: 1, amountOpen: '1736.91', creditsThisMonth: 4, creditsAmountThisMonth: '512.40' });

    const { result } = renderHook(() => useResolveDisputeMutation(), { wrapper });
    await act(async () => {
      await expect(
        result.current.mutateAsync({ disputeId: 'SPR/2026/11/0007', decision: 'CREDIT', amount: '20000.00', justification: 'x' })
      ).rejects.toMatchObject({ status: 422, code: 'CREDIT_EXCEEDS_INVOICE' });
    });
    await act(async () => {
      await result.current.mutateAsync({ disputeId: 'SPR/2026/11/0007', decision: 'CREDIT', amount: '94.71', justification: 'PoD' });
    });
    const resolved = disputesFixtures.find((d) => d.id === 'SPR/2026/11/0007')!;
    expect(resolved.status).toBe('RESOLVED_CREDIT');
    expect(resolved.resolution?.creditNoteNumber).toBe('FK/2026/11/00004');
  });

  it('blocking a company changes its KYB chip code in the list', async () => {
    const { result } = renderHook(() => ({ list: useCompaniesQuery(), block: useBlockCompanyMutation() }), { wrapper });
    await waitFor(() => expect(result.current.list.isSuccess).toBe(true));
    await act(async () => {
      await result.current.block.mutateAsync({ companyId: 'cmp-maxbud', reason: 'REVERIFICATION_MISSED', note: 'brak odpowiedzi' });
    });
    await waitFor(() => expect(result.current.list.data?.find((c) => c.id === 'cmp-maxbud')?.block?.reason).toBe('REVERIFICATION_MISSED'));
  });
});
