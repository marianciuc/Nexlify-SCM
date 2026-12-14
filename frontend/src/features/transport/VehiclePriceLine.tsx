import { Info } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { useCarrierScope } from '@/api/logistics';
import { EMPTY_VALUE, formatMoney } from '@/lib/format';

/** "2 pojazdy × 39 zł = 78 zł/mies." for a number of vehicles and a per-vehicle price (money as a decimal string). */
export function vehiclePriceText(
  t: (key: string, options?: Record<string, unknown>) => string,
  vehicles: number | null | undefined,
  pricePerVehicle: string | number | null | undefined,
  /** The server's monthly total; absent = vehicles x price. */
  monthly?: number | null
): string {
  const price = pricePerVehicle === null || pricePerVehicle === undefined ? NaN : Number(pricePerVehicle);
  if (vehicles === null || vehicles === undefined || Number.isNaN(price)) return EMPTY_VALUE;
  return t('transport.price.line', {
    vehicles: t('transport.price.vehicles', { count: vehicles }),
    price: formatMoney(price, { trimZeros: true }),
    total: formatMoney(monthly ?? vehicles * price, { trimZeros: true }),
  });
}

/** Under the fleet title of a partner: what the Transport module costs for the vehicles in the fleet (display only, WS-8 bills it). */
export function VehiclePriceLine() {
  const { t } = useTranslation();
  const scope = useCarrierScope();
  if (!scope.data || scope.data.kind !== 'PARTNER') return null;
  return (
    <p data-testid='vehicle-price-line' className='type-caption flex items-center gap-1.5 text-muted-foreground'>
      <Info aria-hidden className='size-3.5 shrink-0' />
      <span>{vehiclePriceText(t, scope.data.activeVehicles, scope.data.pricePerVehicle)}</span>
      <span aria-hidden>·</span>
      <span>{t('transport.price.note')}</span>
    </p>
  );
}
VehiclePriceLine.displayName = 'VehiclePriceLine';
