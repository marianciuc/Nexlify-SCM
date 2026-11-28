import type { Batch } from '@/api/warehouse/batches';
import { StatusChip, type StatusChipSize } from '@/components/status/StatusChip';
import { useAccessSubject } from '@/lib/access';

export const BATCHES_PATH = '/supplier/inventory/batches';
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
export type BatchListStatus = 'ACTIVE' | 'EXPIRING' | 'BLOCKED' | 'CONSUMED' | 'RECALLED';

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
  const status = batchListStatus(batch);
  return (
    <StatusChip
      machine='batch'
      status={detail && status === 'ACTIVE' ? 'AVAILABLE' : status}
      size={size}
    />
  );
}

/** DLG-303 / DLG-304 are WSV / OWN only (82). */
export function useCanSuperviseBatches(): boolean {
  const { roles } = useAccessSubject();
  return roles.includes('WSV') || roles.includes('OWN');
}
