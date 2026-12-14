import { QueryClient } from '@tanstack/react-query';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { queryKeys } from '@/api/query-keys';

import { ORDER_STATUS_RECHECK_MS, refresh } from './direct-invoices';

describe('refresh after an invoice write', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('asks for the orders again once inventory has applied the billing event', async () => {
    const queryClient = new QueryClient();
    const spy = vi.spyOn(queryClient, 'invalidateQueries');
    const orderCalls = () =>
      spy.mock.calls.filter(([filters]) => JSON.stringify(filters?.queryKey).startsWith(JSON.stringify(queryKeys.trade.salesOrders('t1')).slice(0, -1))).length;

    await refresh(queryClient, 't1');
    const immediately = orderCalls();
    expect(immediately).toBeGreaterThan(0);

    await vi.advanceTimersByTimeAsync(ORDER_STATUS_RECHECK_MS - 1);
    expect(orderCalls()).toBe(immediately);
    await vi.advanceTimersByTimeAsync(1);
    expect(orderCalls()).toBe(immediately * 2);
  });
});
