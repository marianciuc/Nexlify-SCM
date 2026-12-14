import { describe, expect, it } from 'vitest';

import { proposalFixtures, sellerOfferFixtures } from '@/api/catalog/seller-fixtures';
import { driverTripFixtures } from '@/api/driver/fixtures';
import { attachPoolShipments, buildPlanTrips, poolFixtures } from '@/api/logistics/planning-fixtures';
import { applyPayment, createOrders, DELIVERY_LOCATIONS, purchaseOrdersFixtures } from '@/api/orders/purchase-fixtures';
import { allSalesOrders } from '@/api/orders/sales-fixtures';
import { proposalsFixtures } from '@/api/platform/fixtures';
import { fulfillmentFixtures } from '@/api/warehouse/fixtures';

import { emitFixtureEvent, onFixtureEvents, type FixtureEvent } from './fixture-bridge';

/** One store chain of PF-01 (buyer → warehouse → planner → driver → buyer) and PF-03 (seller ↔ moderator). */
describe('fixture bridge hand-offs', () => {
  it('replays earlier events to a late subscriber', () => {
    emitFixtureEvent({ type: 'order.placed', orderNumber: 'ZAM/TEST/1', sellerId: 'seller-x' });
    const seen: FixtureEvent[] = [];
    const off = onFixtureEvents({ 'order.placed': (e) => seen.push(e) });
    expect(seen.map((e) => e.type === 'order.placed' && e.orderNumber)).toContain('ZAM/TEST/1');
    off();
  });

  it('PF-01: paid order → fulfilment → pool → trip → driver → SHIPPED → DELIVERED', () => {
    const [order] = createOrders('g-bridge', DELIVERY_LOCATIONS[0]!, [
      {
        sellerId: 'seller-chempol',
        lines: [{ offerId: 'folia-stretch-23--seller-chempol', quantity: 400 }],
        window: { start: '2026-11-27T11:00:00.000Z', end: '2026-11-27T15:00:00.000Z' },
        deliveryNet: '80.00',
      },
    ]);
    const number = order!.number;
    // The Figma seed row with the same number gives way to the real order; it enters the queue once paid.
    expect(fulfillmentFixtures.find((o) => o.orderNumber === number)).toBeUndefined();
    applyPayment(order!.id, order!.totalGross);
    const fulfilment = fulfillmentFixtures.find((o) => o.orderNumber === number)!;
    expect(fulfilment.purchaseOrder).toBe(true);
    expect(fulfilment.lines.map((l) => [l.batchNo, l.quantity])).toEqual([['F-2611-07', 400]]);

    emitFixtureEvent({
      type: 'shipment.ready',
      orderNumber: number,
      sender: 'ChemPol S.A.',
      senderCity: 'Szczecin',
      receiver: 'Hurtownia Bracia Nowak',
      receiverCity: 'Warszawa',
      window: { start: order!.window.start, end: order!.window.end },
      handlingUnits: 1,
      weightKg: 287,
    });
    expect(purchaseOrdersFixtures.find((o) => o.id === number)!.status).toBe('IN_PROCESSING');
    expect(allSalesOrders().find((o) => o.id === number)!.stage).toBe('ready');
    const shipment = poolFixtures.find((s) => s.orderNumber === number)!;
    expect(shipment.number).toBe('DST/2026/11/0087');

    const trips = attachPoolShipments(buildPlanTrips(412), [shipment]);
    const tr0412 = trips.find((t) => t.id === 'TR-0412')!;
    const ref = { orderNumber: number, shipmentNumber: shipment.number };
    expect(tr0412.stops.filter((s) => s.shipments?.some((r) => r.orderNumber === number)).map((s) => s.company)).toEqual([
      'ChemPol S.A.',
      'Hurtownia Bracia Nowak',
    ]);

    emitFixtureEvent({
      type: 'trips.approved',
      trips: trips.map((t) => ({
        tripId: t.id,
        date: '2026-11-20',
        plate: t.plate,
        stops: t.stops.map((s) => ({ ...s, shipments: s.shipments ?? [] })),
      })),
    });
    const driverTrip = driverTripFixtures.all()[0]!;
    expect(driverTrip.number).toBe('TR-0412');
    expect(driverTrip.stops.find((s) => s.name === 'Hurtownia Bracia Nowak')!.shipments).toEqual([ref]);

    emitFixtureEvent({ type: 'stop.pickedUp', tripId: 'TR-0412', company: 'ChemPol S.A.', shipments: [ref], driver: 'Tomasz Mazur' });
    const shipped = purchaseOrdersFixtures.find((o) => o.id === number)!;
    expect(shipped.status).toBe('SHIPPED');
    expect(shipped.shipment).toMatchObject({ number: 'DST/2026/11/0087', trip: 'TR-0412' });

    emitFixtureEvent({
      type: 'stop.delivered',
      tripId: 'TR-0412',
      company: 'Hurtownia Bracia Nowak',
      shipments: [ref],
      signerName: 'Jan Nowak',
      photos: 1,
      handlingUnits: '1 paleta',
      seal: 'PL-2026-118842',
    });
    const delivered = purchaseOrdersFixtures.find((o) => o.id === number)!;
    expect(delivered.status).toBe('DELIVERED');
    expect(delivered.pod?.receivedBy).toBe('Jan Nowak');
    expect(delivered.history.map((h) => h.status)).toEqual(['SUBMITTED', 'PAID', 'IN_PROCESSING', 'SHIPPED', 'DELIVERED']);
  });

  it('PF-03: proposal → moderation queue; decision → seller proposal and offer', () => {
    proposalFixtures.upsert(
      { ...proposalFixtures.all()[0]!, id: 'prop-bridge', status: 'PROVISIONAL_CREATED', history: [] },
      (p) => p.id
    );
    sellerOfferFixtures.upsert(
      { ...sellerOfferFixtures.all()[0]!, id: 'off-bridge', masterStatus: 'PROVISIONAL', provisionalUntil: '2026-12-25T00:00:00Z' },
      (o) => o.id
    );
    emitFixtureEvent({
      type: 'proposal.submitted',
      sellerProposalId: 'prop-bridge',
      offerId: 'off-bridge',
      sellerName: 'ChemPol S.A.',
      status: 'PROVISIONAL_CREATED',
      name: 'Odtłuszczacz test 20 l',
      brand: 'ChemPol',
      gtin: '5907712000425',
      category: 'Chemia › Środki czyszczące',
      unit: 'szt.',
      perPallet: 40,
      sdsAttached: true,
      volumeL: '20',
      ph: '12,5',
      weightKg: '21,4',
      similarity: 0.78,
      photos: [],
      submittedAt: '2026-11-25T10:00:00Z',
    });
    const queued = proposalsFixtures.find((p) => p.source?.sellerProposalId === 'prop-bridge')!;
    expect(queued.id).toBe('PRP-2026-0194');
    expect(queued.categoryId).toBe('cat-chem-clean');
    expect(queued.attributes.ph).toBe('12.5');
    expect(queued.candidates.length).toBeGreaterThan(0);

    emitFixtureEvent({
      type: 'proposal.decided',
      sellerProposalId: 'prop-bridge',
      offerId: 'off-bridge',
      decision: 'APPROVED',
      productName: 'Odtłuszczacz test, 20 l',
      linkedProductId: null,
      rejectReason: null,
      decidedAt: '2026-11-25T12:00:00Z',
    });
    expect(proposalFixtures.find((p) => p.id === 'prop-bridge')!.status).toBe('APPROVED');
    expect(sellerOfferFixtures.find((o) => o.id === 'off-bridge')).toMatchObject({
      masterStatus: 'ACTIVE',
      provisionalUntil: null,
      productName: 'Odtłuszczacz test, 20 l',
    });
  });
});
