/**
 * Types of the forecast and analysis API (analytics `forecast/web/ForecastDtos.java`; TS names = record names, the
 * honesty test `forecast-fixtures.test.tsx` parses the Java records). Quantities are numbers, money and unit prices
 * decimal strings, percentages fractions (`0.1834`), instants ISO-8601 strings, dates `yyyy-MM-dd`.
 * Every undefined number is `null` (with a reason string next to it) — never `NaN` or `Infinity`.
 */

export type RunTrigger = 'NIGHTLY' | 'MANUAL' | 'SETTINGS' | 'PRODUCT';
export type RunStatus = 'RUNNING' | 'OK' | 'FAILED';
export type ReplenishmentStatus = 'ORDER_NOW' | 'ORDER_SOON' | 'OVERSTOCK' | 'DEAD' | 'OK' | 'NO_HISTORY' | 'EXCLUDED';
export type DemandClass = 'SMOOTH' | 'ERRATIC' | 'INTERMITTENT' | 'LUMPY' | 'NO_DEMAND';
export type ForecastMethod = 'MA4' | 'SES' | 'SBA' | 'SES_SEASONAL';
export type LeadTimeSource = 'OVERRIDE' | 'OBSERVED_PRODUCT' | 'OBSERVED_SUPPLIER' | 'DEFAULT';
export type WapeQuality = 'GOOD' | 'MODERATE' | 'LOW';
export type PurchaseVerdict = 'TOO_MUCH' | 'TOO_LITTLE' | 'BALANCED';
export type StockHealthStatus = 'DEAD' | 'SLOW' | 'NEW' | 'ACTIVE';
export type AgeBucketCode = 'D0_30' | 'D31_90' | 'D91_180' | 'D181_365' | 'D365_PLUS';
export type CostChannel = 'DIRECT' | 'MARKET' | 'ALL';
export type SeasonalityStrength = 'NONE' | 'WEAK' | 'STRONG';

export interface RunView {
  id: string;
  trigger: RunTrigger;
  status: RunStatus;
  startedAt: string;
  finishedAt: string | null;
  asOfWeek: string;
  products: number;
  requestedByEmail: string | null;
  error: string | null;
}

export interface SettingsView {
  serviceLevel: string;
  reviewWeeks: number;
  overstockWeeks: number;
  deadStockDays: number;
  defaultLeadTimeDays: number;
  version: number;
  updatedAt: string | null;
  updatedByEmail: string | null;
}

export interface SettingsInput {
  serviceLevel?: string | null;
  reviewWeeks?: number | null;
  overstockWeeks?: number | null;
  deadStockDays?: number | null;
  defaultLeadTimeDays?: number | null;
  version?: number | null;
}

export interface SettingsSaved {
  settings: SettingsView;
  run: RunView | null;
  runDeferred: boolean;
  nextAllowedAt: string | null;
}

export interface ProductSettingsInput {
  leadTimeDays?: number | null;
  excluded?: boolean | null;
  note?: string | null;
  version?: number | null;
}

export interface ProductSettingsView {
  productId: string;
  leadTimeDays: number | null;
  excluded: boolean;
  note: string | null;
  version: number;
  updatedAt: string | null;
  updatedByEmail: string | null;
}

export interface ProductSettingsSaved {
  settings: ProductSettingsView;
  item: ReplenishmentItem | null;
}

export interface SupplierRef {
  id: string;
  name: string;
}

export interface ReplenishmentList {
  run: RunView | null;
  settings: SettingsView | null;
  counts: Record<string, number>;
  items: ReplenishmentItem[];
}

export interface ReplenishmentItem {
  productId: string;
  sku: string;
  name: string;
  unit: string;
  status: ReplenishmentStatus;
  demandClass: DemandClass | null;
  method: ForecastMethod | null;
  velocity4w: number | null;
  velocity13w: number | null;
  forecastWeekly: number | null;
  wape: number | null;
  wapeReason: string | null;
  wapeQuality: WapeQuality | null;
  leadTimeDays: number | null;
  leadTimeSource: LeadTimeSource | null;
  safetyStock: number | null;
  reorderPoint: number | null;
  currentRopTotal: number | null;
  available: number | null;
  onOrder: number | null;
  suggestedQty: number | null;
  coverWeeks: number | null;
  excessQty: number | null;
  excessValue: string | null;
  purchaseVerdict: PurchaseVerdict | null;
  purchased26w: number | null;
  sold26w: number | null;
  supplier: SupplierRef | null;
  warehouseId: string | null;
}

export interface HistoryWeek {
  week: string;
  direct: number;
  market: number;
}

export interface ForecastPointView {
  week: string;
  value: number;
  lo80: number;
  hi80: number;
}

export interface BacktestPointView {
  week: string;
  actual: number;
  forecast: number;
}

export interface CandidateView {
  method: ForecastMethod;
  alpha: number | null;
  wape: number | null;
  bias: number | null;
  mase: number | null;
  sigmaE: number | null;
  reason: string | null;
  maseReason: string | null;
}

export interface SeasonYear {
  year: number;
  months: (number | null)[];
}

export interface SeasonalityView {
  indices: (number | null)[];
  strength: SeasonalityStrength;
  reason: string | null;
  years: SeasonYear[];
}

