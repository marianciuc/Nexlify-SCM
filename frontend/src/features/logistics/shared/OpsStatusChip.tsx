import {
  Check,
  CircleCheck,
  CircleDashed,
  Clock,
  Lock,
  type LucideIcon,
  Mail,
  PenLine,
  TriangleAlert,
  Truck,
  WifiOff,
  Wrench,
  FileText,
} from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type {
  DeliveryRisk,
  FleetDriverStatus,
  FleetVehicleStatus,
  PoolTransferStatus,
  TransportDocumentStatus,
} from '@/api/logistics';
import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { formatDate } from '@/lib/format';

/**
 * Logistics statuses with no machine in vault 81 §3 (Figma SCR-404/407/408/411/414/416 chips): tone + icon here,
 * Polish labels in `logistics.opsStatus.*`. Machines that exist in 81 (shipment, dockSlot, trip) use
 * `status-meta` directly.
 */
type Def = readonly [StatusTone, LucideIcon];

const RISK: Record<DeliveryRisk, Def> = {
  LOW: ['success', Check],
  MEDIUM: ['warning', TriangleAlert],
  HIGH: ['danger', TriangleAlert],
};
const VEHICLE: Record<FleetVehicleStatus, Def> = {
  AVAILABLE: ['success', Check],
  ON_ROUTE: ['progress', Truck],
  SERVICE: ['warning', Wrench],
};
const DRIVER: Record<FleetDriverStatus, Def> = {
  ACTIVE: ['success', Check],
  ON_ROUTE: ['progress', Truck],
  INVITED: ['info', Mail],
};
const DOCUMENT: Record<TransportDocumentStatus, Def> = {
  ISSUED: ['info', FileText],
  SIGNED: ['success', PenLine],
  DONE: ['success', CircleCheck],
  APPROVED: ['success', Lock],
  DELIVERED: ['success', CircleCheck],
};
const TRANSFER: Record<PoolTransferStatus, Def> = {
  INSERTED: ['success', Check],
  IN_POOL: ['info', CircleDashed],
  NOT_INSERTABLE: ['danger', TriangleAlert],
};

export function RiskChip({ risk }: { risk: DeliveryRisk }) {
  const { t } = useTranslation();
  const [tone, icon] = RISK[risk];
  return <StatusChip tone={tone} icon={icon} label={t(`logistics.opsStatus.risk.${risk}`)} />;
}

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
  const [tone, icon] = VEHICLE[status];
  const label =
    status === 'SERVICE' && serviceUntil
      ? t('logistics.opsStatus.vehicle.serviceUntil', {
          date: formatDate(`${serviceUntil}T12:00:00`).slice(0, 5),
        })
      : t(`logistics.opsStatus.vehicle.${status}`);
  return <StatusChip tone={tone} icon={icon} label={label} size={size} />;
}

export function DriverStatusChip({ status }: { status: FleetDriverStatus }) {
  const { t } = useTranslation();
  const [tone, icon] = DRIVER[status];
  return <StatusChip tone={tone} icon={icon} label={t(`logistics.opsStatus.driver.${status}`)} />;
}

export function DocumentStatusChip({ status }: { status: TransportDocumentStatus }) {
  const { t } = useTranslation();
  const [tone, icon] = DOCUMENT[status];
  return <StatusChip tone={tone} icon={icon} label={t(`logistics.opsStatus.document.${status}`)} />;
}

export function TransferStatusChip({ status }: { status: PoolTransferStatus }) {
  const { t } = useTranslation();
  const [tone, icon] = TRANSFER[status];
  return <StatusChip tone={tone} icon={icon} label={t(`logistics.opsStatus.transfer.${status}`)} />;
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
