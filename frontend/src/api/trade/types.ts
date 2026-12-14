/**
 * Wire shapes of the direct sales and purchases API (`/api/v1/inventory/counterparties`, `/trade-price-lists`,
 * `/trade-prices/resolve`). Names are the record components of `CounterpartyDtos`, `RegistryDtos`,
 * `TradePriceDtos` and `CounterpartySummaryDtos` in `backend/inventory`.
 *
 * Money in PLN: net prices carry 4 decimals, sums 2. Keys the caller's role may not see are ABSENT from the
 * JSON (trade prices for a plain warehouse operator, cost and margin without cost visibility): they are optional here.
 */

export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

// ---------------------------------------------------------------- counterparties

export type CounterpartyStatus = 'ACTIVE' | 'ARCHIVED';
/** `kind` filter of the list; empty = both. */
export type CounterpartyKind = 'CUSTOMER' | 'SUPPLIER';
/** `status` filter of the list: the backend defaults to ACTIVE. */
export type CounterpartyStatusFilter = CounterpartyStatus | 'ALL';

/** `CounterpartyDtos.CounterpartyInput`. A PUT replaces the whole counterparty. */
export interface CounterpartyInput {
  name: string;
  shortName?: string | null;
  nip?: string | null;
  regon?: string | null;
  krs?: string | null;
  street?: string | null;
  postalCode?: string | null;
  city?: string | null;
  /** Two-letter code, `PL` by default. */
  country?: string | null;
  email?: string | null;
  phone?: string | null;
  isCustomer?: boolean;
  isSupplier?: boolean;
  paymentTermDays?: number | null;
  discountPct?: number | null;
  priceListId?: string | null;
  note?: string | null;
}

