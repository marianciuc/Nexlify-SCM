import type { DltMessage } from './types';

// TODO(api): dead-letter queue inspection has no endpoint yet. Moved from routes/admin/system-audit.tsx.
export const INITIAL_DLT: DltMessage[] = [
  {
    id: 'dlt-01',
    topic: 'scm.orders.order.events.v1.DLT',
    partition: 1,
    offset: 4091,
    errorException:
      'OptimisticLockingFailureException: Concurrent stock reservation lock timeout on SKU-PAL-01 in Warszawa DC-01',
    payloadJson: JSON.stringify(
      {
        eventType: 'OrderCreatedEvent',
        orderId: 'ORD-2026-0891',
        clientId: '8522619472',
        totalAmount: 28450.0,
        currency: 'PLN',
        sku: 'SKU-PAL-01',
        quantity: 100,
        warehouseCode: 'WAW-DC-01',
      },
      null,
      2
    ),
    failedAt: '2026-09-24 16:15 CEST',
    isRedriven: false,
  },
  {
    id: 'dlt-02',
    topic: 'scm.billing.invoice.events.v1.DLT',
    partition: 0,
    offset: 1822,
    errorException: 'KsefTransmissionException: Gateway timeout from National e-Invoicing System API endpoint',
    payloadJson: JSON.stringify(
      {
        eventType: 'InvoiceGenerationEvent',
        invoiceNumber: 'INV/2026/09/0081',
        nip: '7822910483',
        grossAmountPln: 14760.0,
        vatAmountPln: 2760.0,
        splitPayment: true,
      },
      null,
      2
    ),
    failedAt: '2026-09-25 09:42 CEST',
    isRedriven: true,
  },
  {
    id: 'dlt-03',
    topic: 'scm.logistic.dispatch.events.v1.DLT',
    partition: 2,
    offset: 893,
    errorException: 'VrpAxialOverloadException: Total axle load exceeds 11.5t limit for route corridor S7',
    payloadJson: JSON.stringify(
      {
        eventType: 'WaybillDispatchedEvent',
        waybillNumber: 'CMR-2026-0044',
        vehiclePlate: 'WI 49102',
        grossWeightKg: 24800,
        assignedAxleWeightKg: 12100,
      },
      null,
      2
    ),
    failedAt: '2026-09-26 11:20 CEST',
    isRedriven: false,
  },
];
