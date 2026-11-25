import { useNavigate } from '@tanstack/react-router';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useBuyerDisputesQuery } from '@/api/orders/buyer-docs-queries';
import type { BuyerDispute } from '@/api/orders/buyer-docs-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { StatusChip } from '@/components/status/StatusChip';
import { EMPTY_VALUE, formatDate, formatMoney, formatQuantity } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

/**
 * SCR-122 Spory (Figma 121:67044; E1 132:11152). Rows come from the shared dispute store (api/disputes), so a
 * DLG-106 claim from SCR-108 and a moderator decision (SCR-724) show up here. 84: .01 row → SCR-123.
 */
export function DisputesListScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useBuyerDisputesQuery();
  const open = (d: BuyerDispute) => navigate({ to: '/buyer/claims/$disputeId', params: { disputeId: d.id } });

  const columns = React.useMemo<DataTableColumn<BuyerDispute>[]>(
    () => [
      { id: 'number', header: t('buyer.disputes.table.dispute'), meta: { label: t('buyer.disputes.table.dispute'), type: 'mono', mobile: 'title', width: '170px' }, cell: ({ row }) => row.original.number },
      {
        id: 'order',
        header: t('buyer.disputes.table.order'),
        meta: { label: t('buyer.disputes.table.order'), mobile: 'subtitle', width: '220px' },
        cell: ({ row }) => <span className='block truncate'>{`${row.original.orderNumber} · ${row.original.sellerName}`}</span>,
      },
      {
        id: 'reason',
        header: t('buyer.disputes.table.reason'),
        meta: { label: t('buyer.disputes.table.reason') },
        cell: ({ row }) => (
          <span className='flex min-w-0 flex-col'>
            <span className='block truncate'>{`${t(`buyer.disputeDialog.reasons.${row.original.reason}`)} · ${formatQuantity(row.original.quantity, row.original.unit)}`}</span>
            <span className='type-caption truncate text-muted-foreground'>{row.original.productName}</span>
          </span>
        ),
      },
      {
        id: 'status',
        header: t('buyer.disputes.table.status'),
        meta: { label: t('buyer.disputes.table.status'), type: 'status', width: '170px', mobile: 'trailing' },
        cell: ({ row }) => <StatusChip machine='dispute' status={row.original.status} />,
      },
      {
        id: 'resolution',
        header: t('buyer.disputes.table.resolution'),
        meta: { label: t('buyer.disputes.table.resolution'), type: 'number', width: '130px' },
        cell: ({ row }) => (row.original.resolutionGross ? formatMoney(row.original.resolutionGross) : EMPTY_VALUE),
      },
      {
        id: 'updated',
        header: t('buyer.disputes.table.updated'),
        meta: { label: t('buyer.disputes.table.updated'), width: '120px', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) => formatDate(row.original.updatedAt),
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => (
          <ActionsCell
            actions={[
              { label: t('buyer.disputes.actions.open'), onSelect: () => void open(row.original) },
              ...(row.original.hasOrder
                ? [{ label: t('buyer.disputes.actions.order'), onSelect: () => void navigate({ to: '/buyer/orders/$orderId', params: { orderId: row.original.orderId } }) }]
                : []),
            ]}
          />
        ),
      },
    ],
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [t]
  );

  return (
    <ListPage
      header={{ title: t('buyer.disputes.title'), subtitle: t('buyer.disputes.subtitle') }}
      table={{
        label: t('buyer.disputes.table.label'),
        columns,
        data: query.data ?? [],
        getRowId: (d) => d.id,
        loading: query.isLoading,
        error: query.isError ? { onRetry: () => void query.refetch() } : null,
        onRowClick: (d) => void open(d),
        empty: <EmptyState size='page' title={t('buyer.disputes.empty')} description={t('buyer.disputes.emptyText')} />,
      }}
    />
  );
}
