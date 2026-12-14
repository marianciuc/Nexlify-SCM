/**
 * Warehouse ledger read side of vault note 34 §9 (inventory `StockLedgerController`, `PickListController`):
 * stock valuation at a date, batch trace FORWARD / BACKWARD, order backward trace, warehouse document PDF and pick
 * lists. Live mode only — the fixture demo derives traces from `batches.ts` and has no PDFs, so every hook is
 * disabled (returns `undefined` / `null`) in fixture mode and the screens keep their fixture rendering.
 * 💰 fields (`unitCost`, `value`, `totalValue`, `avgUnitCost`) are absent for roles without the cost right.
 */
import { useQuery } from '@tanstack/react-query';
import * as React from 'react';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, httpBlob, isApiError } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

// ---------------------------------------------------------------- valuation

export interface ValuationLayer {
  batchId: string;
  batchNo: string;
  receiptNo: string;
  receivedAt: string | null;
  expiresAt: string | null;
  quantity: number;
  unitCost?: string;
  value?: string;
}

export interface ValuationLine {
  offerId: string;
  productName: string;
  gtin: string | null;
  warehouseCode: string;
  quantity: number;
  avgUnitCost?: string;
  value?: string;
  layers: ValuationLayer[];
}

export interface StockValuation {
  at: string;
  /** Specific identification, batch = FIFO cost layer (ADR-027). */
  method: 'BATCH_LAYER';
  /** CURRENT = batch rows now; LEDGER = replayed from the batch cards for a past date. */
  source: 'CURRENT' | 'LEDGER';
  currency: 'PLN';
  warehouseCode: string | null;
  totalQuantity: number;
  totalValue?: string;
  warehouses: Array<{ warehouseCode: string; warehouseName: string; quantity: number; value?: string }>;
  lines: ValuationLine[];
}

export interface ValuationParams {
  /** Warehouse code or id. */
  warehouseId?: string;
  /** `YYYY-MM-DD` (end of day) or ISO instant; omitted = now. */
  at?: string;
  offerId?: string;
}

/** `GET /api/v1/inventory/valuation` — COMPANY_FINANCE, WAREHOUSE_SUPERVISOR, COMPANY_ADMIN. */
export function useStockValuationQuery(params: ValuationParams = {}, enabled = true) {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.stock(tenant), 'valuation', params],
    queryFn: () => http<StockValuation>('/api/v1/inventory/valuation', { query: { ...params } }),
    enabled: enabled && !fixturesEnabled(),
    retry: false,
  });
}

// ---------------------------------------------------------------- trace

export interface TraceDocument {
  documentId?: string;
  documentNo: string;
  documentType?: string;
  counterparty?: string;
  at?: string;
  quantity?: number;
  unitCost?: string;
}

export interface TraceReservation {
  reservationId: string;
  orderId: string | null;
  orderNo: string | null;
  status: 'ACTIVE' | 'CONFIRMED';
  quantity: number;
}

export interface TraceIssue {
  orderId?: string;
  orderNo?: string;
  buyerCompanyId?: string;
  buyerName?: string;
  wzNumbers: string[];
  /** Shipments that picked the goods up; delivery status / PoD comes from logistic tracking. */
  shipmentIds: string[];
  quantity: number;
  lastAt: string;
  delivered?: boolean;
}

export interface TraceTransfer {
  documentNo: string;
  fromWarehouseCode: string;
  toWarehouseCode: string;
  quantity: number;
  at: string;
  /** The batch on the other side; absent when the depth limit (5) was reached (`truncated`). */
  batch?: BatchTraceNode;
  truncated?: boolean;
}

export interface BatchTraceNode {
  batchId: string;
  batchNo: string;
  offerId: string;
  productName: string;
  gtin?: string;
  warehouseCode: string;
  receivedAt?: string;
  expiresAt?: string;
  received: number;
  onHand: number;
  reserved: number;
  blocked: number;
  unitCost?: string;
  status: string;
  receipt?: TraceDocument;
  movements: Array<{ id: string; at: string; documentNo: string; documentType: string; quantity: number; balanceAfter: number }>;
  reservations: TraceReservation[];
  issues: TraceIssue[];
  adjustments: Array<{ documentNo: string; documentType: string; quantity: number; at: string; reason?: string }>;
  transfers: TraceTransfer[];
}

export type TraceDirection = 'FORWARD' | 'BACKWARD';

export interface BatchTrace {
  direction: TraceDirection;
  maxDepth: number;
  batch: BatchTraceNode;
}

