/** Where a pool shipment comes from: a marketplace order (`ZAM/…`) or a direct sale of the carrier (`ZS/…`). */
export type ShipmentSourceKind = 'ORDER' | 'DIRECT';

export interface ShipmentSource {
  kind: ShipmentSourceKind;
  /** The order number to show beside the kind (`ZAM/2026/11/0137`, `ZS/2026/12/0005`), when known. */
  reference: string | null;
}

/**
 * The pool rows carry no `kind` (the DTO does not change before the OpenAPI refreeze): their `orderNumber` already
 * falls back to the sales-order number for DIRECT shipments, so `ZS/…` means a direct sale and anything else a
 * marketplace order. A row without an order number is told by its own number (`DW/…` = direct). A `kind` sent by a
 * later backend wins.
 */
export function shipmentSource(row: { orderNumber?: string | null; number?: string | null; kind?: string | null }): ShipmentSource {
  const reference = row.orderNumber?.trim() || null;
  if (row.kind === 'DIRECT' || row.kind === 'ORDER') return { kind: row.kind, reference };
  if (reference) return { kind: reference.startsWith('ZS/') ? 'DIRECT' : 'ORDER', reference };
  return { kind: row.number?.startsWith('DW/') ? 'DIRECT' : 'ORDER', reference: null };
}
