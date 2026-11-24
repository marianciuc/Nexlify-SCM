import type { MasterProduct, OfferTier, ProductOffer } from './offers-types';

/** Money in grosze (integers) so totals never drift (12 400,00 + 144,00 = 12 544,00 exactly). */
export const toGrosze = (value: string | number): number => Math.round(Number(value) * 100);
export const fromGrosze = (grosze: number): string => (grosze / 100).toFixed(2);

/** Tier that applies to a quantity (highest `minQty` ≤ qty; base tier below the first threshold). */
export function tierFor(tiers: ReadonlyArray<OfferTier>, quantity: number): OfferTier {
  let match = tiers[0]!;
  for (const tier of tiers) if (quantity >= tier.minQty) match = tier;
  return match;
}

export const unitPriceFor = (offer: Pick<ProductOffer, 'tiers'>, quantity: number): string => tierFor(offer.tiers, quantity).unitPrice;

/** Lowest unit price the offer can reach (the "od X zł" price). */
export const lowestOfferPrice = (offer: Pick<ProductOffer, 'tiers'>): string => offer.tiers[offer.tiers.length - 1]!.unitPrice;

export const activeOffers = (product: MasterProduct): ProductOffer[] => product.offers.filter((o) => o.status === 'ACTIVE');

/** Best (cheapest reachable) active offer — the "Najlepsza oferta" and the tile's "Dodaj do koszyka". */
export function bestOffer(product: MasterProduct): ProductOffer | undefined {
  return activeOffers(product).reduce<ProductOffer | undefined>(
    (best, o) => (!best || toGrosze(lowestOfferPrice(o)) < toGrosze(lowestOfferPrice(best)) ? o : best),
    undefined
  );
}

/** Quantity rule (OFFER_QTY_RULE): at least MOQ and on the grid `moq + k × step`. */
export function quantityAllowed(offer: Pick<ProductOffer, 'moq' | 'step'>, quantity: number): boolean {
  return Number.isInteger(quantity) && quantity >= offer.moq && (quantity - offer.moq) % offer.step === 0;
}

/** Nearest allowed quantity (DLG-101.02 "Ustaw najbliższą dozwoloną ilość"). */
export function nearestAllowedQuantity(offer: Pick<ProductOffer, 'moq' | 'step'>, quantity: number): number {
  if (!Number.isFinite(quantity) || quantity <= offer.moq) return offer.moq;
  const k = Math.round((quantity - offer.moq) / offer.step);
  return offer.moq + k * offer.step;
}

export const lineNet = (unitPrice: string, quantity: number): string => fromGrosze(toGrosze(unitPrice) * quantity);
export const vat23 = (net: string): string => fromGrosze(Math.round((toGrosze(net) * 23) / 100));
export const gross23 = (net: string): string => fromGrosze(toGrosze(net) + toGrosze(vat23(net)));
export const sumMoney = (values: ReadonlyArray<string>): string => fromGrosze(values.reduce((s, v) => s + toGrosze(v), 0));
