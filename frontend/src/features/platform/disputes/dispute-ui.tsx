
import { isDisputeOpen, isDisputeOverdue } from '@/api/disputes/queries';
import type { Dispute } from '@/api/disputes/types';
import { StatusChip, type StatusChipSize } from '@/components/status/StatusChip';

type ChipKey = 'OPEN' | 'UNDER_REVIEW' | 'OVERDUE' | 'RESOLVED';

export function disputeChipKey(d: Pick<Dispute, 'status' | 'slaDueAt'>, withOverdue = true): ChipKey {
  if (!isDisputeOpen(d)) return 'RESOLVED';
  if (withOverdue && isDisputeOverdue(d)) return 'OVERDUE';
  return d.status === 'OPEN' ? 'OPEN' : 'UNDER_REVIEW';
}

/**
 * SCR-723 status column (Figma: W analizie / SLA przekroczone / Otwarty / Rozstrzygnięty). The page-header chip of
 * SCR-724 passes `withOverdue={false}` — the SLA is shown in its own card there.
 */
export function DisputeStatusChip({ dispute, size = 'sm', withOverdue = true }: { dispute: Pick<Dispute, 'status' | 'slaDueAt'>; size?: StatusChipSize; withOverdue?: boolean }) {
  return <StatusChip machine='disputeQueue' status={disputeChipKey(dispute, withOverdue)} size={size} />;
}
