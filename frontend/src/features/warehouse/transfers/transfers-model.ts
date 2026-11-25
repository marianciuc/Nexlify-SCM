import type { TFunction } from 'i18next';

import type { WarehouseTransfer, WarehouseTransferStatus } from '@/api/warehouse/transfers';
import type { TimelineStep, TimelineStepState } from '@/components/domain/orders/OrderTimeline';
import { formatDateTime } from '@/lib/format';

export const transferPath = (id: string) => `/supplier/inventory/transfers/${encodeURIComponent(id)}`;
export const documentPath = (number: string) => `/supplier/inventory/documents/${encodeURIComponent(number)}`;

/** `MM/SZC1/2026/11/0019` → `MM−/SZC1/0019` (Figma „Dokumenty” row). */
export function shortMm(number: string, sign: '−' | '+'): string {
  const parts = number.split('/');
  return `MM${sign}/${parts[1]}/${parts[parts.length - 1]}`;
}

/** Index of the step in progress per status; 5 = everything done. */
const CURRENT: Record<WarehouseTransferStatus, number> = {
  PROPOSED: 0,
  PLANNED: 1,
  SCHEDULED: 2,
  IN_TRANSIT: 3,
  RECEIVED: 5,
  RECEIVED_WITH_DISCREPANCY: 5,
  DISMISSED: 0,
  FAILED: 3,
  CANCELLED: 0,
};

const STOPPED: WarehouseTransferStatus[] = ['DISMISSED', 'FAILED', 'CANCELLED'];

/** „Przebieg” (SCR-314): accepted → inserted into a trip → MM− issued → in transit → MM+ receipt. */
export function transferTimeline(transfer: WarehouseTransfer, t: TFunction): TimelineStep[] {
  const stopped = STOPPED.includes(transfer.status);
  // A stopped transfer fails at the first step that never happened.
  const reached = [transfer.createdAt, transfer.scheduledAt, transfer.issuedAt, transfer.departedAt, transfer.receivedAt];
  const current = stopped ? Math.max(reached.findIndex(v => !v), 0) : CURRENT[transfer.status];
  const join = (...parts: Array<string | undefined | null>) => parts.filter(Boolean).join(' · ');
  const trip = transfer.tripNo
    ? transfer.runNo
      ? t('warehouse.transfers.timeline.tripRun', { trip: transfer.tripNo, run: transfer.runNo })
      : transfer.tripNo
    : undefined;
  const metas = [
    join(formatDateTime(transfer.createdAt), transfer.createdBy),
    transfer.scheduledAt ? join(formatDateTime(transfer.scheduledAt), trip) : t('warehouse.transfers.timeline.awaitingTrip'),
    transfer.issuedAt ? join(formatDateTime(transfer.issuedAt), transfer.from) : undefined,
    transfer.departedAt ? join(formatDateTime(transfer.departedAt), transfer.vehicle?.plate) : undefined,
    transfer.receivedAt
      ? join(formatDateTime(transfer.receivedAt), transfer.to)
      : transfer.eta
        ? join(transfer.to, t('warehouse.transfers.timeline.plan', { date: formatDateTime(transfer.eta) }))
        : transfer.to,
  ];
  const keys = ['accepted', 'scheduled', 'issued', 'inTransit', 'received'] as const;
  return keys.map((key, i) => {
    let state: TimelineStepState = i < current ? 'Done' : i === current ? 'Current' : 'Future';
    if (stopped && i === current) state = 'Failed';
    let label = t(`warehouse.transfers.timeline.${key}`);
    if (key === 'accepted' && transfer.status === 'PROPOSED') label = t('warehouse.transfers.timeline.proposed');
    if (key === 'received' && transfer.status === 'RECEIVED_WITH_DISCREPANCY') {
      label = t('warehouse.transfers.timeline.receivedDiscrepancy');
    }
    if (stopped && i === current) label = t(`warehouse.transfers.timeline.stopped.${transfer.status}`);
    return { key, label, state, meta: metas[i] };
  });
}
