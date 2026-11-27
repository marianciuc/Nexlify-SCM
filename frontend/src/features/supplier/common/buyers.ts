import * as React from 'react';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { SELLER_BUYERS } from '@/api/orders/sales-fixtures';
import { useSalesOrdersQuery } from '@/api/orders/sales-queries';
import type { SalesBuyer } from '@/api/orders/sales-types';

/**
 * Buyer companies the seller can address in price lists and contracts (DLG-204, DLG-210).
 *
 * Live: the distinct buyers of the seller's own orders (`GET /api/v1/orders?role=seller`) — inventory resolves the
 * name against its buyer directory on save; there is no separate "my buyers" endpoint. Fixtures: the demo buyers.
 */
export function useSellerBuyers(): SalesBuyer[] {
  const demo = fixturesEnabled();
  const orders = useSalesOrdersQuery();
  return React.useMemo(() => {
    if (demo) return SELLER_BUYERS;
    const byName = new Map<string, SalesBuyer>();
    for (const o of orders.data ?? []) if (o.buyer?.name && !byName.has(o.buyer.name)) byName.set(o.buyer.name, o.buyer);
    return [...byName.values()].sort((a, b) => a.name.localeCompare(b.name, 'pl'));
  }, [demo, orders.data]);
}
