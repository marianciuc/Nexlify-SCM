import { createColumnHelper } from '@tanstack/react-table';
import { Calendar, Check, History, Pencil } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCommissionRateChangesQuery, useCommissionRatesQuery, type CommissionRate } from '@/api/finance';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { IconList, IconListItem } from '@/components/data/IconList';
import { EmptyState } from '@/components/feedback/EmptyState';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Skeleton } from '@/components/ui/skeleton';
import { useCan } from '@/lib/access';
import { formatDate } from '@/lib/format';

import { formatRate } from '../common';

import { RateDialog } from './RateDialog';

const column = createColumnHelper<CommissionRate>();

/** SCR-603 Stawki prowizji (Figma 109:1907): rates per category + change history; DLG-601 via `?dialog=DLG-601`. */
export function RatesScreen() {
  const { t } = useTranslation();
  const rates = useCommissionRatesQuery();
  const changes = useCommissionRateChangesQuery();
  const dialog = useUrlDialog('DLG-601');
  const canEdit = useCan('commission.rate');
  const [categoryId, setCategoryId] = React.useState<string | undefined>();

  const openDialog = React.useCallback(
    (id?: string) => {
      setCategoryId(id);
      dialog.openDialog();
    },
    [dialog]
  );

  const columns = React.useMemo<DataTableColumn<CommissionRate>[]>(
    () => [
      column.accessor('category', {
        header: t('finance.rates.columns.category'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title', label: t('finance.rates.columns.category') },
      }),
      column.accessor('rate', {
        header: t('finance.rates.columns.rate'),
        cell: (info) => <NumberCell>{formatRate(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '100px', label: t('finance.rates.columns.rate') },
      }),
      column.accessor('validFrom', {
        header: t('finance.rates.columns.from'),
        cell: (info) => <TextCell>{formatDate(info.getValue())}</TextCell>,
        enableSorting: false,
        meta: { width: '130px', mobile: 'subtitle', label: t('finance.rates.columns.from') },
      }),
      column.accessor('status', {
        header: t('finance.rates.columns.status'),
        cell: (info) =>
          info.getValue() === 'ACTIVE' ? (
            <StatusChip tone='success' icon={Check} label={t('finance.rates.statusLabel.ACTIVE')} />
          ) : (
            <StatusChip tone='info' icon={Calendar} label={t('finance.rates.statusLabel.SCHEDULED')} />
          ),
        enableSorting: false,
        meta: { type: 'status', width: '150px', mobile: 'trailing', label: t('finance.rates.columns.status') },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('finance.common.rowActions')}</span>,
        cell: (info) =>
          canEdit ? (
            <ActionsCell
              actions={[{ label: t('finance.rates.changeFor', { category: info.row.original.category }), icon: Pencil, onSelect: () => openDialog(info.row.original.categoryId) }]}
            />
          ) : null,
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('finance.common.rowActions') },
      }),
    ],
    [canEdit, openDialog, t]
  );

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <PageHeader
        type='list'
        title={t('finance.rates.title')}
        subtitle={t('finance.rates.subtitle')}
        actions={
          canEdit ? (
            <Button disabled={!rates.data?.length} onClick={() => openDialog()}>
              <Pencil aria-hidden />
              {t('finance.rates.change')}
            </Button>
          ) : null
        }
      />
      <div className='grid min-w-0 items-start gap-6 lg:grid-cols-[minmax(0,1fr)_380px]'>
        <DataTable
          label={t('finance.rates.tableLabel')}
          columns={columns}
          data={rates.data ?? []}
          getRowId={(r) => r.categoryId}
          loading={rates.isLoading}
          error={rates.isError ? { title: t('finance.common.loadError'), onRetry: () => void rates.refetch() } : null}
          empty={<EmptyState size='inline' title={t('finance.common.filteredEmptyTitle')} />}
        />
        <Section title={t('finance.rates.history.title')} contentClassName='pt-1'>
          {changes.isLoading ? (
            <div className='flex flex-col gap-3 py-2'>
              <Skeleton className='h-10' />
              <Skeleton className='h-10' />
            </div>
          ) : changes.data?.length ? (
            <IconList label={t('finance.rates.history.title')}>
              {changes.data.map((c) => (
                <IconListItem
                  key={c.id}
                  icon={c.scheduled ? Calendar : History}
                  title={t('finance.rates.history.change', { category: c.category, from: formatRate(c.from).replace(/\s%$/, ''), to: formatRate(c.to) })}
                  description={
                    c.scheduled
                      ? t('finance.rates.history.scheduled', { date: formatDate(c.validFrom) })
                      : t('finance.rates.history.done', { date: formatDate(c.validFrom), user: c.by ?? '' })
                  }
                />
              ))}
            </IconList>
          ) : (
            <EmptyState size='inline' title={t('finance.rates.history.empty')} />
          )}
        </Section>
      </div>
      {rates.data ? <RateDialog open={dialog.open} onOpenChange={dialog.onOpenChange} rates={rates.data} categoryId={categoryId} /> : null}
    </div>
  );
}
