import type { OrderDelivery } from '@/api/orders/purchase-types';

type Translate = (key: string, options?: Record<string, unknown>) => string;

/** True when the seller's own fleet carries the order ("Dostawa własna", WS-6 §5.13). */
export function isSellerDelivery(delivery: OrderDelivery | null | undefined): boolean {
  return delivery?.mode === 'SELLER';
}

/** Delivery line of the cart and of the order cards: "Transport sprzedawcy (Mega-Trade)" or "Transport Nexlify". */
export function deliveryCarrierLabel(t: Translate, delivery: OrderDelivery | null | undefined): string {
  if (!isSellerDelivery(delivery)) return t('common.deliveryCarrier.platform');
  return delivery?.carrierName
    ? t('common.deliveryCarrier.seller', { name: delivery.carrierName })
    : t('common.deliveryCarrier.sellerAnonymous');
}

/** "TW-0015 · Jan Kowalski": the trip and its driver; the separator is dropped while either part is empty. */
export function tripDriverLabel(trip: string | null | undefined, driver: string | null | undefined): string {
  return [trip, driver].filter(part => part && part.trim()).join(' · ');
}
