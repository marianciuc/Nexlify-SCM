import { useTranslation } from 'react-i18next';

import type { PurchasePaymentStatus } from '@/api/billing/settlements-types';
import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';

const TONE: Record<PurchasePaymentStatus, StatusTone> = {
  NOT_APPLICABLE: 'muted',
  UNPAID: 'warning',
  PARTIALLY_PAID: 'info',
  PAID: 'success',
  TO_REFUND: 'warning',
};

/** "Nieopłacona", "Częściowo opłacona", "Opłacona", "Do zwrotu": the payment status the server sent. */
export function PaymentStatusChip({ status, overdue }: { status: PurchasePaymentStatus; overdue?: boolean }) {
  const { t } = useTranslation();
  return <StatusChip tone={overdue && (status === 'UNPAID' || status === 'PARTIALLY_PAID') ? 'danger' : TONE[status]} label={t(`settlement.paymentStatus.${status}`)} />;
}
