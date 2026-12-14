/** Seller analytics (PF-12): profit report (SCR-222), ABC/XYZ (SCR-224), scorecard (SCR-227), dashboard (SCR-201). */
import type { OrderProfit } from '@/api/orders/sales-types';

export type ProfitPeriod = '30d' | '90d' | 'month';

export interface ProfitOrderRow {
  orderId: string;
  number: string;
  buyer: string;
  placedAt: string;
  profit: OrderProfit;
}

export interface ProfitTrendPoint {
  /** Month label key `jun`…`nov` or a day number. */
  label: string;
  current: number;
  previous: number;
}

export interface ProfitReport {
  period: ProfitPeriod;
  revenue: string;
  cogs: string;
  commission: string;
  profit: string;
  marginPct: number;
  /** Change vs the previous period, percent. */
  revenueDeltaPct: number;
  profitDeltaPct: number;
  /** Margin change vs the previous period, percent points. */
  marginDeltaPp: number;
  commissionPct: number;
  trend: ProfitTrendPoint[];
  orders: ProfitOrderRow[];
}

export type AbcClass = 'A' | 'B' | 'C';
export type XyzClass = 'X' | 'Y' | 'Z';

export interface AbcProduct {
  offerId: string;
  productName: string;
  abc: AbcClass;
  xyz: XyzClass;
  revenue90d: string;
  /** Coefficient of variation of weekly demand, percent. */
  cvPct: number;
}

export interface AbcXyzReport {
  /** Days of sales history used (E1 below 90). */
  historyDays: number;
  products: AbcProduct[];
}

export interface ScoreComponent {
  id: 'otif' | 'disputes' | 'cancellations';
  valuePct: number;
  weightPct: number;
  /** Component score 0–100 used in S_s. */
  score: number;
  count: number;
  total: number;
  /** Disputes accepted by the moderator. */
  accepted?: number;
}

export interface SellerScorecard {
  score: number | null;
  ordersInWindow: number;
  windowDays: number;
  components: ScoreComponent[];
  history: ProfitTrendPoint[];
}

export interface LowStockItem {
  offerId: string;
  productName: string;
  warehouse: string;
  available: number;
  reorderPoint: number;
  coverageDays: number;
  /** `low` = below reorder point; `rebalance` = a rebalance proposal exists (SCR-315). */
  kind: 'low' | 'rebalance';
}

export interface SalesTrendPoint {
  label: string;
  net: number;
}
