import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ArrowLeftRight, Eye, Plus, SlidersHorizontal } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { useWarehouseTransfersQuery, type WarehouseTransfer } from '@/api/warehouse/transfers';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { PageHeader } from '@/components/layout/PageHeader';
import { Money } from '@/components/money/Money';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { formatQuantity } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';
import { StateFrame } from '@/patterns/StateFrame';

import { staticColumns } from '../shared/columns';

import { NewTransferDialog } from './NewTransferDialog';
import { transferPath } from './transfers-model';

const col = createColumnHelper<WarehouseTransfer>();

/** SCR-313 Przesunięcia (84 SCR-313.01 → DLG-310, .02 row → SCR-314, .03 → SCR-315). */
export function TransfersListScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useWarehouseTransfersQuery();
  const dialog = useUrlDialog('DLG-310');
  const open = (transfer: WarehouseTransfer) => void navigate({ to: transferPath(transfer.id) });

  const columns: DataTableColumn<WarehouseTransfer>[] = staticColumns([
    col.accessor('number', {
      header: t('warehouse.transfers.columns.number'),
      meta: { type: 'mono', label: t('warehouse.transfers.columns.number'), width: '160px', mobile: 'title' },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.display({
      id: 'route',
      header: t('warehouse.transfers.columns.route'),
      meta: { label: t('warehouse.transfers.columns.route'), width: '110px', mobile: 'subtitle' },
      cell: ({ row }) => <TextCell>{`${row.original.from} → ${row.original.to}`}</TextCell>,
    }),
    col.accessor('productName', {
      header: t('warehouse.transfers.columns.product'),
      meta: { label: t('warehouse.transfers.columns.product') },
      cell: info => (
        <TextCell title={info.getValue()} className='max-w-70'>
          {info.getValue()}
        </TextCell>
      ),
    }),
    col.accessor('quantity', {
      header: t('warehouse.transfers.columns.quantity'),
      meta: { type: 'number', label: t('warehouse.transfers.columns.quantity'), width: '90px' },
      cell: info => <NumberCell>{formatQuantity(info.getValue())}</NumberCell>,
    }),
    col.display({
      id: 'trip',
      header: t('warehouse.transfers.columns.trip'),
      meta: { label: t('warehouse.transfers.columns.trip') },
      cell: ({ row }) => {
        const { tripNo, tripNote } = row.original;
        const text = tripNo ? (tripNote ? `${tripNo} (${tripNote})` : tripNo) : '—';
        return (
          <TextCell title={text} className='max-w-48'>
            {text}
          </TextCell>
        );
      },
    }),
    col.accessor('price', {
      header: t('warehouse.transfers.columns.price'),
      meta: { type: 'number', label: t('warehouse.transfers.columns.price'), width: '110px' },
      cell: info => <Money amount={info.getValue()} showBasis={false} size='inherit' align='end' />,
    }),
    col.accessor('status', {
      header: t('warehouse.transfers.columns.status'),
      meta: { type: 'status', label: t('warehouse.transfers.columns.status'), width: '140px', mobile: 'trailing' },
      cell: info => (
        <StatusCell>
          <StatusChip machine='transfer' status={info.getValue()} />
        </StatusCell>
      ),
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => (
        <ActionsCell
          actions={[{ label: t('warehouse.transfers.openDetails'), icon: Eye, onSelect: () => open(row.original) }]}
        />
      ),
    }),
  ]);

  const header = {
    title: t('warehouse.transfers.title'),
    subtitle: t('warehouse.transfers.subtitle'),
    actions: (
      <>
        <Link to='/supplier/inventory/rebalance' className={buttonVariants({ variant: 'outline' })}>
          <SlidersHorizontal aria-hidden />
          {t('warehouse.transfers.proposals')}
        </Link>
        <Button onClick={dialog.openDialog}>
          <Plus aria-hidden />
          {t('warehouse.transfers.new')}
        </Button>
      </>
    ),
  };

  return (
    <>
      {query.data?.length === 0 ? (
        // E1 (132:37871): no table frame, page-level empty state.
        <div className='flex min-w-0 flex-col gap-6'>
          <PageHeader type='list' {...header} />
          <StateFrame type='empty' icon={ArrowLeftRight} title={t('warehouse.transfers.empty')} />
        </div>
      ) : (
        <ListPage<WarehouseTransfer>
          header={header}
          table={{
            label: t('warehouse.transfers.title'),
            columns,
            data: query.data ?? [],
            getRowId: transfer => transfer.id,
            loading: query.isLoading,
            error: query.isError ? { onRetry: () => void query.refetch() } : null,
            onRowClick: open,
          }}
        />
      )}
      <NewTransferDialog open={dialog.open} onOpenChange={dialog.onOpenChange} />
    </>
  );
}
