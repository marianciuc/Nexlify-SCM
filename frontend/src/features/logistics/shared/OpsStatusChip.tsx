import { Check, Clock, WifiOff } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { FleetVehicleStatus } from '@/api/logistics';
import { StatusChip } from '@/components/status/StatusChip';
import { formatDayMonth } from '@/lib/format';

/**
 * Logistics chips that need more than a status code (tone + icon + label stay in `status-meta`):
 * vehicle in service until a date, and the SCR-407 live state derived from delay / GPS signal.
 */
export function VehicleStatusChip({
  status,
  serviceUntil,
  size,
}: {
  status: FleetVehicleStatus;
  serviceUntil?: string | null;
  size?: 'sm' | 'md';
}) {
  const { t } = useTranslation();
  const label =
    status === 'SERVICE' && serviceUntil
      ? t('status.vehicle.serviceUntil', { date: formatDayMonth(`${serviceUntil}T12:00:00`) })
      : undefined;
  return <StatusChip machine='vehicle' status={status} label={label} size={size} />;
}

/** SCR-407 vehicle list: on time / late / no GPS. */
export function LiveStatusChip({ delayMin, signalLost }: { delayMin: number; signalLost: boolean }) {
  const { t } = useTranslation();
  if (signalLost)
    return <StatusChip tone='danger' icon={WifiOff} label={t('logistics.opsStatus.live.noGps')} />;
  if (delayMin > 0)
    return (
      <StatusChip tone='warning' icon={Clock} label={t('logistics.opsStatus.live.late', { min: delayMin })} />
    );
  return <StatusChip tone='success' icon={Check} label={t('logistics.opsStatus.live.onTime')} />;
}
