import { formatDeliveryWindow, intlLocale, TIME_ZONE } from '@/lib/format';

export type FulfillmentTab = 'toPick' | 'picking' | 'ready';
export const FULFILLMENT_TABS: FulfillmentTab[] = ['toPick', 'picking', 'ready'];

/** `czw. 20.11, 12:00–16:00` */
export function deliveryLabel(start: string, end: string): string {
  const day = new Intl.DateTimeFormat(intlLocale(), {
    timeZone: TIME_ZONE,
    weekday: 'short',
  }).format(new Date(start));
  return `${day} ${formatDeliveryWindow(start, end)}`;
}
