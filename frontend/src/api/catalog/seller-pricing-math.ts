import type { ContractStatus, MarkupRule, MarkupRounding, PriceContract, PriceList, PriceListStatus } from './seller-pricing-types';
import type { SellerOffer } from './seller-types';

/** Margin protection thresholds (note 35 §3): below 5 % blocks saving, 5–10 % warns. */
export const MIN_MARGIN_PCT = 5;
export const WARN_MARGIN_PCT = 10;

const num = (value: string | number) => Number(String(value).replace(/\s/g, '').replace(',', '.'));

/** Gross margin g = (P − C) / P in percent points, one decimal (`15.1`). */
export function marginPct(price: string | number, cost: string | number): number {
  const p = num(price);
  const c = num(cost);
  if (!Number.isFinite(p) || p <= 0 || !Number.isFinite(c)) return 0;
  return Math.round(((p - c) / p) * 1000) / 10;
}

/** Lowest net price that keeps `minPct` margin, rounded up to the grosz (DLG-204 "Podnieś cenę do 2,07 zł"). */
export function minPriceFor(cost: string | number, minPct = MIN_MARGIN_PCT): string {
  const raw = num(cost) / (1 - minPct / 100);
  return (Math.ceil(Math.round(raw * 10_000) / 100) / 100).toFixed(2);
}

/** Price from a markup rule: cost × (1 + k), rounded to the nearest step (note 35 §3, "koszt 14,80 → cena 18,50"). */
export function applyMarkup(cost: string | number, markupPct: number, rounding: MarkupRounding): string {
  const step = Number(rounding);
  const raw = num(cost) * (1 + markupPct / 100);
  return (Math.round(Math.round(raw * 10_000) / 10_000 / step) * step).toFixed(2);
}

/** The rule that applies to an offer: product rule > category rule > default ("Wszystko"). */
export function ruleFor(offer: Pick<SellerOffer, 'id' | 'category'>, rules: ReadonlyArray<MarkupRule>): MarkupRule | null {
  return (
    rules.find((r) => r.scope === 'product' && r.target === offer.id) ??
    rules.find((r) => r.scope === 'category' && r.target && offer.category.startsWith(r.target)) ??
    rules.find((r) => r.scope === 'all') ??
    null
  );
}

const day = (iso: string) => iso.slice(0, 10);
const today = () => new Date().toISOString().slice(0, 10);

export function contractStatus(contract: Pick<PriceContract, 'validFrom' | 'validTo' | 'ended'>, now = today()): ContractStatus {
  if (contract.ended || day(contract.validTo) < now) return 'ENDED';
  if (day(contract.validFrom) > now) return 'SCHEDULED';
  return 'ACTIVE';
}

export function priceListStatus(list: Pick<PriceList, 'validFrom' | 'validTo' | 'draft'>, now = today()): PriceListStatus {
  if (list.draft) return 'DRAFT';
  if (list.validTo && day(list.validTo) < now) return 'EXPIRED';
  return 'ACTIVE';
}