/** `CounterpartyDtos.CounterpartyView`. `platformCompanyName` = public name of the platform company with this NIP. */
export interface CounterpartyView {
  id: string;
  name: string;
  shortName: string | null;
  nip: string | null;
  regon: string | null;
  krs: string | null;
  street: string | null;
  postalCode: string | null;
  city: string | null;
  country: string | null;
  email: string | null;
  phone: string | null;
  isCustomer: boolean;
  isSupplier: boolean;
  paymentTermDays: number;
  discountPct: number | null;
  priceListId: string | null;
  note: string | null;
  status: CounterpartyStatus;
  vatStatus: string | null;
  registryCheckedAt: string | null;
  platformCompanyName: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface CounterpartiesQuery {
  q?: string;
  kind?: CounterpartyKind | '';
  status?: CounterpartyStatusFilter;
  /** 0-based. */
  page?: number;
  size?: number;
}

/** `RegistryDtos.RegistryLookupView` — the lookup always answers 200. */
export type RegistryResult = 'FOUND' | 'NOT_FOUND' | 'UNAVAILABLE';
/** `warning` is never an error code: `REGISTRY_UNAVAILABLE` (nobody answered, or no VAT status), `ENTITY_INACTIVE` (closed). */
export type RegistryWarning = 'REGISTRY_UNAVAILABLE' | 'ENTITY_INACTIVE' | null;

export interface RegistryLookupView {
  result: RegistryResult;
  warning: RegistryWarning;
  /** `MOCK` when any registry that contributed data was a mock, `LIVE` only when all were live; null when unknown. */
  mode: 'MOCK' | 'LIVE' | null;
  name: string | null;
  street: string | null;
  postalCode: string | null;
  city: string | null;
  regon: string | null;
  krs: string | null;
  vatStatus: string | null;
  alreadyInDirectory: boolean;
  existingCounterpartyId: string | null;
}

/** `CounterpartySummaryDtos`. `turnoverNet12m` is absent for a role without trade prices (an operator). */
export interface CounterpartyDocRef {
  id: string;
  number: string;
  type: string;
  status: string;
  docDate: string;
}

export interface CounterpartyOrderRef {
  id: string;
  number: string;
  kind: 'SALES' | 'PURCHASE';
  status: string;
  orderDate: string;
}

export interface CounterpartySummary {
  counterpartyId: string;
  openSalesOrders: number;
  openPurchaseOrders: number;
  turnoverNet12m?: number | null;
  lastDocuments: CounterpartyDocRef[];
  lastOrders: CounterpartyOrderRef[];
}

// ---------------------------------------------------------------- price lists

/** `TradePriceDtos.PriceItemInput`: `minQty` and `netPrice` per base unit; a null `minQty` means 1. */
export interface PriceItemInput {
  productId: string;
  minQty?: number | null;
  netPrice: number;
}

export interface PriceItemView {
  productId: string;
  sku: string;
  name: string;
  minQty: number;
  netPrice: number;
}

/** `active`: null keeps the stored flag (true on create); `items` replaces the whole tier set. */
export interface PriceListInput {
  name: string;
  validFrom?: string | null;
  validTo?: string | null;
  active?: boolean | null;
  items: PriceItemInput[];
}

export interface PriceListView {
  id: string;
  name: string;
  validFrom: string | null;
  validTo: string | null;
  active: boolean;
  items: PriceItemView[];
}

/** A list row without its tiers. */
export interface PriceListRow {
  id: string;
  name: string;
  validFrom: string | null;
  validTo: string | null;
  active: boolean;
  itemCount: number;
}

export interface PriceListsQuery {
  q?: string;
  /** ACTIVE (default) / ARCHIVED / ALL, as the counterparties. */
  status?: CounterpartyStatusFilter;
  page?: number;
  size?: number;
}

/** `PUT /counterparties/{id}/prices` replaces the whole set; periods may overlap. */
export interface CounterpartyPriceInput {
  productId: string;
  minQty?: number | null;
  netPrice: number;
  validFrom?: string | null;
  validTo?: string | null;
}

export interface CounterpartyPriceView {
  productId: string;
  sku: string;
  name: string;
  minQty: number;
  netPrice: number;
  validFrom: string | null;
  validTo: string | null;
}

// ---------------------------------------------------------------- price resolution

export interface ResolveLineInput {
  productId: string;
  /** Blank = the base unit. */
  unit?: string | null;
  quantity: number;
}

export interface ResolveRequest {
  counterpartyId?: string | null;
  /** Null = today. */
  date?: string | null;
  lines: ResolveLineInput[];
}

/** Price order of the design: the counterparty's own price, its price list (less the discount), the product's base price, manual. */
export type PriceSource = 'INDIVIDUAL' | 'PRICE_LIST' | 'BASE' | 'MANUAL';

/**
 * `TradePriceDtos.ResolvedLine`. `unitNetPrice` is per line unit, null for MANUAL; `unitCost` and `belowCost` are
 * filled for roles with cost visibility only, the price keys are cut for a plain operator.
 */
export interface ResolvedLine {
  productId: string;
  unit: string;
  quantity: number;
  baseQuantity: number;
  unitNetPrice?: number | null;
  priceSource?: PriceSource;
  discountPct?: number | null;
  vatRate?: string;
  unitCost?: number | null;
  belowCost?: boolean | null;
}

// ---------------------------------------------------------------- sales orders

export type SalesOrderStatus = 'DRAFT' | 'CONFIRMED' | 'PARTIALLY_ISSUED' | 'ISSUED' | 'CANCELLED' | 'CLOSED';
export type PurchaseOrderStatus =
  | 'DRAFT'
  | 'SENT'
  | 'PARTIALLY_RECEIVED'
  | 'RECEIVED'
  | 'CANCELLED'
  | 'CLOSED';

/** `SalesOrderDelivery.mode`: the buyer collects (default) or the seller's own fleet carries the goods (WS-6 §5.11). */
export type DeliveryMode = 'PICKUP' | 'OWN_FLEET';
/** `SalesOrderDelivery.STATUSES`: NONE for a pickup; the others follow the order and the shipment's events. */
export type DeliveryStatus = 'NONE' | 'REQUESTED' | 'READY' | 'PLANNED' | 'IN_TRANSIT' | 'DELIVERED' | 'FAILED' | 'CANCELLED';

/** `SalesOrderDtos.DeliveryInput`; absent = PICKUP. The window defaults to 08:00-16:00 on the server. */
export interface SalesOrderDeliveryInput {
  mode: DeliveryMode;
  street?: string | null;
  postalCode?: string | null;
  city?: string | null;
  lat?: number | null;
  lng?: number | null;
  /** ISO date. */
  date?: string | null;
  /** `HH:mm`. */
  windowFrom?: string | null;
  windowTo?: string | null;
  note?: string | null;
}

/** `SalesOrderDtos.DeliveryView`: always present on an order (a pickup has `mode` PICKUP and status NONE). */
export interface SalesOrderDelivery {
  mode: DeliveryMode;
  street: string | null;
  postalCode: string | null;
  city: string | null;
  lat: number | null;
  lng: number | null;
  date: string | null;
  windowFrom: string | null;
  windowTo: string | null;
  note: string | null;
  status: DeliveryStatus;
  /** `DW/…` of the shipment in the partner pool, once it exists. */
  shipmentNumber: string | null;
  deliveredAt: string | null;
}

/**
 * `SalesOrderDtos.LineInput`. `netPrice` (per line unit) is a manual price and makes the source MANUAL; ABSENT, the
 * server resolves the price (counterparty prices, price list, base price, less the counterparty discount).
 * `discountPct` is the line discount (0..100), absent = 0.
 */
export interface SalesOrderLineInput {
  productId: string;
  /** Blank / absent = the base unit. */
  unit?: string | null;
  quantity: number;
  netPrice?: number | null;
  discountPct?: number | null;
}

/** `SalesOrderDtos.SalesOrderInput`. Absent `orderDate` = today, absent `dueDate` stays empty (expected issue date). */
export interface SalesOrderInput {
  counterpartyId: string;
  warehouseId: string;
  orderDate?: string | null;
  /** The EXPECTED ISSUE DATE: optional, never defaulted. */
  dueDate?: string | null;
  paymentTermDays?: number | null;
  customerRef?: string | null;
  note?: string | null;
  lines: SalesOrderLineInput[];
  /** Absent = PICKUP. */
  delivery?: SalesOrderDeliveryInput | null;
}

/**
 * `SalesOrderDtos.LineView`. Price keys are ABSENT for a role without `trade.price.view`; `unitCost`, `marginPct`
 * and `belowCost` need cost visibility. Availability (base units) is null on ISSUED / CLOSED / CANCELLED orders.
 */
export interface SalesOrderLine {
  id: string;
  lineNo: number;
  productId: string;
  sku: string;
  name: string;
  unit: string;
  quantity: number;
  baseQuantity: number;
  issuedBase: number;
  /** Base units already invoiced by direct invoices (WS-3). */
  invoicedBase: number;
  netPrice?: number | null;
  discountPct?: number | null;
  priceSource?: PriceSource | null;
  vatRate?: string | null;
  lineNet?: number | null;
  lineVat?: number | null;
  lineGross?: number | null;
  unitCost?: number | null;
  marginPct?: number | null;
  belowCost?: boolean | null;
  availableNow?: number | null;
  availableAfterOtherOrders?: number | null;
  shortage?: boolean | null;
}

/** A stock document (WZ / PZ) of an order. */
export interface OrderDocRef {
  id: string;
  number: string | null;
  type: string;
  status: string;
}

export interface SalesOrder {
  id: string;
  number: string | null;
  status: SalesOrderStatus;
  counterpartyId: string;
  counterpartyName: string;
  warehouseId: string;
  warehouseCode: string | null;
  orderDate: string;
  dueDate: string | null;
  paymentTermDays: number;
  customerRef: string | null;
  note: string | null;
  totalNet?: number | null;
  totalVat?: number | null;
  totalGross?: number | null;
  invoiceStatus: string | null;
  /** Gross of the order's live advances (WS-4); absent for a warehouse operator, like the totals. */
  advanceGross?: number | null;
  lines: SalesOrderLine[];
  documents: OrderDocRef[];
  delivery: SalesOrderDelivery;
}

/** A row of the order list (`SalesOrderSummary`). */
export interface SalesOrderSummary {
  id: string;
  number: string | null;
  status: SalesOrderStatus;
  counterpartyId: string;
  counterpartyName: string;
  warehouseId: string;
  orderDate: string;
  dueDate: string | null;
  totalNet?: number | null;
  totalGross?: number | null;
  invoiceStatus: string | null;
  lineCount: number;
  deliveryMode: DeliveryMode;
  deliveryStatus: DeliveryStatus;
}

export interface OrdersQuery<S extends string = string> {
  status?: S | '';
  counterpartyId?: string;
  from?: string;
  to?: string;
  page?: number;
  size?: number;
}

/** The sales-order list also filters by delivery: a comma-separated `DeliveryStatus` list ("Do dostawy"). */
export interface SalesOrdersQuery extends OrdersQuery<SalesOrderStatus> {
  deliveryStatus?: string;
}

// ---------------------------------------------------------------- purchase orders

/** `PurchaseOrderDtos.LineInput`: `netPrice` absent = the last purchase price of the product (null when none). */
export interface PurchaseOrderLineInput {
  productId: string;
  unit?: string | null;
  quantity: number;
  netPrice?: number | null;
}

export interface PurchaseOrderInput {
  counterpartyId: string;
  warehouseId: string;
  orderDate?: string | null;
  /** Optional, never defaulted. */
  expectedDate?: string | null;
  supplierRef?: string | null;
  note?: string | null;
  lines: PurchaseOrderLineInput[];
}

export interface PurchaseOrderLine {
  id: string;
  lineNo: number;
  productId: string;
  sku: string;
  name: string;
  unit: string;
  quantity: number;
  baseQuantity: number;
  receivedBase: number;
  overReceivedBase: number;
  netPrice?: number | null;
  vatRate?: string | null;
  lineNet?: number | null;
  lineVat?: number | null;
  lineGross?: number | null;
}

export interface PurchaseOrder {
  id: string;
  number: string | null;
  status: PurchaseOrderStatus;
  counterpartyId: string;
  counterpartyName: string;
  warehouseId: string;
  warehouseCode: string | null;
  orderDate: string;
  expectedDate: string | null;
  supplierRef: string | null;
  note: string | null;
  totalNet?: number | null;
  totalVat?: number | null;
  totalGross?: number | null;
  lines: PurchaseOrderLine[];
  documents: OrderDocRef[];
}

export interface PurchaseOrderSummary {
  id: string;
  number: string | null;
  status: PurchaseOrderStatus;
  counterpartyId: string;
  counterpartyName: string;
  warehouseId: string;
  orderDate: string;
  expectedDate: string | null;
  totalNet?: number | null;
  totalGross?: number | null;
  lineCount: number;
}

// ---------------------------------------------------------------- reports

export type ReportGroupBy = 'counterparty' | 'product' | 'month';
export type ReportKind = 'sales' | 'purchases';

export interface ReportParams {
  from: string;
  to: string;
  groupBy: ReportGroupBy;
  counterpartyId?: string;
  productId?: string;
  /** 0-based. */
  page?: number;
  size?: number;
}

/** `TradeReportDtos.SalesReportRow`; the cost keys are absent without cost visibility. */
export interface SalesReportRow {
  key: string;
  label: string;
  quantity: number;
  revenueNet: number;
  cogsNet?: number | null;
  marginNet?: number | null;
  marginPct?: number | null;
}

export interface SalesReportTotals {
  quantity: number;
  revenueNet: number;
  cogsNet?: number | null;
  marginNet?: number | null;
  marginPct?: number | null;
}

export interface PurchaseReportRow {
  key: string;
  label: string;
  quantity: number;
  amountNet: number;
  avgNetPrice: number | null;
}

export interface PurchaseReportTotals {
  quantity: number;
  amountNet: number;
  avgNetPrice: number | null;
}

export interface SalesReportPage extends PageResponse<SalesReportRow> {
  totals: SalesReportTotals;
}

export interface PurchaseReportPage extends PageResponse<PurchaseReportRow> {
  totals: PurchaseReportTotals;
}
