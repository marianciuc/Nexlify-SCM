import { useTranslation } from 'react-i18next';

import type { CourierStatus } from '@/api/logistics/courier';
import { StatusChip, type StatusChipSize } from '@/components/status/StatusChip';

/** Status of a courier parcel (`status.courier.*`): "Doręczona", "W drodze", … */
export function CourierStatusChip({ status, size = 'sm' }: { status: CourierStatus; size?: StatusChipSize }) {
  const { t } = useTranslation();
  return <StatusChip machine='courier' status={status} size={size} label={t(`status.courier.${status}`)} />;
}