export interface OrderTraceLine {
  batchId: string;
  batchNo: string;
  offerId: string;
  productName: string;
  gtin?: string;
  warehouseCode: string;
  expiresAt?: string;
  issuedQty: number;
  reservedQty: number;
  /** Last WZ of the batch for the order (ISO). */
  issuedAt?: string;
  unitCost?: string;
  wzNumbers: string[];
  shipmentIds: string[];
  receipt?: TraceDocument;
  supplierName?: string;
  origin: TraceTransfer[];
}

export interface OrderTrace {
  orderId: string;
  orderNo?: string;
  buyerName?: string;
  lines: OrderTraceLine[];
}

/** `GET /api/v1/inventory/batches/{id}/trace?direction=` (id = batch UUID or batch number). */
export function useBatchTraceQuery(batchId: string, direction: TraceDirection = 'FORWARD') {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.batches(tenant), 'trace', batchId, direction],
    queryFn: () =>
      http<BatchTrace>(`/api/v1/inventory/batches/${encodeURIComponent(batchId)}/trace`, { query: { direction } }),
    enabled: Boolean(batchId) && !fixturesEnabled(),
    retry: false,
  });
}

/** `GET /api/v1/inventory/trace/orders/{orderId}` (order UUID or number); 404 → `null`. */
export function useOrderTraceQuery(orderId: string) {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.batches(tenant), 'order-trace', orderId],
    queryFn: async (): Promise<OrderTrace | null> => {
      try {
        return await http<OrderTrace>(`/api/v1/inventory/trace/orders/${encodeURIComponent(orderId)}`);
      } catch (e) {
        if (isApiError(e) && e.status === 404) return null;
        throw e;
      }
    },
    enabled: Boolean(orderId) && !fixturesEnabled(),
    retry: false,
  });
}

// ---------------------------------------------------------------- pick lists

export interface PickListLine {
  lineId: string;
  offerId: string;
  productName: string;
  unit: string;
  batchId?: string;
  batchNo: string;
  location: string;
  expiresAt?: string;
  quantity: number;
  picked: number;
  remaining: number;
  fefo: boolean;
  status: 'PENDING' | 'PARTIAL' | 'PICKED';
  weightKgPerUnit: number;
}

export interface PickList {
  orderId: string;
  orderNumber: string;
  buyerName: string;
  warehouseCode: string;
  status: string;
  deliveryStart?: string;
  cutoffAt?: string;
  totalQuantity: number;
  remainingQuantity: number;
  weightKg: number;
  /** Sorted along the walking path: location, then expiry. */
  lines: PickListLine[];
}

/** `GET /api/v1/inventory/pick-lists/{orderId}` — WAREHOUSE_OPERATOR / SUPERVISOR. */
export function usePickListQuery(orderId: string | null) {
  const tenant = useTenantId();
  return useQuery({
    queryKey: [...queryKeys.warehouse.fulfillment(tenant), 'pick-list', orderId],
    queryFn: () => http<PickList>(`/api/v1/inventory/pick-lists/${encodeURIComponent(orderId!)}`),
    enabled: Boolean(orderId) && !fixturesEnabled(),
    retry: false,
  });
}

// ---------------------------------------------------------------- document PDF

export interface StockDocumentPdf {
  /** `blob:` URL of the PDF, `null` while loading, on error or in fixture mode. */
  src: string | null;
  loading: boolean;
  error: { correlationId?: string | null } | null;
}

const pdfPath = (docRef: string) => `/api/v1/inventory/documents/${encodeURIComponent(docRef)}/pdf`;

/** DLG-010 for PZ / PZK / WZ / MM / RW / PW / INW (`GET /inventory/documents/{id}/pdf`); `null` ref = not requested. */
export function useStockDocumentPdf(docRef: string | null | undefined): StockDocumentPdf {
  const enabled = Boolean(docRef) && !fixturesEnabled();
  const query = useQuery<Blob>({
    queryKey: ['warehouse', 'document-pdf', docRef],
    queryFn: () => httpBlob(pdfPath(docRef!), { headers: { Accept: 'application/pdf' } }),
    enabled,
    staleTime: 60_000,
    retry: false,
  });
  const blob = enabled ? query.data : undefined;
  const [src, setSrc] = React.useState<string | null>(null);
  React.useEffect(() => {
    if (!blob) {
      setSrc(null);
      return;
    }
    const url = URL.createObjectURL(blob);
    setSrc(url);
    return () => URL.revokeObjectURL(url);
  }, [blob]);
  return {
    src,
    loading: enabled && query.isPending,
    error: enabled && query.error ? { correlationId: isApiError(query.error) ? query.error.correlationId : null } : null,
  };
}
