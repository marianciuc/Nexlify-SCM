import type { PriceSource } from '@/components/money/PriceSourceTag';

/** Master catalog product status (81 §3 `masterProduct`). */
export type CatalogProductStatus = 'ACTIVE' | 'PROVISIONAL' | 'MERGED';
/** Seller offer status (81 §3 `offer`). */
export type OfferStatus = 'ACTIVE' | 'PAUSED' | 'ARCHIVED';

export interface OfferTier {
  minQty: number;
  /** Net unit price, decimal string. */
  unitPrice: string;
}

export interface SellerSummary {
  id: string;
  name: string;
  city: string;
  nip: string;
  /** Seller reliability S_s 0–100 (TierBadge seller). */
  score: number;
  ordersCount: number;
  verified: boolean;
}

/** One seller's offer for a master product (SCR-103 offers table, DLG-101). */
export interface ProductOffer {
  id: string;
  masterProductId: string;
  seller: SellerSummary;
  status: OfferStatus;
  /** Tiers ascending by `minQty`; the first tier is the base price. */
  tiers: OfferTier[];
  /** Price source of the lowest offered price (contract / tier / base…). */
  priceSource: PriceSource;
  moq: number;
  /** Order multiple (krotność). */
  step: number;
  stock: number;
  unit: string;
  /** Earliest delivery date (ISO date). */
  deliveryFrom: string;
  /** Logistic profile per unit (delivery quote). */
  weightKg: number;
}

export interface ProductParam {
  label: string;
  value: string;
}

export interface MasterProduct {
  id: string;
  name: string;
  gtin: string;
  /** Top-level category id (`packaging`, `chemicals`, `safety`). */
  categoryId: string;
  /** Breadcrumb under the title, e.g. ['Opakowania', 'Folie']. */
  categoryPath: string[];
  status: CatalogProductStatus;
  /** MERGED: id of the reference product the old URL redirects to (S2). */
  mergedIntoId?: string;
  params: ProductParam[];
  photos: number;
  offers: ProductOffer[];
  /** Number of the seller's warehouses with stock (tile "Dostępne: N magazyny"). */
  warehouses: number;
}

export interface CatalogFilters {
  q?: string;
  category?: string;
  seller?: string;
  /** `now` = only in stock. */
  availability?: string;
  /** `relevance` | `priceAsc` | `priceDesc`. */
  sort?: string;
}

export interface CatalogCategory {
  id: string;
  name: string;
}

export interface CatalogPage {
  items: MasterProduct[];
  /** All products in the catalog (header "1 284 produkty od 37 … sprzedawców"). */
  totalProducts: number;
  totalSellers: number;
  categories: CatalogCategory[];
  sellers: SellerSummary[];
}
