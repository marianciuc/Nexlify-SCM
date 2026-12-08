export type TransferStatus = 'DISPATCHED' | 'IN_TRANSIT' | 'RECEIVED';
export type EtaKind = 'TODAY' | 'TOMORROW' | 'DELIVERED';

export interface TransferOrder {
  id: string;
  transferNo: string;
  sourceHub: string;
  destinationHub: string;
  sku: string;
  productName: string;
  quantity: number;
  carrier: string;
  status: TransferStatus;
  initiatedBy: string;
  createdAt: string;
  eta: EtaKind;
  etaTime: string;
}

// ---------------------------------------------------------------- SCR-302 Stany magazynowe

export interface StockBatch {
  batchNo: string;
  /** ISO date (expiry, FEFO key). */
  expiresAt: string;
  location: string;
  onHand: number;
  blocked: number;
}

export interface StockLevel {
  id: string;
  productName: string;
  gtin: string;
  /** Warehouse code, e.g. `SZC1`. */
  warehouseCode: string;
  onHand: number;
  reserved: number;
  blocked: number;
  /** Units on the way (open PZ / MM); `null` = nothing in transit. */
  inTransit: number | null;
  /** Minimum = reorder point: below it the StockLevelLow notification fires. */
  reorderPoint: number;
  /** Maximum level (`null` = none); never below the minimum. */
  max?: number | null;
  /** Suggested reorder quantity (`null` = none). */
  reorderQty?: number | null;
  /** Who gets the StockLevelLow notification (role codes). */
  notify: Array<'WSV' | 'SAL' | 'OWN'>;
  /** Stock value at cost, decimal string in PLN (💰 column). */
  value: string;
  batches: StockBatch[];
}

/** `GET /products/{id}/stock-level-changes`: one change of the reorder point, max level or reorder quantity. */
export interface StockLevelChange {
  id: string;
  /** ISO instant. */
  at: string;
  actorEmail: string;
  source: 'MANUAL' | 'FORECAST' | 'IMPORT';
  forecastRunId: string | null;
  warehouseId: string;
  warehouseCode: string;
  /** `null` old values: the stock-level row was created by this change. */
  oldReorderPoint: number | null;
  newReorderPoint: number | null;
  oldMaxLevel: number | null;
  newMaxLevel: number | null;
  oldReorderQty: number | null;
  newReorderQty: number | null;
}

// ---------------------------------------------------------------- SCR-316 / SCR-317 fulfilment

/** Order status in the fulfilment queue (order machine + shipment READY_FOR_PLANNING). */
export type FulfillmentStatus = 'PAID' | 'IN_PROCESSING' | 'READY_FOR_PLANNING';
export type PickLineStatus = 'PENDING' | 'PICKED' | 'PARTIAL';

export interface BatchOption {
  batchNo: string;
  expiresAt: string;
  location: string;
  available: number;
  /** Blocked batches are listed but cannot be chosen (DLG-313). */
  blockedReason?: string;
}

export interface PickLine {
  id: string;
  productName: string;
  /** Short name used in HU contents (`Folia stretch`). */
  shortName: string;
  batchNo: string;
  batchExpiresAt: string;
  location: string;
  quantity: number;
  picked: number;
  status: PickLineStatus;
  /** `false` after a manual batch change (DLG-313). */
  fefo: boolean;
  deviationReason?: string;
  weightKgPerUnit: number;
  batchOptions: BatchOption[];
}

export interface HandlingUnit {
  sscc: string;
  type: 'EUR_PALLET' | 'BOX';
  contents: string;
  weightKg: number;
}

export interface FulfillmentOrder {
  /** Route param = order number (`ZAM/2026/11/0142`). */
  id: string;
  orderNumber: string;
  buyerName: string;
  warehouseCode: string;
  deliveryStart: string;
  deliveryEnd: string;
  /** Cut-off for D+1 planning (14:00 the day before delivery). */
  cutoffAt: string;
  status: FulfillmentStatus;
  weightKg: number;
  lines: PickLine[];
  units: HandlingUnit[];
  wzNumber: string;
  wzStatus: 'DRAFT' | 'POSTED';
  /** Fixture mode: projected from a buyer's paid purchase order (hand-offs go back to it). */
  purchaseOrder?: boolean;
  /** City of the delivery address (planner lane). */
  deliveryCity?: string;
}

// ---------------------------------------------------------------- SCR-318 / SCR-319 loading

export type DockSlotStatus =
  | 'PROPOSED'
  | 'CONFIRMED'
  | 'IN_LOADING'
  | 'LOADED'
  | 'SHORT_LOADED'
  | 'CANCELLED';
export type VehicleType = 'VAN' | 'TRUCK' | 'SEMI';

export interface LoadingUnit {
  sscc: string;
  /** `Paleta 1`. */
  label: string;
  /** Unloading stop of the trip (LIFO: highest stop loaded first). */
  stop: number;
  weightKg: number;
  scanned: boolean;
}

export interface ForeignScan {
  sscc: string;
  code: 'HU_UNKNOWN' | 'HU_WRONG_STOP';
  stop?: number;
}

export interface LoadingDocument {
  number: string;
  kind: 'WZ' | 'CMR' | 'PACKING_LIST';
  /** Second line (`wydanie · ZAM/2026/11/0142`). */
  caption: string;
  status: 'READY' | 'TO_SIGN' | 'SIGNED';
}

/** One dock booking. Trips (`tripNo`) open SCR-319; inbound PZ bookings are shown on the timeline only. */
export interface DockBooking {
  id: string;
  dockId: string;
  start: string;
  end: string;
  /** Document on the timeline block (`DST/0087`, `PZ/0031`, `WZ/0188`). */
  documentNo: string;
  status: DockSlotStatus;
  tripNo?: string;
  vehicle?: { plate: string; type: VehicleType };
  driverName?: string;
  unitCount?: number;
  /** DLG-315: requested window waiting for the planner. */
  requestedWindow?: { start: string; end: string; reason: string };
  sealNo?: string;
  units?: LoadingUnit[];
  foreignScans?: ForeignScan[];
  /** Pallet places from the cab (row-major), `null` = waiting. Stop number drives the colour. */
  plan?: Array<{ stop: number; wrongOrder?: boolean } | null>;
  documents?: LoadingDocument[];
  shortReason?: string;
}

export interface LoadingDay {
  warehouseCode: string;
  date: string;
  planNo: string;
  /** Confirmation deadline for PROPOSED slots (18:00). */
  confirmBy: string;
  docks: Array<{ id: string; label: string }>;
  bookings: DockBooking[];
}
