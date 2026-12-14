/**
 * Seller catalog (PF-03, SCR-202, SCR-206…212): my offers, master-catalog search, product proposals.
 * Prices are API decimal strings; margins are percent points (`22.4`).
 */

export type SellerOfferStatus = 'DRAFT' | 'ACTIVE' | 'PAUSED' | 'ARCHIVED';
export type SellerMasterStatus = 'PROVISIONAL' | 'ACTIVE';
/** "Źródło ceny": price list, markup rule, manual price. */
export type OfferPriceSource = 'PRICE_LIST' | 'MARKUP_RULE' | 'MANUAL';
export type BatchPolicy = 'FEFO' | 'FIFO' | 'LIFO';

export interface PriceTierValue {
  minQty: number;
  unitPrice: string;
}

export interface SellerOffer {
  id: string;
  masterProductId: string;
  productName: string;
  gtin: string;
  sku: string;
  category: string;
  unit: string;
  netPrice: string;
  unitCost: string;
  marginPct: number;
  available: number;
  status: SellerOfferStatus;
  masterStatus: SellerMasterStatus;
  /** PROVISIONAL master product: TTL end (ISO). */
  provisionalUntil: string | null;
  priceSource: OfferPriceSource;
  tiers: PriceTierValue[];
  moq: number;
  multiple: number;
  batchPolicy: BatchPolicy;
  warehouseIds: string[];
  /** Comparable attributes (DLG-212 Zamiennik), already formatted values keyed by attribute label key. */
  attributes: Record<string, string>;
  /** Active reservations (DLG-203). */
  reservations: { orders: number; quantity: number };
  updatedAt: string;
}

export interface SellerOfferSummary {
  /** Offers outside the demo page (the catalog has 128 active offers in 9 categories). */
  activeTotal: number;
  categories: number;
  lowMargin: number;
  outOfStock: number;
}

export interface CatalogProduct {
  id: string;
  name: string;
  brand: string;
  gtin: string;
  category: string;
  unit: string;
  /** "90 rolek · 210 kg" */
  pallet: string;
  sellers: number;
  fromPrice: string | null;
  status: SellerMasterStatus;
  verified: boolean;
  attributes: Record<string, string>;
}

export interface CatalogMatch {
  product: CatalogProduct;
  /** 1 = same GTIN. */
  similarity: number;
  exact: boolean;
}

export interface CatalogSearchResult {
  query: { gtin: string; name: string };
  /** The GTIN found an existing master product. */
  exact: CatalogMatch | null;
  similar: CatalogMatch[];
}

export type ProposalStatus = 'SUBMITTED' | 'AUTO_LINKED' | 'IN_REVIEW' | 'PROVISIONAL_CREATED' | 'APPROVED' | 'LINKED' | 'REJECTED';

export interface ProposalHistoryEntry {
  at: string;
  /** i18n key under `supplier.sales.proposals.history`. */
  event: 'submitted' | 'provisional' | 'review' | 'linked' | 'approved' | 'rejected' | 'autoLinked';
  note?: string;
}

export interface ProductProposal {
  id: string;
  productName: string;
  gtin: string;
  status: ProposalStatus;
  submittedAt: string;
  /** PROVISIONAL_CREATED: TTL end. */
  expiresAt: string | null;
  /** LINKED: master product the proposal was merged into. */
  linkedProductName: string | null;
  rejectReason: string | null;
  /** Saved draft for "Popraw i wyślij ponownie". */
  draft: NewProductDraft | null;
  history: ProposalHistoryEntry[];
}

export interface SellerWarehouse {
  id: string;
  code: string;
  name: string;
}

/** Wizard draft (SCR-207/208 → 209 → 210 → 211). */
export interface NewProductDraft {
  mode: 'offer' | 'proposal';
  /** offer: chosen master product. */
  masterProduct: CatalogProduct | null;
  /** proposal: product data. */
  product: {
    name: string;
    brand: string;
    gtin: string;
    category: string;
    unit: string;
    attributes: { capacity: string; ph: string; adrClass: string; sds: string };
    grossWeightKg: string;
    dimensionsMm: string;
    perPallet: number;
    photos: { id: string; name: string; size: number }[];
  };
  offer: {
    sku: string;
    batchPolicy: BatchPolicy;
    moq: number;
    multiple: number;
    warehouseId: string;
  };
  price: {
    mode: 'manual' | 'rule';
    netPrice: string;
    unitCost: string;
    markupPct: string;
    tiers: PriceTierValue[];
  };
  stock: {
    later: boolean;
    warehouseId: string;
    quantity: number;
    batch: string;
    expiry: string;
    location: string;
  };
  /** Best similarity among catalog candidates (decides the result path). */
  bestSimilarity: number;
}

export interface SubmitNewProductResult {
  outcome: 'AUTO_LINKED' | 'IN_REVIEW' | 'PROVISIONAL_CREATED';
  proposalId: string;
  offerId: string;
  /** PZ draft number when an initial stock was entered. */
  receiptDraft: string | null;
}
