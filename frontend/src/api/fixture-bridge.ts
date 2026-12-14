/**
 * Cross-role hand-offs between the in-memory fixture stores (fixture mode only).
 *
 * In the real system these are domain events (OrderPaid, ShipmentReady, TripsApproved, …) carried by Kafka between
 * services. In fixture mode each domain store stays in its own module and talks to the others only through this
 * bus: a store `emitFixtureEvent`s what happened, the stores that care `onFixtureEvents` and apply it to their own
 * collections. Domain modules never import each other's stores for a hand-off.
 *
 * Screens are code-split, so a store module may load after an event was emitted: every event is kept in a log and
 * replayed to a subscriber when it registers. Handlers must therefore be idempotent (upsert by id).
 *
 * `installFixtureBridge` also marks every cached query stale after a successful fixture mutation: personas of the
 * demo have different tenants, so a buyer mutation cannot name the seller's (tenant-scoped) query keys. Active
 * queries are not refetched by that mark (the mutation's own invalidation does that); a screen opened afterwards
 * refetches instead of showing data cached under the other persona's action.
 */
import type { QueryClient } from '@tanstack/react-query';

import { fixturesEnabled } from './fixtures-mode';

export interface FixtureOrderLine {
  offerId: string;
  masterProductId: string;
  productName: string;
  quantity: number;
  unit: string;
  /** Gross weight of one unit (kg). */
  weightKg: number;
}

/** A purchase order carried by a shipment (DST/…). */
export interface FixtureShipmentRef {
  orderNumber: string;
  shipmentNumber: string;
}

export interface FixtureTripStop {
  kind: 'PICKUP' | 'DELIVERY';
  company: string;
  place?: string;
  windowFrom: string;
  windowTo: string;
  eta: string;
  pallets: number;
  lat: number;
  lng: number;
  /** Purchase orders picked up / delivered at the stop. */
  shipments: FixtureShipmentRef[];
}

export type FixtureEvent =
  /** A purchase order exists (checkout or RFQ award). */
  | { type: 'order.placed'; orderNumber: string; sellerId: string }
  /** OrderPaid: the order enters the seller's warehouse queue (SCR-316). */
  | {
      type: 'order.paid';
      orderNumber: string;
      sellerId: string;
      sellerName: string;
      buyerName: string;
      /** `Warszawa` */
      deliveryCity: string;
      window: { start: string; end: string };
      lines: FixtureOrderLine[];
    }
  /** First pick confirmed in SCR-317: PAID → IN_PROCESSING. */
  | { type: 'fulfilment.started'; orderNumber: string }
  /** DLG-314 ShipmentReady: READY_FOR_PLANNING, the shipment enters the planner pool (SCR-402). */
  | {
      type: 'shipment.ready';
      orderNumber: string;
      sender: string;
      senderCity: string;
      receiver: string;
      receiverCity: string;
      window: { start: string; end: string };
      handlingUnits: number;
      weightKg: number;
    }
  /** DLG-403 TripsApproved: trips of an approved plan with the orders on their stops. */
  | {
      type: 'trips.approved';
      trips: Array<{ tripId: string; date: string; plate: string; stops: FixtureTripStop[] }>;
    }
  /** SCR-502 Zakończ odbiór: the orders loaded at the pickup are on their way. */
  | { type: 'stop.pickedUp'; tripId: string; company: string; shipments: FixtureShipmentRef[]; driver: string }
  /** SCR-505 Zatwierdź doręczenie (PoD). */
  | {
      type: 'stop.delivered';
      tripId: string;
      company: string;
      shipments: FixtureShipmentRef[];
      signerName: string;
      photos: number;
      /** `2 palety · SSCC …42110, …42127` */
      handlingUnits: string;
      seal: string | null;
    }
  /** SCR-211 Wyślij: ProductProposed → moderation queue (SCR-701). */
  | {
      type: 'proposal.submitted';
      sellerProposalId: string;
      offerId: string;
      sellerName: string;
      status: 'IN_REVIEW' | 'PROVISIONAL_CREATED';
      name: string;
      brand: string;
      gtin: string;
      /** `Chemia › Środki czyszczące` */
      category: string;
      unit: string;
      perPallet: number;
      sdsAttached: boolean;
      volumeL: string | null;
      ph: string | null;
      weightKg: string | null;
      similarity: number;
      photos: { name: string; size: number }[];
      submittedAt: string;
    }
  /** DLG-701 / DLG-702 / DLG-703: the moderator's decision reaches the seller (SCR-212, SCR-202). */
  | {
      type: 'proposal.decided';
      sellerProposalId: string;
      offerId: string;
      decision: 'APPROVED' | 'LINKED' | 'REJECTED';
      /** APPROVED: catalog name; LINKED: name of the master product it was merged into. */
      productName: string | null;
      linkedProductId: string | null;
      rejectReason: string | null;
      decidedAt: string;
    };

export type FixtureEventType = FixtureEvent['type'];
type EventOf<T extends FixtureEventType> = Extract<FixtureEvent, { type: T }>;
export type FixtureEventHandlers = { [T in FixtureEventType]?: (event: EventOf<T>) => void };

const log: FixtureEvent[] = [];
const subscribers = new Set<FixtureEventHandlers>();

function deliver(handlers: FixtureEventHandlers, event: FixtureEvent): void {
  const handler = handlers[event.type] as ((e: FixtureEvent) => void) | undefined;
  handler?.(event);
}

/** Publish a hand-off to every store that listens (and to stores that load later). */
export function emitFixtureEvent(event: FixtureEvent): void {
  log.push(event);
  subscribers.forEach((handlers) => deliver(handlers, event));
}

/** Subscribe a store to hand-offs; events emitted before the call are replayed first, in order. */
export function onFixtureEvents(handlers: FixtureEventHandlers): () => void {
  log.forEach((event) => deliver(handlers, event));
  subscribers.add(handlers);
  return () => subscribers.delete(handlers);
}

/** Forget the event log (unit tests that reset the stores). */
export function resetFixtureEvents(): void {
  log.length = 0;
}

/** Marks all cached queries stale after each successful mutation in fixture mode (see the module comment). */
export function installFixtureBridge(queryClient: QueryClient): () => void {
  return queryClient.getMutationCache().subscribe((event) => {
    if (event.type !== 'updated' || event.action.type !== 'success' || !fixturesEnabled()) return;
    void queryClient.invalidateQueries({ refetchType: 'none' });
  });
}
