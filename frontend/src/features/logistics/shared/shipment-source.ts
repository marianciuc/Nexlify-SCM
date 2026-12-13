/** Where a pool shipment comes from: a marketplace order (`ZAM/…`) or a direct sale of the carrier (`ZS/…`). */
export type ShipmentSourceKind = 'ORDER' | 'TRANSFER' | 'DIRECT';

export interface ShipmentSource {
  kind: ShipmentSourceKind;
  /** The order number to show beside the kind (`ZAM/2026/11/0137`, `ZS/2026/12/0005`), when known. */
  reference: string | null;
}

/**
 * The backend sends `kind` on every pool row and it wins (seller-carried marketplace shipments are `DW/…` too, so the
 * number says nothing). Only a row without `kind` is guessed: `ZS/…` means a direct sale and anything else a
 * marketplace order; with no order number, `DW/…` = direct.
 */
export function shipmentSource(row: { orderNumber?: string | null; number?: string | null; kind?: string | null }): ShipmentSource {
  const reference = row.orderNumber?.trim() || null;
  if (row.kind === 'DIRECT' || row.kind === 'ORDER' || row.kind === 'TRANSFER') return { kind: row.kind, reference };
  if (reference) return { kind: reference.startsWith('ZS/') ? 'DIRECT' : 'ORDER', reference };
  return { kind: row.number?.startsWith('DW/') ? 'DIRECT' : 'ORDER', reference: null };
}
