import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { subscriptionFixtures } from '@/api/company';
import { readSubscription } from '@/api/company/fixtures';
import { resetAllFixtures } from '@/api/fixture-store';
import { PICKUP_DELIVERY, salesOrderFixtures } from '@/api/trade/fixtures';
import { useSalesOrdersQuery } from '@/api/trade/salesOrders';

import { auditFixtures } from './audit';
import { driversFixtures } from './ops-fixtures';
import { useCarrierScope } from './scope';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

/** Record components of the WS-6 DTOs (`backend/logistic` carrier + ops, `backend/users` subscription, `backend/inventory` trade.sales). */
const BACKEND = {
  ScopeView: ['kind', 'carrierId', 'companyName', 'module', 'activeVehicles', 'pricePerVehicle'],
  ModuleView: ['enabled'],
  FleetAuditView: ['id', 'at', 'actorEmail', 'action', 'entityType', 'entityId', 'entityLabel', 'before', 'after'],
  FleetDriver: ['id', 'name', 'phone', 'email', 'depot', 'status', 'nextTripId', 'categories'],
  TransportView: ['activeVehicles', 'monthlyPln'],
  DeliveryView: ['mode', 'street', 'postalCode', 'city', 'lat', 'lng', 'date', 'windowFrom', 'windowTo', 'note', 'status', 'shipmentNumber', 'deliveredAt'],
  SalesOrderSummary: ['id', 'number', 'status', 'counterpartyId', 'counterpartyName', 'warehouseId', 'orderDate', 'dueDate', 'totalNet', 'totalGross', 'invoiceStatus', 'lineCount', 'deliveryMode', 'deliveryStatus'],
};
const keysOf = (value: object) => Object.keys(value).sort();
const expected = (name: keyof typeof BACKEND) => [...BACKEND[name]].sort();

const wrapper = ({ children }: { children: ReactNode }) => (
  <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>{children}</QueryClientProvider>
);

beforeEach(resetAllFixtures);

describe('partner fleet fixtures', () => {
  it('fixturesMirrorBackendDtoNames', async () => {
    // ScopeView (+ its module block), as the fixture mode derives it
    const scope = renderHook(() => useCarrierScope(), { wrapper });
    await waitFor(() => expect(scope.result.current.data).toBeTruthy());
    expect(keysOf(scope.result.current.data!)).toEqual(expected('ScopeView'));
    expect(keysOf(scope.result.current.data!.module)).toEqual(expected('ModuleView'));
    expect(typeof scope.result.current.data!.pricePerVehicle).toBe('string');

    // FleetAuditView
    for (const row of auditFixtures.all()) expect(keysOf(row), row.id).toEqual(expected('FleetAuditView'));

    // FleetDriver (status and categories)
    for (const driver of driversFixtures.all()) expect(keysOf(driver), driver.id).toEqual(expected('FleetDriver'));

    // TransportView of the subscription (present once TRANSPORT is on)
    subscriptionFixtures.update(() => true, s => ({ ...s, modules: ['MARKET', 'TRANSPORT'] }));
    expect(keysOf(readSubscription().transport!)).toEqual(expected('TransportView'));
    expect(readSubscription().transport).toMatchObject({ monthlyPln: expect.any(Number) });

    // DeliveryView on every sales order, DeliveryView-shaped pickup
    expect(keysOf(PICKUP_DELIVERY)).toEqual(expected('DeliveryView'));
    for (const order of salesOrderFixtures.all()) expect(keysOf(order.delivery), order.id).toEqual(expected('DeliveryView'));

    // the list rows (SalesOrderSummary) carry the delivery mode and status
    const list = renderHook(() => useSalesOrdersQuery({ size: 50 }), { wrapper });
    await waitFor(() => expect(list.result.current.data?.content?.length).toBeGreaterThan(0));
    for (const row of list.result.current.data!.content) {
      // the price keys are the caller's role business; the delivery keys must be there
      expect(keysOf(row)).toEqual(expect.arrayContaining(['deliveryMode', 'deliveryStatus']));
      expect(keysOf(row).every(key => expected('SalesOrderSummary').includes(key))).toBe(true);
    }
  });
});
