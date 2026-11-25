import { AlarmClock, Boxes, Check, Lock, Package } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { Batch } from '@/api/warehouse/batches';
import { StatusChip, type StatusChipSize } from '@/components/status/StatusChip';
import { useAccessSubject } from '@/lib/access';

export const BATCHES_PATH = '/supplier/inventory/batches';
export const batchHref = (batchNo: string) => `${BATCHES_PATH}/${encodeURIComponent(batchNo)}`;
export const documentHref = (number: string) =>
  `/supplier/inventory/documents/${encodeURIComponent(number)}`;
/** SCR-214 Zamówienie sprzedaży — route of the Sprzedaż workspace (82). */
export const orderHref = (orderNo: string) => `/supplier/orders/${encodeURIComponent(orderNo)}`;

export const EXPIRY_WARNING_DAYS = 30;

/** Days until the batch expires (negative = past); `null` when the batch has no expiry date. */
export function daysToExpiry(batch: Pick<Batch, 'expiresAt'>, now = new Date()): number | null {
  if (!batch.expiresAt) return null;
  return Math.ceil(
    (new Date(`${batch.expiresAt}T23:59:59`).getTime() - now.getTime()) / 86_400_000
  );
}

/** List status of SCR-303: the machine status plus the derived „Kończy się termin”. */
export type BatchListStatus = 'ACTIVE' | 'EXPIRING' | 'BLOCKED' | 'CONSUMED';

export function batchListStatus(batch: Batch, now = new Date()): BatchListStatus {
  if (batch.status !== 'ACTIVE') return batch.status;
  const days = daysToExpiry(batch, now);
  return days !== null && days <= EXPIRY_WARNING_DAYS ? 'EXPIRING' : 'ACTIVE';
}

/** Batch status chip. `detail` = SCR-304 header wording („Dostępna” with the batch icon). */
export function BatchStatusChip({
  batch,
  size = 'sm',
  detail = false,
}: {
  batch: Batch;
  size?: StatusChipSize;
  detail?: boolean;
}) {
  const { t } = useTranslation();
  const status = batchListStatus(batch);
  const label = t(
    `warehouse.batches.status.${detail && status === 'ACTIVE' ? 'AVAILABLE' : status}`
  );
  if (status === 'BLOCKED')
    return <StatusChip tone='danger' icon={Lock} label={label} size={size} />;
  if (status === 'CONSUMED')
    return <StatusChip tone='neutral' icon={Package} label={label} size={size} />;
  if (status === 'EXPIRING') {
    return <StatusChip tone='warning' icon={AlarmClock} label={label} size={size} />;
  }
  return <StatusChip tone='success' icon={detail ? Boxes : Check} label={label} size={size} />;
}

/** DLG-303 / DLG-304 are WSV / OWN only (82). */
export function useCanSuperviseBatches(): boolean {
  const { roles } = useAccessSubject();
  return roles.includes('WSV') || roles.includes('OWN');
}
