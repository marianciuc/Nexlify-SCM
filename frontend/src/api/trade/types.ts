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
