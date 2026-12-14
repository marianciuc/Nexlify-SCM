import type { PoolListShipment } from '@/api/logistics';
import { WEIGHT_GRAMS } from '@/api/logistics/courier';

import type { CourierDraft } from './courier-form';

/**
 * The create form of a seller-carried pool shipment (source ORDER). The pool row names the receiver (the delivery
 * point) and the weight; the contact person, the place and the size are for the user to give.
 */
export function poolRowDraft(row: Pick<PoolListShipment, 'id' | 'number' | 'receiver' | 'weightKg' | 'orderNumber'>): Partial<CourierDraft> {
  const kg = row.weightKg;
  const fits = Number.isFinite(kg) && kg * 1000 >= WEIGHT_GRAMS.min && kg * 1000 <= WEIGHT_GRAMS.max;
  return {
    sourceType: 'ORDER',
    shipmentId: row.id,
    companyName: row.receiver.slice(0, 100),
    reference: (row.orderNumber ?? row.number).slice(0, 100),
    ...(fits ? { weightKg: String(kg).replace('.', ',') } : {}),
  };
}
