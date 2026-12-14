import { useTranslation } from 'react-i18next';

import type { DriverStop } from '@/api/driver';
import { formatNumber } from '@/lib/format';

/** Formatting shared by the driver screens (durations, weights, pallets, stop titles). */
export function useDriverFormat() {
  const { t } = useTranslation();
  const duration = (minutes: number) =>
    t('driver.common.duration', { h: Math.floor(minutes / 60), m: minutes % 60 });
  const km = (value: number) => t('driver.common.km', { km: formatNumber(value) });
  const weight = (kg: number) => `${formatNumber(kg)} kg`;
  const pallets = (count: number) => t('ops.stop.pallets', { count });
  const stopTitle = (stop: DriverStop) =>
    stop.type === 'pickup'
      ? t('driver.stop.pickupTitle', { site: stop.site ?? stop.name })
      : t('driver.stop.deliveryTitle', { name: stop.name });
  /** StopCard name: pickup cards add "Odbiór · " themselves, Figma shows `ChemPol S.A. · SZC1`. */
  const stopName = (stop: DriverStop) => (stop.site ? `${stop.name} · ${stop.site}` : stop.name);
  /** Odometer in the Figma grouping (`184 312`). */
  const odometer = (value: number) => formatNumber(value);
  return { duration, km, weight, pallets, stopTitle, stopName, odometer };
}
