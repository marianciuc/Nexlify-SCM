/**
 * Master-catalog administration (Figma 07: SCR-703…707, DLG-704/705; vault 33 §8, flow 47):
 * duplicate pairs among ACTIVE products, merge with a master card, category attributes, master products.
 */

/** `masterProduct` machine (vault 81). */
export type MasterProductStatus = 'PROVISIONAL' | 'ACTIVE' | 'MERGED' | 'REJECTED' | 'DISCONTINUED';

/** One seller offer shown on a merge card ("ChemPol S.A. · 38,50 zł · MOQ 12"). */
export interface CatalogOfferSummary {
  id: string;
  sellerName: string;
  /** Net unit price, decimal string. */
  price: string;
  moq: number;
}

/** Snapshot of a master product inside a duplicate pair. */
export interface DuplicateCard {
  productId: string;
  name: string;
  gtin: string;
  brand: string;
  /** Capacity as entered on the card ("5 l", "5000 ml"); `capacityMl` is the normalised value. */
  capacity: string | null;
  capacityMl: number | null;
  categoryName: string;
  photos: number;
  offers: CatalogOfferSummary[];
  /** Buyers watching the product (price alerts / favourites) — moved to the master on merge. */
  watchers: number;
}

/** PENDING = "Do decyzji", DIFFERENT = "Różne" (dismissed), MERGED = "Scalone". */
export type DuplicatePairStatus = 'PENDING' | 'DIFFERENT' | 'MERGED';

export interface DuplicatePair {
  id: string;
  /** Similarity 0,70–0,90 (≥ 0,90 is merged automatically). */
  score: number;
  status: DuplicatePairStatus;
  categoryId: string;
  /** When the nightly duplicate job proposed the pair. */
  detectedAt: string;
  /** A = master card (wzorzec), B = merged into A. */
  a: DuplicateCard;
  b: DuplicateCard;
}

/** Attribute rows compared on SCR-704; `photos` are always united (A + B). */
export type MergeAttributeKey = 'name' | 'gtin' | 'brand' | 'capacity' | 'category' | 'photos';
export type MergeSide = 'A' | 'B';

export interface MergeProductsInput {
  pairId: string;
  /** Chosen side per differing attribute (default A). */
  choices: Partial<Record<MergeAttributeKey, MergeSide>>;
}

export interface CatalogAdminCategory {
  id: string;
  name: string;
  /** Attributes inherited from parent categories (not editable here). */
  inheritedAttributes: number;
  productCount: number;
}

export type CategoryAttributeType = 'TEXT' | 'NUMBER' | 'NUMBER_UNIT' | 'LIST' | 'FILE' | 'BOOLEAN';

export interface CategoryAttribute {
  id: string;
  categoryId: string;
  name: string;
  type: CategoryAttributeType;
  /** Unit(s), e.g. "%", "l, ml", "PDF"; null = none. */
  unit: string | null;
  required: boolean;
  /** Shown as a facet in the buyer catalog. */
  filterable: boolean;
  /** Allowed values for LIST. */
  values: string[];
}

export interface SaveCategoryAttributeInput {
  categoryId: string;
  /** Omit to create. */
  attributeId?: string;
  name: string;
  type: CategoryAttributeType;
  unit: string | null;
  required: boolean;
  filterable: boolean;
  values: string[];
}

export type ProductHistoryKind = 'CREATED' | 'CATEGORY' | 'MERGED' | 'EDITED' | 'DISCONTINUED';

export interface ProductHistoryEntry {
  id: string;
  kind: ProductHistoryKind;
  /** Merged product name for MERGED. */
  subject?: string;
  at: string;
  actor: string;
}

export interface BrandSynonyms {
  brand: string;
  aliases: string[];
}

export interface MasterProductAdmin {
  id: string;
  name: string;
  gtin: string;
  brand: string;
  categoryId: string;
  categoryName: string;
  /** Capacity in litres (null when the category has none). */
  volumeL: number | null;
  /** "Zastosowanie" list value. */
  application: string | null;
  status: MasterProductStatus;
  /** DISCONTINUED but existing offers still run out ("Wycofywany"). */
  phasingOut?: boolean;
  offers: number;
  updatedAt: string;
  brandSynonyms: BrandSynonyms[];
  history: ProductHistoryEntry[];
}

/** Lifecycle filter of SCR-706 (masterProduct statuses + the phase-out state). */
export type ProductLifecycle = 'ACTIVE' | 'PHASING_OUT' | 'DISCONTINUED' | 'PROVISIONAL' | 'MERGED' | 'REJECTED';

export interface UpdateMasterProductInput {
  productId: string;
  name: string;
  brand: string;
  volumeL: number | null;
  application: string | null;
}
