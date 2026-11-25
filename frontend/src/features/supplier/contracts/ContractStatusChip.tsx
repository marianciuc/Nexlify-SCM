import { useTranslation } from 'react-i18next';

import type { ContractStatus } from '@/api/catalog/seller-pricing-types';
import { StatusChip } from '@/components/status/StatusChip';
import { formatDayMonth } from '@/lib/format';

/** Contract status (SCR-215/216): Aktywna · Od 01.12 (scheduled, with the start date) · Zakończona. */
export function ContractStatusChip({ status, from, size }: { status: ContractStatus; from: string; size?: 'sm' | 'md' }) {
  const { t } = useTranslation();
  const label = status === 'SCHEDULED' ? t('status.contract.SCHEDULED', { date: formatDayMonth(from) }) : undefined;
  return <StatusChip machine='contract' status={status} label={label} size={size} />;
}
