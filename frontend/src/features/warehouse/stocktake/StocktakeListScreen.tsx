import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ClipboardList, Eye, Plus } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { stocktakeTotals, useStocktakesQuery, type Stocktake } from '@/api/warehouse/stocktakes';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { PageHeader } from '@/components/layout/PageHeader';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { formatDateTime, formatMoney, formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';
import { StateFrame } from '@/patterns/StateFrame';

import { staticColumns } from '../shared/columns';

import { NewStocktakeDialog } from './NewStocktakeDialog';
import { signedMoney, stocktakePath, stocktakeScope, useStocktakeZones } from './stocktake-model';

const col = createColumnHelper<Stocktake>();

/** SCR-311 Inwentaryzacje (84 SCR-311.01 → DLG-308, .02 row → SCR-312). */
export function StocktakeListScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useStocktakesQuery();
  const zones = useStocktakeZones();
  const dialog = useUrlDialog('DLG-308');
  const open = (s: Stocktake) => void navigate({ to: stocktakePath(s.id) });

  const columns: DataTableColumn<Stocktake>[] = staticColumns([
    col.accessor('number', {
      header: t('warehouse.stocktake.columns.number'),
      meta: { type: 'mono', label: t('warehouse.stocktake.columns.number'), width: '220px', mobile: 'title' },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.display({
      id: 'scope',
      header: t('warehouse.stocktake.columns.scope'),
      meta: { label: t('warehouse.stocktake.columns.scope'), mobile: 'subtitle' },
      cell: ({ row }) => (
        <TextCell>{`${row.original.warehouseCode} · ${stocktakeScope(row.original, t, false, zones)}`}</TextCell>
      ),
    }),
    col.accessor('startedAt', {
      header: t('warehouse.stocktake.columns.startedAt'),
      meta: { label: t('warehouse.stocktake.columns.startedAt'), width: '170px' },
      cell: info => <TextCell>{formatDateTime(info.getValue())}</TextCell>,
    }),
    col.accessor('positions', {
      header: t('warehouse.stocktake.columns.positions'),
      meta: { type: 'number', label: t('warehouse.stocktake.columns.positions'), width: '90px' },
      cell: info => <NumberCell>{formatNumber(info.getValue())}</NumberCell>,
    }),
    col.display({
      id: 'differences',
      header: t('warehouse.stocktake.columns.differences'),
      meta: { type: 'number', label: t('warehouse.stocktake.columns.differences'), width: '150px' },
      cell: ({ row }) => {
        const totals = stocktakeTotals(row.original);
        return (
          <NumberCell>
            {totals.differences === 0
              ? '0'
              : `${formatNumber(totals.differences)} · ${signedMoney(totals.result, formatMoney)}`}
          </NumberCell>
        );
      },
    }),
    col.accessor('status', {
      header: t('warehouse.stocktake.columns.status'),
      meta: { type: 'status', label: t('warehouse.stocktake.columns.status'), width: '150px', mobile: 'trailing' },
      cell: info => (
        <StatusCell>
          <StatusChip machine='stocktake' status={info.getValue()} />
        </StatusCell>
      ),
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => (
        <ActionsCell
          actions={[{ label: t('warehouse.stocktake.openSheet'), icon: Eye, onSelect: () => open(row.original) }]}
        />
      ),
    }),
  ]);

  const newButton = (
    <Button onClick={dialog.openDialog}>
      <Plus aria-hidden />
      {t('warehouse.stocktake.new')}
    </Button>
  );

  const header = {
    title: t('warehouse.stocktake.title'),
    subtitle: t('warehouse.stocktake.subtitle'),
    actions: newButton,
  };

  return (
    <>
      {query.data?.length === 0 ? (
        // E1 (132:36982): no table frame, page-level empty state.
        <div className='flex min-w-0 flex-col gap-6'>
          <PageHeader type='list' {...header} />
          <StateFrame type='empty' icon={ClipboardList} title={t('warehouse.stocktake.empty')} />
        </div>
      ) : (
        <ListPage<Stocktake>
          header={header}
          table={{
            label: t('warehouse.stocktake.title'),
            columns,
            data: query.data ?? [],
            getRowId: s => s.id,
            loading: query.isLoading,
            error: query.isError ? { onRetry: () => void query.refetch() } : null,
            onRowClick: open,
          }}
        />
      )}
      <NewStocktakeDialog open={dialog.open} onOpenChange={dialog.onOpenChange} />
    </>
  );
}
