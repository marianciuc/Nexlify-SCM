import { useNavigate } from '@tanstack/react-router';
import { Award, Eye, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useAbcXyzQuery } from '@/api/analytics/seller-queries';
import type { AbcClass, AbcProduct, XyzClass } from '@/api/analytics/seller-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { LoadingState } from '@/components/feedback/LoadingState';
import { Section } from '@/components/layout/Section';
import { Button } from '@/components/ui/button';
import { formatMoney } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DashboardPage } from '@/patterns/DashboardPage';

import { ReportsNav } from '../common/sales';

const ABC: AbcClass[] = ['A', 'B', 'C'];
const XYZ: XyzClass[] = ['X', 'Y', 'Z'];
type Cell = `${AbcClass}${XyzClass}`;
const kpiMoney = (grosze: number) => formatMoney(Math.round(grosze), { trimZeros: true });

/** SCR-224 Analiza ABC/XYZ. 84: .01 matrix cell → table filter, .02 product → SCR-203. */
export function AbcXyzScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useAbcXyzQuery();
  const [cell, setCell] = React.useState<Cell | null>(null);
  const products = React.useMemo(() => query.data?.products ?? [], [query.data]);
  const rows = cell ? products.filter((p) => `${p.abc}${p.xyz}` === cell) : products;
  const tooShort = query.data ? query.data.historyDays < 90 || products.length === 0 : false;

  const openProduct = React.useCallback(
    (p: AbcProduct) => void navigate({ to: '/supplier/offers/$offerId', params: { offerId: p.offerId } }),
    [navigate],
  );
  const isOwnOffer = (p: AbcProduct) => p.offerId.startsWith('off-');

  const columns = React.useMemo<DataTableColumn<AbcProduct>[]>(
    () => [
      { id: 'product', header: t('supplier.sales.abc.table.product'), meta: { label: t('supplier.sales.abc.table.product'), mobile: 'title' }, cell: ({ row }) => <span className='block max-w-56 truncate' title={row.original.productName}>{row.original.productName}</span> },
      { id: 'abc', header: 'ABC', meta: { label: 'ABC', width: '64px' }, cell: ({ row }) => row.original.abc },
      { id: 'xyz', header: 'XYZ', meta: { label: 'XYZ', width: '64px' }, cell: ({ row }) => row.original.xyz },
      { id: 'revenue', header: t('supplier.sales.abc.table.revenue'), meta: { label: t('supplier.sales.abc.table.revenue'), type: 'number', width: '130px' }, cell: ({ row }) => kpiMoney(Number(row.original.revenue90d)) },
      { id: 'demand', header: t('supplier.sales.abc.table.demand'), meta: { label: t('supplier.sales.abc.table.demand'), width: '130px', mobile: 'trailing', headerClassName: 'pl-6', cellClassName: 'pl-6' }, cell: ({ row }) => t(`supplier.sales.abc.demand.${row.original.xyz}`) },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) =>
          isOwnOffer(row.original) ? <ActionsCell label={t('supplier.sales.common.more')} actions={[{ label: t('supplier.sales.abc.openOffer'), icon: Eye, onSelect: () => openProduct(row.original) }]} /> : null,
      },
    ],
    [t, openProduct],
  );

  const stats = (abc: AbcClass, xyz: XyzClass) => {
    const items = products.filter((p) => p.abc === abc && p.xyz === xyz);
    return { count: items.length, revenue: items.reduce((s, p) => s + Number(p.revenue90d), 0) };
  };
  const best = products.length ? 'AX' : null;

  return (
    <DashboardPage header={{ title: t('supplier.sales.abc.title'), subtitle: t('supplier.sales.abc.subtitle') }} above={<ReportsNav />}>
      {query.isLoading ? (
        <LoadingState preset='card' count={2} />
      ) : tooShort ? (
        <EmptyState size='page' title={t('supplier.sales.abc.empty')} description={t('supplier.sales.abc.emptyText', { days: query.data?.historyDays ?? 0 })} />
      ) : (
        <div className='grid min-w-0 grid-cols-1 items-start gap-6 lg:grid-cols-[460px_minmax(0,1fr)]'>
          <Section
            title={t('supplier.sales.abc.matrix.title')}
            actions={
              cell ? (
                <Button variant='ghost' size='sm' onClick={() => setCell(null)}>
                  <X aria-hidden />
                  {t('supplier.sales.abc.matrix.clear')}
                </Button>
              ) : null
            }
          >
            <div role='group' aria-label={t('supplier.sales.abc.matrix.label')} className='overflow-hidden rounded-lg border border-border'>
              <div className='grid grid-cols-[96px_repeat(3,minmax(0,1fr))] gap-2 bg-muted px-3 py-2'>
                <span className='type-caption-strong text-muted-foreground'>ABC \ XYZ</span>
                {XYZ.map((x) => (
                  <span key={x} className='flex flex-col'>
                    <span className='type-body-strong text-foreground'>{x}</span>
                    <span className='type-caption text-muted-foreground'>{t(`supplier.sales.abc.demand.${x}`)}</span>
                  </span>
                ))}
              </div>
              {ABC.map((a) => (
                <div key={a} className='grid grid-cols-[96px_repeat(3,minmax(0,1fr))] items-stretch gap-2 border-t border-border px-3 py-2'>
                  <span className='flex flex-col justify-center'>
                    <span className='type-body-strong text-foreground'>{a}</span>
                    <span className='type-caption text-muted-foreground'>{t(`supplier.sales.abc.share.${a}`)}</span>
                  </span>
                  {XYZ.map((x) => {
                    const key = `${a}${x}` as Cell;
                    const s = stats(a, x);
                    const active = cell === key;
                    return (
                      <button
                        key={key}
                        type='button'
                        aria-pressed={active}
                        aria-label={t('supplier.sales.abc.matrix.cell', { cell: key, count: s.count })}
                        disabled={s.count === 0}
                        onClick={() => setCell(active ? null : key)}
                        className={cn(
                          'flex min-w-0 flex-col items-start gap-0.5 rounded-md border px-2 py-1.5 text-left transition-colors focus-visible:ring-[3px] focus-visible:ring-ring/50 focus-visible:outline-none disabled:opacity-50',
                          active ? 'border-primary bg-accent' : key === best ? 'border-status-success-border bg-status-success-bg' : 'border-border bg-card hover:bg-muted',
                        )}
                      >
                        <span className='flex items-center gap-1 type-body-strong text-foreground'>
                          {t('supplier.sales.abc.matrix.products', { count: s.count })}
                          {key === best ? <Award aria-hidden className='size-3.5 text-status-success-fg' /> : null}
                        </span>
                        <span className='type-caption w-full truncate text-muted-foreground'>{kpiMoney(s.revenue)}</span>
                      </button>
                    );
                  })}
                </div>
              ))}
            </div>
          </Section>
          <Section title={t('supplier.sales.abc.table.title')} description={cell ? t('supplier.sales.abc.table.filtered', { cell }) : undefined} contentClassName='pt-3'>
            <DataTable
              label={t('supplier.sales.abc.table.title')}
              columns={columns}
              data={rows}
              getRowId={(p) => p.offerId}
              error={query.isError ? { onRetry: () => void query.refetch() } : null}
              onRowClick={(p) => (isOwnOffer(p) ? openProduct(p) : undefined)}
            />
          </Section>
        </div>
      )}
    </DashboardPage>
  );
}
