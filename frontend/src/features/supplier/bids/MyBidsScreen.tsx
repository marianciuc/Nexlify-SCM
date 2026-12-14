import { Link, useNavigate } from '@tanstack/react-router';
import { Eye, Gavel, MessagesSquare, PackageCheck, Undo2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCounterOffersQuery, useSellerBidsQuery, useSellerRfqsQuery, type BidStatus, type SellerBid } from '@/api/rfq';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, type RowAction } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { buttonVariants } from '@/components/ui/button-variants';
import { Tabs, TabsCount, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { EMPTY_VALUE, formatDate, formatDayMonth, formatMoney, formatTime } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';


import { BidResultChip } from './bid-cells';
import { WithdrawBidDialog } from './WithdrawBidDialog';

type Tab = 'all' | 'active' | 'countered' | 'finished';
const TAB_STATUSES: Record<Exclude<Tab, 'all'>, BidStatus[]> = {
  active: ['DRAFT', 'SUBMITTED', 'SHORTLISTED', 'COUNTERED'],
  countered: ['COUNTERED'],
  finished: ['ACCEPTED', 'PARTIALLY_ACCEPTED', 'REJECTED', 'WITHDRAWN', 'EXPIRED'],
};
const PAGE_SIZE = 20;

/** SCR-220 Moje oferty w zapytaniach (PF-02 step 13). 84: .01 row → SCR-219, .02 → SCR-221, .03 → DLG-213, .04 → SCR-214. */
export function MyBidsScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const bidsQuery = useSellerBidsQuery();
  const rfqs = useSellerRfqsQuery();
  const counters = useCounterOffersQuery();
  const withdrawDialog = useUrlDialog('DLG-213');
  const [tab, setTab] = React.useState<Tab>('all');
  const [page, setPage] = React.useState(1);
  const [withdrawId, setWithdrawId] = React.useState<string | null>(null);

  const bids = React.useMemo(() => bidsQuery.data ?? [], [bidsQuery.data]);
  const deadlineOf = React.useCallback((bid: SellerBid) => rfqs.data?.find((r) => r.id === bid.rfqId)?.deadline, [rfqs.data]);
  const counterOf = React.useCallback((bid: SellerBid) => counters.data?.find((c) => c.id === bid.counterId), [counters.data]);
  const isOpen = React.useCallback((bid: SellerBid) => {
    const deadline = deadlineOf(bid);
    return Boolean(deadline && new Date(deadline).getTime() > Date.now());
  }, [deadlineOf]);

  const counts = {
    all: bids.length,
    active: bids.filter((b) => TAB_STATUSES.active.includes(b.status)).length,
    countered: bids.filter((b) => b.status === 'COUNTERED').length,
    finished: bids.filter((b) => TAB_STATUSES.finished.includes(b.status)).length,
  };
  const rows = tab === 'all' ? bids : bids.filter((b) => TAB_STATUSES[tab].includes(b.status));

  const openCounter = bids
    .filter((b) => b.status === 'COUNTERED')
    .map((b) => ({ bid: b, counter: counterOf(b) }))
    .find((x) => x.counter?.status === 'OPEN');

  const openBid = React.useCallback(
    (bid: SellerBid) => navigate({ to: '/supplier/bids/$rfqId/submit', params: { rfqId: bid.rfqId } }),
    [navigate],
  );

  const columns = React.useMemo<DataTableColumn<SellerBid>[]>(
    () => [
      {
        id: 'rfq',
        header: t('supplier.sales.myBids.table.rfq'),
        meta: { label: t('supplier.sales.myBids.table.rfq'), mobile: 'title' },
        cell: ({ row }) => (
          <div className='flex min-w-0 flex-col'>
            <span className='type-body truncate text-foreground'>{row.original.rfqTitle}</span>
            <span className='type-caption truncate text-muted-foreground'>
              {row.original.rfqNumber} · {row.original.buyerName}
            </span>
          </div>
        ),
      },
      {
        id: 'status',
        header: t('supplier.sales.myBids.table.status'),
        meta: { label: t('supplier.sales.myBids.table.status'), width: '190px', mobile: 'trailing' },
        cell: ({ row }) => <StatusChip machine='bid' status={row.original.status} />,
      },
      {
        id: 'value',
        header: t('supplier.sales.myBids.table.value'),
        meta: { label: t('supplier.sales.myBids.table.value'), width: '140px', type: 'number' },
        cell: ({ row }) => <span className='type-body-strong'>{formatMoney(row.original.total)}</span>,
      },
      {
        id: 'valid',
        header: t('supplier.sales.myBids.table.validUntil'),
        meta: { label: t('supplier.sales.myBids.table.validUntil'), width: '130px', cellClassName: 'pl-6' , headerClassName: 'pl-6' },
        cell: ({ row }) =>
          row.original.validUntil && !TAB_STATUSES.finished.includes(row.original.status) ? formatDate(row.original.validUntil) : EMPTY_VALUE,
      },
      {
        id: 'result',
        header: t('supplier.sales.myBids.table.result'),
        meta: { label: t('supplier.sales.myBids.table.result'), width: '190px' },
        cell: ({ row }) => <BidResultChip bid={row.original} deadline={deadlineOf(row.original)} counterDue={counterOf(row.original)?.dueAt} />,
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => {
          const bid = row.original;
          const actions: RowAction[] = [{ label: t('supplier.sales.myBids.table.open'), icon: Eye, onSelect: () => openBid(bid) }];
          if (bid.counterId) {
            actions.push({
              label: t(bid.status === 'COUNTERED' ? 'supplier.sales.myBids.table.answer' : 'supplier.sales.myBids.table.viewCounter'),
              icon: MessagesSquare,
              onSelect: () => navigate({ to: '/supplier/bids/counter/$counterId', params: { counterId: bid.counterId! } }),
            });
          }
          if (bid.orderNumber) {
            actions.push({
              label: t('supplier.sales.myBids.table.order'),
              icon: PackageCheck,
              onSelect: () => navigate({ to: '/supplier/orders' }),
            });
          }
          if ((bid.status === 'SUBMITTED' || bid.status === 'DRAFT') && isOpen(bid)) {
            actions.push({
              label: t('supplier.sales.myBids.table.withdraw'),
              icon: Undo2,
              destructive: true,
              separated: true,
              onSelect: () => {
                setWithdrawId(bid.id);
                withdrawDialog.openDialog();
              },
            });
          }
          return <ActionsCell label={t('supplier.sales.common.more')} actions={actions} />;
        },
      },
    ],
    [t, deadlineOf, counterOf, isOpen, openBid, navigate, withdrawDialog],
  );

  const withdrawBid = bids.find((b) => b.id === withdrawId) ?? null;

  return (
    <>
      <ListPage
        header={{
          title: t('supplier.sales.myBids.title'),
          subtitle: t('supplier.sales.myBids.subtitle'),
          actions: (
            <Link to='/supplier/bids/board' className={buttonVariants({ variant: 'outline' })}>
              <Gavel aria-hidden />
              {t('supplier.sales.myBids.board')}
            </Link>
          ),
        }}
        above={
          <>
            {openCounter?.counter ? (
              <Notice
                tone='warning'
                title={t('supplier.sales.myBids.counterTitle', { buyer: openCounter.bid.buyerName })}
                action={
                  <Link
                    to='/supplier/bids/counter/$counterId'
                    params={{ counterId: openCounter.counter.id }}
                    className={buttonVariants({ variant: 'outline', size: 'sm' })}
                  >
                    {t('supplier.sales.myBids.counterAction')}
                  </Link>
                }
              >
                {t('supplier.sales.myBids.counterText', {
                  changes: openCounter.counter.lines
                    .map((l) =>
                      t('supplier.sales.myBids.counterChange', {
                        name: l.name.split(' ').slice(0, 2).join(' '),
                        buyerPrice: formatMoney(l.buyerPrice),
                        myPrice: formatMoney(l.myPrice),
                      }),
                    )
                    .join('; '),
                  due: `${formatDayMonth(openCounter.counter.dueAt)}, ${formatTime(openCounter.counter.dueAt)}`,
                })}
              </Notice>
            ) : null}
            <Tabs value={tab} onValueChange={(v) => (setTab(v as Tab), setPage(1))}>
              <TabsList variant='line' aria-label={t('supplier.sales.myBids.tabs.label')}>
                {(['all', 'active', 'countered', 'finished'] as const).map((key) => (
                  <TabsTrigger key={key} value={key}>
                    {t(`supplier.sales.myBids.tabs.${key}`)}
                    <TabsCount>{counts[key]}</TabsCount>
                  </TabsTrigger>
                ))}
              </TabsList>
            </Tabs>
          </>
        }
        table={{
          label: t('supplier.sales.myBids.table.label'),
          columns,
          data: rows.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE),
          getRowId: (b) => b.id,
          loading: bidsQuery.isLoading,
          error: bidsQuery.isError ? { onRetry: () => void bidsQuery.refetch() } : null,
          onRowClick: openBid,
          empty:
            bids.length === 0 ? (
              <EmptyState size='page' title={t('supplier.sales.myBids.empty')} description={t('supplier.sales.myBids.emptyText')} />
            ) : (
              <EmptyState size='inline' title={t('supplier.sales.myBids.emptyTab')} />
            ),
        }}
        pagination={
          rows.length > 0
            ? { page, pageSize: PAGE_SIZE, total: rows.length, onPageChange: setPage, itemLabel: t('supplier.sales.myBids.itemLabel') }
            : undefined
        }
      />
      <WithdrawBidDialog
        bid={withdrawBid}
        deadline={withdrawBid ? deadlineOf(withdrawBid) : undefined}
        open={withdrawDialog.open}
        onOpenChange={withdrawDialog.onOpenChange}
      />
    </>
  );
}
