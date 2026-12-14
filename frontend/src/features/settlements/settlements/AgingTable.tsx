import { Link } from '@tanstack/react-router';
import { Download } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { useAging } from '@/api/billing/settlements';
import type { AgingView, SettlementSide } from '@/api/billing/settlements-types';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import { Button } from '@/components/ui/button';
import { Skeleton } from '@/components/ui/skeleton';
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatDate, formatMoney } from '@/lib/format';
import { cn } from '@/lib/utils';

import { FINANCE_PATHS } from '../finance-paths';

export interface AgingTableProps {
  side: SettlementSide;
  /** CSV of this side; hidden when absent. */
  onCsv?: () => void;
  csvBusy?: boolean;
}

/** One side of the aging report: a row per counterparty, a column per bucket and a totals row. Amounts are open positive items, advances excluded. */
export function AgingTable({ side, onCsv, csvBusy }: AgingTableProps) {
  const { t } = useTranslation();
  const query = useAging(side);
  const title = t(side === 'RECEIVABLE' ? 'settlement.settlements.tabs.receivables' : 'settlement.settlements.tabs.payables');
  const view: AgingView | undefined = query.data;
  return (
    <Section
      title={title}
      description={view ? t('settlement.aging.asOf', { date: formatDate(view.asOf) }) : undefined}
      flush
      actions={
        onCsv ? (
          <Button type='button' variant='outline' size='sm' onClick={onCsv} disabled={csvBusy} aria-label={t(`settlement.settlements.csvSide.${side}`)}>
            <Download aria-hidden />
            {t('settlement.settlements.csv')}
          </Button>
        ) : undefined
      }
    >
      {query.isError ? (
        <div className='p-4'>
          <Notice tone='danger' layout='inline' title={t('settlement.aging.loadError')} action={<Button variant='outline' size='sm' onClick={() => void query.refetch()}>{t('settlement.aging.retry')}</Button>} />
        </div>
      ) : !view ? (
        <div className='flex flex-col gap-2 p-4'>
          <Skeleton className='h-8 w-full' />
          <Skeleton className='h-8 w-full' />
        </div>
      ) : view.rows.length === 0 ? (
        <EmptyState size='inline' title={t('settlement.aging.empty')} />
      ) : (
        <Table aria-label={t('settlement.aging.tableLabel', { side: title.toLowerCase() })}>
          <TableHeader>
            <TableRow>
              <TableHead>{t('settlement.aging.counterparty')}</TableHead>
              {view.buckets.map(b => (
                <TableHead key={b} className='text-right'>
                  {t(`settlement.bucket.${b}`)}
                </TableHead>
              ))}
              <TableHead className='text-right'>{t('settlement.aging.total')}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {view.rows.map(row => (
              <TableRow key={row.counterpartyId}>
                <TableCell className='whitespace-normal'>
                  <Link to={FINANCE_PATHS.counterparty(row.counterpartyId)} className='text-primary hover:underline'>
                    {row.name}
                  </Link>
                </TableCell>
                {view.buckets.map(b => (
                  <TableCell key={b} className={cn('text-right tabular-nums', b !== 'NOT_DUE' && (row.amounts[b] ?? '0.00') !== '0.00' && 'text-status-danger-fg')}>
                    {formatMoney(row.amounts[b] ?? '0.00')}
                  </TableCell>
                ))}
                <TableCell className='text-right tabular-nums font-medium'>{formatMoney(row.total)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
          <TableFooter>
            <TableRow>
              <TableCell className='type-body-strong'>{t('settlement.aging.total')}</TableCell>
              {view.buckets.map(b => (
                <TableCell key={b} className='text-right tabular-nums type-body-strong'>
                  {formatMoney(view.totals[b] ?? '0.00')}
                </TableCell>
              ))}
              <TableCell className='text-right tabular-nums type-body-strong'>{formatMoney(view.totals.total ?? '0.00')}</TableCell>
            </TableRow>
          </TableFooter>
        </Table>
      )}
    </Section>
  );
}