export interface LeadTimeObservationView {
  purchaseOrderNumber: string;
  supplierName: string | null;
  sentOn: string | null;
  firstReceiptOn: string;
  documentNumber: string;
  days: number;
}

export interface LeadTimeView {
  days: number | null;
  sdDays: number | null;
  source: LeadTimeSource;
  observations: LeadTimeObservationView[];
}

export interface CalculationView {
  z: number;
  serviceLevel: string;
  leadTimeWeeks: number;
  sigmaE: number | null;
  sigmaESource: string;
  d: number;
  sigmaLWeeks: number;
  dlt: number;
  safetyStock: number;
  reorderPoint: number;
  reviewWeeks: number;
  orderUpTo: number;
  position: number;
}

export interface LevelView {
  warehouseId: string;
  code: string;
  reorderPoint: number | null;
  maxLevel: number | null;
  reorderQty: number | null;
}

export interface RunHistoryRow {
  runId: string;
  finishedAt: string;
  trigger: RunTrigger;
  requestedByEmail: string | null;
  method: ForecastMethod | null;
  forecastWeekly: number | null;
  reorderPoint: number | null;
  wape: number | null;
}

export interface ReplenishmentDetail {
  item: ReplenishmentItem;
  runId: string;
  history: HistoryWeek[];
  forecast: ForecastPointView[];
  backtest: BacktestPointView[];
  candidates: CandidateView[];
  baselineWape: number | null;
  seasonality: SeasonalityView | null;
  leadTime: LeadTimeView | null;
  calculation: CalculationView | null;
  levels: LevelView[];
  runs: RunHistoryRow[];
  productSettings: ProductSettingsView | null;
}

export interface AuditView {
  id: string;
  at: string;
  actorEmail: string | null;
  action: string;
  productId: string | null;
  details: Record<string, unknown>;
}

// ---------------------------------------------------------------------------------------- every plan (spec §7.3)

export interface AgeBucketView {
  bucket: AgeBucketCode;
  qty: number;
  /** `null` for a caller without cost visibility (a purchaser). */
  valueNet: string | null;
}

export interface StockHealthTotals {
  available: number;
  /** `null` without cost visibility, as `deadValueNet`. */
  valueNet: string | null;
  deadCount: number;
  deadValueNet: string | null;
}

export interface StockHealthItem {
  productId: string;
  sku: string;
  name: string;
  available: number;
  valueNet: string | null;
  ageing: AgeBucketView[];
  velocity4w: number;
  velocity13w: number;
  velocity52w: number;
  trend: number | null;
  lastSaleAt: string | null;
  daysWithoutSale: number | null;
  coverWeeks: number | null;
  status: StockHealthStatus;
}

export interface StockHealthView {
  asOf: string;
  deadStockDays: number;
  ageing: AgeBucketView[];
  totals: StockHealthTotals;
  items: StockHealthItem[];
}

export interface ProductSales {
  productId: string;
  weeks: HistoryWeek[];
  velocity4w: number;
  velocity13w: number;
  velocity52w: number;
  trend: number | null;
  lastSaleAt: string | null;
  revenueNet: string;
}

export interface PriceRow {
  productId: string;
  sku: string;
  name: string;
  lastPrice: string;
  lastSupplier: SupplierRef | null;
  avgPrice: string;
  prevAvgPrice: string | null;
  changePct: number | null;
  minPrice: string;
  maxPrice: string;
  receipts: number;
}

export interface SpendRow {
  month: string;
  supplierId: string;
  supplierName: string;
  amountNet: string;
}

export interface PurchasePriceList {
  from: string;
  to: string;
  items: PriceRow[];
  spendByMonth: SpendRow[];
  topIncreases: PriceRow[];
}

export interface ReceiptRow {
  postedAt: string;
  documentNumber: string;
  purchaseOrderNumber: string | null;
  supplierName: string | null;
  quantity: number;
  unitPrice: string;
  amountNet: string;
  leadTimeDays: number | null;
}

export interface SupplierPriceRow {
  supplierId: string;
  name: string;
  avgPrice: string;
  lastPrice: string;
  receipts: number;
  avgLeadTimeDays: number | null;
}

/** Empty `receipts` = the product was never bought on a PZ of a supplier order ("no purchases"). */
export interface ProductPrices {
  receipts: ReceiptRow[];
  suppliers: SupplierPriceRow[];
  cheapestSupplierId: string | null;
}

export interface CostRow {
  productId: string;
  sku: string;
  name: string;
  channel: CostChannel;
  soldQty: number;
  revenueNet: string;
  costedRevenueNet: string;
  costNet: string;
  marginNet: string;
  marginPct: number | null;
  linesWithoutCost: number;
}

export interface CostsView {
  from: string;
  to: string;
  items: CostRow[];
}

// ------------------------------------------------------------------------------------------------ query params

export interface ReplenishmentParams {
  status?: ReplenishmentStatus;
  q?: string;
  supplierId?: string;
  sort?: string;
}

export interface AuditParams {
  productId?: string;
  limit?: number;
}

export interface PeriodParams {
  from?: string;
  to?: string;
}

export interface PurchasePriceParams extends PeriodParams {
  supplierId?: string;
}
