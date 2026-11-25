import { Link } from '@tanstack/react-router';
import { ArrowRight, CircleCheck, FileText, Pencil, Percent, Plus, TimerOff } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { priceListStatus } from '@/api/catalog/seller-pricing-math';
import { usePriceListsQuery } from '@/api/catalog/seller-pricing-queries';
import type { PriceList, PriceListStatus } from '@/api/catalog/seller-pricing-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { PriceSourceTag, type PriceSource } from '@/components/money/PriceSourceTag';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { ListPage } from '@/patterns/ListPage';

import { periodLabel } from './format';
import { PriceListDialog } from './PriceListDialog';

const PRECEDENCE: PriceSource[] = ['umowa', 'cennik', 'prog', 'bazowa'];
const STATUS_CHIP: Record<PriceListStatus, { tone: StatusTone; icon: typeof CircleCheck }> = {
  ACTIVE: { tone: 'success', icon: CircleCheck },
  DRAFT: { tone: 'neutral', icon: Pencil },
  EXPIRED: { tone: 'muted', icon: TimerOff },
};

/** SCR-204 Cenniki. 84: .01 Nowy cennik → DLG-204, .02 row → DLG-204, .03 → SCR-205, .04 → SCR-215. */
export function PriceListsScreen() {
  const { t } = useTranslation();
  const query = usePriceListsQuery();
  const dialog = useUrlDialog('DLG-204');
  const [editing, setEditing] = React.useState<PriceList | null>(null);
  const lists = query.data ?? [];

  const edit = React.useCallback(
    (list: PriceList | null) => {
      setEditing(list);
      dialog.openDialog();
    },
    [dialog],
  );

  const columns = React.useMemo<DataTableColumn<PriceList>[]>(
    () => [
      { id: 'name', header: t('supplier.sales.pricing.table.name'), meta: { label: t('supplier.sales.pricing.table.name'), mobile: 'title' }, cell: ({ row }) => row.original.name },
      {
        id: 'buyers',
        header: t('supplier.sales.pricing.table.buyers'),
        meta: { label: t('supplier.sales.pricing.table.buyers'), mobile: 'subtitle' },
        cell: ({ row }) => <span className='block max-w-64 truncate'>{row.original.buyers.length ? row.original.buyers.join(', ') : t('supplier.sales.pricing.allBuyers')}</span>,
      },
      { id: 'period', header: t('supplier.sales.pricing.table.period'), meta: { label: t('supplier.sales.pricing.table.period'), width: '210px' }, cell: ({ row }) => periodLabel(row.original.validFrom, row.original.validTo, t) },
      { id: 'items', header: t('supplier.sales.pricing.table.items'), meta: { label: t('supplier.sales.pricing.table.items'), type: 'number', width: '80px' }, cell: ({ row }) => row.original.items.length },
      {
        id: 'status',
        header: t('supplier.sales.pricing.table.status'),
        meta: { label: t('supplier.sales.pricing.table.status'), width: '130px', mobile: 'trailing', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) => {
          const status = priceListStatus(row.original);
          return <StatusChip tone={STATUS_CHIP[status].tone} icon={STATUS_CHIP[status].icon} label={t(`supplier.sales.pricing.status.${status}`)} />;
        },
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => <ActionsCell label={t('supplier.sales.common.more')} actions={[{ label: t('supplier.sales.pricing.edit'), icon: Pencil, onSelect: () => edit(row.original) }]} />,
      },
    ],
    [t, edit],
  );

  return (
    <>
      <ListPage
        header={{
          title: t('supplier.sales.pricing.title'),
          subtitle: t('supplier.sales.pricing.subtitle'),
          actions: (
            <>
              <Link to='/supplier/pricing/markup' className={buttonVariants({ variant: 'outline' })}>
                <Percent aria-hidden />
                {t('supplier.sales.pricing.markupLink')}
              </Link>
              <Link to='/supplier/pricing/contracts' className={buttonVariants({ variant: 'outline' })}>
                <FileText aria-hidden />
                {t('supplier.sales.pricing.contractsLink')}
              </Link>
              <Button onClick={() => edit(null)}>
                <Plus aria-hidden />
                {t('supplier.sales.pricing.new')}
              </Button>
            </>
          ),
        }}
        above={
          lists.length ? (
            <ol aria-label={t('supplier.sales.pricing.precedence')} className='flex flex-wrap items-center gap-3'>
              {PRECEDENCE.map((source, i) => (
                <li key={source} className='flex items-center gap-3'>
                  <PriceSourceTag source={source} />
                  {i < PRECEDENCE.length - 1 ? <ArrowRight aria-hidden className='size-4 text-muted-foreground' /> : null}
                </li>
              ))}
            </ol>
          ) : null
        }
        table={{
          label: t('supplier.sales.pricing.table.label'),
          columns,
          data: lists,
          getRowId: (l) => l.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: (l) => edit(l),
          empty: (
            <EmptyState
              size='page'
              title={t('supplier.sales.pricing.empty')}
              description={t('supplier.sales.pricing.emptyText')}
              actions={
                <Button onClick={() => edit(null)}>
                  <Plus aria-hidden />
                  {t('supplier.sales.pricing.new')}
                </Button>
              }
            />
          ),
        }}
      />
      <PriceListDialog open={dialog.open} onOpenChange={dialog.onOpenChange} list={editing} />
    </>
  );
}
