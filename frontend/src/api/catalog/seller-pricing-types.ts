/**
 * Seller pricing (PF-14, note 35): offer card extras (SCR-203), price lists (SCR-204), markup rules (SCR-205),
 * price contracts (SCR-215/216). Prices are net decimal strings; percentages are percent points.
 */
import type { OfferPriceSource, PriceTierValue, SellerOffer } from './seller-types';

export type PriceMode = 'manual' | 'rule';

/** DLG-202 reasons (note 35 §3: CLEARANCE / EXPIRING_BATCH / STRATEGIC). */
export type MarginOverrideReason = 'CLEARANCE' | 'EXPIRING_BATCH' | 'STRATEGIC';

export interface OfferMarginOverride {
  reason: MarginOverrideReason;
  validUntil: string;
  comment: string;
  approvedBy: string;
  approvedAt: string;
  /** Price the exception was approved for. */
  netPrice: string;
}

export interface PriceHistoryEntry {
  at: string;
  netPrice: string;
  source: OfferPriceSource;
  by: string;
  /** i18n event key under `supplier.sales.offer.history.events`. */
  event: 'created' | 'manual' | 'rule' | 'tiers' | 'override';
}

export interface OfferWarehouseStock {
  code: string;
  name: string;
  available: number;
  reserved: number;
}

export interface OfferPackaging {
  unitsPerCarton: number;
  cartonsPerPallet: number;
  grossWeightKg: string;
  dimensionsMm: string;
}

/** Active price list / contract price of an offer (SCR-203 "Aktywne cenniki i umowy"). */
export interface ChannelPrice {
  kind: 'priceList' | 'contract';
  id: string;
  name: string;
  netPrice: string;
  minQty: number | null;
  buyersCount: number | null;
  validTo: string | null;
}

export interface OfferDetail {
  offer: SellerOffer;
  mode: PriceMode;
  override: OfferMarginOverride | null;
  history: PriceHistoryEntry[];
  stock: OfferWarehouseStock[];
  leadTimeDays: number;
  packaging: OfferPackaging;
  channels: ChannelPrice[];
  /** Markup rule that applies to the offer (price mode "Reguła narzutu"). */
  rule: MarkupRule | null;
  /** Lowest active channel price (contract / price list), drives "Marża na umowie". */
  lowestChannel: ChannelPrice | null;
  /**
   * Vault 33 §3: packaging belongs to the master product. `false` = only the catalogue moderator may change it
   * (403 PACKAGING_MASTER_LOCKED); absent (fixtures) = editable.
   */
  packagingEditable?: boolean;
}

export type PriceListStatus = 'ACTIVE' | 'DRAFT' | 'EXPIRED';

export interface PriceListItem {
  offerId: string;
  netPrice: string;
}

export interface PriceList {
  id: string;
  name: string;
  /** Buyer company names; empty = all buyers. */
  buyers: string[];
  validFrom: string;
  validTo: string | null;
  draft: boolean;
  items: PriceListItem[];
}

export type MarkupScope = 'category' | 'product' | 'all';
export type MarkupRounding = '0.01' | '0.05' | '0.10' | '1.00';

export interface MarkupRule {
  id: string;
  scope: MarkupScope;
  /** Category prefix ("Chemia") or offer id; null for "Wszystko". */
  target: string | null;
  markupPct: number;
  minMarginPct: number;
  rounding: MarkupRounding;
  /** Example batch cost shown in the "Przykład" column. */
  exampleCost: string;
}

export type ContractStatus = 'ACTIVE' | 'SCHEDULED' | 'ENDED';

export interface ContractLine {
  offerId: string;
  netPrice: string;
  minQty: number;
}

export interface ContractHistoryEntry {
  at: string;
  by: string;
  event: 'created' | 'lineAdded' | 'updated' | 'ended';
  /** Product name for line events. */
  subject?: string;
}

export interface PriceContract {
  id: string;
  /** `UM/2026/04` */
  number: string;
  buyer: string;
  lines: ContractLine[];
  validFrom: string;
  validTo: string;
  ended: boolean;
  history: ContractHistoryEntry[];
}

export interface SaveOfferPriceInput {
  offerId: string;
  mode: PriceMode;
  netPrice: string;
}

export interface SaveTiersInput {
  offerId: string;
  tiers: PriceTierValue[];
}

export interface OverrideMarginInput {
  offerId: string;
  netPrice: string;
  reason: MarginOverrideReason;
  validUntil: string;
  comment: string;
}

export interface SavePackagingInput {
  offerId: string;
  moq: number;
  multiple: number;
  packaging: OfferPackaging;
  /** Master product of the offer: a changed packaging is written there (`PUT /catalog/products/{id}/packaging`). */
  masterProductId?: string;
  /** Whether the packaging differs from the loaded one; unchanged → only MOQ / multiple are sent. */
  packagingChanged?: boolean;
}

export interface SaveContractInput {
  id?: string;
  buyer: string;
  offerId: string;
  netPrice: string;
  minQty: number;
  validFrom: string;
  validTo: string;
}

/** 422 MARGIN_BELOW_MIN on a price list line (DLG-204 / DLG-210). */
export interface MarginViolation {
  offerId: string;
  productName: string;
  marginPct: number;
  /** Lowest price that reaches the minimum margin. */
  minPrice: string;
}
