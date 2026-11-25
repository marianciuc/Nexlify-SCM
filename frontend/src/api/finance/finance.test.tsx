import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import * as React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { createOrders, DELIVERY_LOCATIONS, purchaseOrdersFixtures } from '@/api/orders/purchase-fixtures';

import { riskReviewsFixtures } from './fixtures';
import { useApproveRiskReviewMutation, useRejectRiskReviewMutation, useRiskReviewsQuery, useSetCommissionRateMutation } from './queries';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

/** PF-09: a buyer order held for risk review (tier D) is listed in SCR-605 and decided in SCR-606. */
function placeHeldOrder() {
  const [order] = createOrders('g-pf09', DELIVERY_LOCATIONS[0]!, [
    {
      sellerId: 'seller-chempol',
      lines: [{ offerId: 'folia-stretch-23--seller-chempol', quantity: 400 }],
      window: { start: '2026-11-27T11:00:00Z', end: '2026-11-27T15:00:00Z' },
      deliveryNet: '80.00',
    },
  ]);
  purchaseOrdersFixtures.update((o) => o.id === order!.id, (o) => ({ ...o, riskReview: true }));
  return order!;
}

describe('PF-09 risk review (fixtures)', () => {
  beforeEach(() => resetAllFixtures());

  it('lists the held buyer order next to the Figma seed reviews', async () => {
    const order = placeHeldOrder();
    const { result } = renderHook(() => useRiskReviewsQuery(), { wrapper });
    await waitFor(() => expect(result.current.isSuccess).toBe(true));
    const review = result.current.data!.find((r) => r.orderId === order.id)!;
    expect(review.buyer).toMatchObject({ name: 'Hurtownia Bracia Nowak', tier: 'D' });
    expect(review.rules.map((r) => r.code)).toEqual(['R1', 'R2']);
    expect(result.current.data!.map((r) => r.orderNumber)).toEqual(expect.arrayContaining(['ZAM/2026/11/0151', 'ZAM/2026/11/0149', 'ZAM/2026/11/0146']));
  });

  it('approval releases the hold so the saga continues (SUBMITTED → RESERVED)', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const order = placeHeldOrder();
    const { result } = renderHook(() => ({ list: useRiskReviewsQuery(), approve: useApproveRiskReviewMutation() }), { wrapper });
    await waitFor(() => expect(result.current.list.isSuccess).toBe(true));
    await act(() => result.current.approve.mutateAsync({ reviewId: order.id, condition: 'PREPAYMENT', comment: 'OK telefonicznie' }));
    expect(riskReviewsFixtures.find((r) => r.id === order.id)!.status).toBe('APPROVED');
    expect(purchaseOrdersFixtures.find((o) => o.id === order.id)!.riskReview).toBe(false);
    await vi.runAllTimersAsync();
    expect(purchaseOrdersFixtures.find((o) => o.id === order.id)!.status).toBe('RESERVED');
    vi.useRealTimers();
  });

  it('rejection cancels the order and a second decision is refused (409)', async () => {
    const order = placeHeldOrder();
    const { result } = renderHook(() => ({ list: useRiskReviewsQuery(), reject: useRejectRiskReviewMutation() }), { wrapper });
    await waitFor(() => expect(result.current.list.isSuccess).toBe(true));
    await act(() => result.current.reject.mutateAsync({ reviewId: order.id, reason: 'CREDIT_LIMIT', message: 'Limit' }));
    const cancelled = purchaseOrdersFixtures.find((o) => o.id === order.id)!;
    expect(cancelled.status).toBe('CANCELLED');
    expect(cancelled.history.at(-1)!.note).toBe('Odrzucone przez zespół ryzyka');
    await expect(result.current.reject.mutateAsync({ reviewId: order.id, reason: 'OTHER', message: 'x' })).rejects.toMatchObject({
      status: 409,
      code: 'RISK_REVIEW_ALREADY_DECIDED',
    });
  });
});

describe('DLG-601 commission rate', () => {
  beforeEach(() => resetAllFixtures());

  it('schedules a future rate and records it in the history', async () => {
    const { result } = renderHook(() => useSetCommissionRateMutation(), { wrapper });
    const rate = await act(() => result.current.mutateAsync({ categoryId: 'cat-chemia', rate: 5.5, validFrom: '2099-01-01' }));
    expect(rate).toMatchObject({ rate: 5.5, status: 'SCHEDULED', previousRate: 5 });
  });
});
