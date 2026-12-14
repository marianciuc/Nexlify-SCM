import type { TFunction } from 'i18next';

import type { CourierProvider, CourierView } from '@/api/logistics/courier';

/** "Przewoźnik testowy" (the Fake carrier) / "InPost ShipX". */
export function providerLabel(t: TFunction, provider: CourierProvider | string): string {
  return t(`courier.provider.${provider}`, { defaultValue: String(provider) });
}

/** Where the parcel goes: the locker code or the address. */
export const destinationOf = (p: Pick<CourierView, 'lockerCode' | 'address'>) => p.lockerCode ?? p.address ?? '';
