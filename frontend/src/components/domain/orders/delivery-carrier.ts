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
