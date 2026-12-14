/**
 * Seller view of orders (SCR-213 / SCR-214 / SCR-223, DLG-208 / DLG-209). The orders themselves are the
 * buyer's `PurchaseOrder`s (one store for both sides, so a buyer checkout to ChemPol shows up here and a
 * seller cancel / dispute answer shows up on the buyer side). Money = decimal strings.
 */
import type { PurchaseOrder, PurchaseOrderLine } from './purchase-types';

/** Seller-side stage (SCR-213 status chip + tabs): derived from the order status and warehouse progress. */
export type SalesStage =
  | 'risk'
  | 'new'
  | 'toPick'
  | 'ready'
  | 'shipped'
  | 'delivered'
  | 'completed'
  | 'disputed'
  | 'cancelled';

/** SCR-213 tabs: Wszystkie / Nowe / W realizacji / Zakończone / Anulowane. */
export type SalesTab = 'all' | 'new' | 'active' | 'done' | 'cancelled';

export interface SalesBuyer {
  /** "Hurtownia Bracia Nowak" (lists). */
  name: string;
  /** "Hurtownia Bracia Nowak sp. j." (detail). */
  legalName: string;
  nip: string;
  /** "ul. Szyszkowa 35, Warszawa" */
  address: string;
}

/** FEFO batch allocation of a line (reservation and, after picking, the batches written off). */
export interface BatchAllocation {
  batch: string;
  quantity: number;
  /** Net unit cost of the batch (PZ landed cost, after PZK corrections). */
  unitCost: string;
}

export interface SalesOrderLine extends PurchaseOrderLine {
  allocations: BatchAllocation[];
}

/** PZK correction that changed the cost of a batch used by the order (SCR-223 S1). */
export interface CostAdjustment {
  /** `PZK/SZC1/2026/11/0003` */
  document: string;
  /** PZ the correction applies to. */
  receipt: string;
  batch: string;
  /** Unit cost delta, net. */
  unitDelta: string;
  /** COGS delta of this order, net. */
  orderDelta: string;
}

export interface SellerDisputeResponse {
  position: DisputePosition;
  comment: string;
  attachments: string[];
  at: string;
}

/** DLG-209 Stanowisko: invoice correction, re-shipment, rejection (needs evidence). */
export type DisputePosition = 'credit' | 'reship' | 'reject';

/** DLG-208 reasons (cancellation before pick-up). */
export type SellerCancelReason = 'outOfStock' | 'priceError' | 'cannotDeliver' | 'buyerRequest' | 'other';

export interface SalesOrder extends Omit<PurchaseOrder, 'lines'> {
  lines: SalesOrderLine[];
  buyer: SalesBuyer;
  stage: SalesStage;
  /** Ready for pick-up by (cut-off 14:00 the day before the delivery window). */
  readyBy: string | null;
  /** Planned pick-up trip (TR-0412). */
  pickupTrip: string | null;
  /** Goods issue document (WZ), draft until the warehouse confirms. */
  goodsIssue: { number: string; status: 'DRAFT' | 'APPROVED' } | null;
  /** Commission rate snapshot of the order (note 35 §4), percent points. */
  commissionPct: number;
  costAdjustment: CostAdjustment | null;
  /** Buyer dispute details as the seller sees them (DLG-209 header). */
  disputeClaim: { lineName: string; quantity: number; unit: string; value: string; description: string; pod: string } | null;
  sellerResponse: SellerDisputeResponse | null;
  /** Seller cancellation (DLG-208). */
  sellerCancel: { reason: SellerCancelReason; message: string; at: string } | null;
}

/** Order profit (SCR-214 Rozliczenie, SCR-222 rows, SCR-223). */
export interface OrderProfit {
  revenue: string;
  cogs: string;
  commission: string;
  profit: string;
  /** Gross margin after commission, percent points: profit / revenue. */
  marginPct: number;
  /** Margin before the PZK correction (SCR-223 "było 20,6 %"). */
  marginBeforeAdjustmentPct: number | null;
  rows: ProfitRow[];
  quantity: number;
}

/** One line × batch row of SCR-223. */
export interface ProfitRow {
  key: string;
  productName: string;
  batch: string;
  quantity: number;
  unit: string;
  revenue: string;
  unitCost: string;
  cogs: string;
  commission: string;
  profit: string;
  adjusted: boolean;
}
