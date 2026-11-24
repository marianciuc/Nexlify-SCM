import type { DriverStop } from '@/api/driver';
import type { HuScanItem } from '@/components/domain/warehouse';

/** Rows of the HU list: scanned, foreign codes (error), still to scan (Figma SCR-502 order). */
export function huItems(
  stop: DriverStop,
  weight: (kg: number) => string,
  t: (k: string, o?: Record<string, unknown>) => string
): HuScanItem[] {
  const detail = (u: DriverStop['units'][number]) =>
    t('driver.stop.unitDetail', { label: u.label, weight: weight(u.weightKg) });
  return [
    ...stop.units
      .filter(u => u.scanned)
      .map(u => ({ sscc: u.sscc, status: 'scanned' as const, detail: detail(u) })),
    ...stop.foreignScans.map(sscc => ({ sscc, status: 'error' as const })),
    ...stop.units
      .filter(u => !u.scanned)
      .map(u => ({ sscc: u.sscc, status: 'pending' as const, detail: detail(u) })),
  ];
}
