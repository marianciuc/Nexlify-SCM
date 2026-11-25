import { Link, useNavigate } from '@tanstack/react-router';
import { CircleCheck, CircleDashed, MessagesSquare, Send } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useSellerOffersQuery } from '@/api/catalog';
import { useSellerBidsQuery, useSellerRfqQuery, type SellerRfqLine } from '@/api/rfq';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { CountdownTimer } from '@/components/domain/orders/CountdownTimer';
import { Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import {
  formatDate,
  formatMoney,
  formatQuantity,
  formatTime,
  formatWeekdayDate,
} from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';


import { AskQuestionDialog } from './AskQuestionDialog';

/** SCR-218 Zapytanie — szczegóły (PF-02 step 10). 84: SCR-218.01 Złóż ofertę → SCR-219, .02 Zadaj pytanie → DLG-211. */
export function RfqDetailScreen({ rfqId }: { rfqId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const rfqQuery = useSellerRfqQuery(rfqId);
  const offers = useSellerOffersQuery();
  const bids = useSellerBidsQuery();
  const askDialog = useUrlDialog('DLG-211');
  const rfq = rfqQuery.data;
  useCrumbLabel(rfq?.number);

  const myBid = bids.data?.find((b) => b.rfqId === rfqId && b.status !== 'WITHDRAWN');
  const closed = rfq ? rfq.status !== 'PUBLISHED' || new Date(rfq.deadline).getTime() <= Date.now() : false;
  const deadlineText = rfq ? `${formatWeekdayDate(rfq.deadline)}, ${formatTime(rfq.deadline)}` : '';

  const columns = React.useMemo<DataTableColumn<SellerRfqLine>[]>(() => {
    const offerById = new Map((offers.data ?? []).map((o) => [o.id, o]));
    const cols: DataTableColumn<SellerRfqLine>[] = [
      {
        id: 'line',
        header: t('supplier.sales.rfq.table.line'),
        meta: { label: t('supplier.sales.rfq.table.line'), mobile: 'title' },
        cell: ({ row }) =>
          row.original.descriptive ? t('supplier.sales.rfq.table.descriptive', { name: row.original.name }) : row.original.name,
      },
      {
        id: 'quantity',
        header: t('supplier.sales.rfq.table.quantity'),
        meta: { label: t('supplier.sales.rfq.table.quantity'), width: '120px' },
        cell: ({ row }) => formatQuantity(row.original.quantity, row.original.unit),
      },
      {
        id: 'delivery',
        header: t('supplier.sales.rfq.table.delivery'),
        meta: { label: t('supplier.sales.rfq.table.delivery'), width: '130px' },
        cell: ({ row }) => t('supplier.sales.rfq.table.deliveryBy', { date: formatDate(row.original.deliveryBy).replace(/^0/, '') }),
      },
    ];
    if (rfq?.targetPriceVisible) {
      cols.push({
        id: 'target',
        header: t('supplier.sales.rfq.table.target'),
        meta: { label: t('supplier.sales.rfq.table.target'), width: '120px', type: 'number' },
        cell: ({ row }) => (row.original.targetPrice ? formatMoney(row.original.targetPrice) : '—'),
      });
    }
    cols.push({
      id: 'offer',
      header: t('supplier.sales.rfq.table.yourOffer'),
      meta: { label: t('supplier.sales.rfq.table.yourOffer'), width: '170px', mobile: 'trailing' },
      cell: ({ row }) => {
        const offer = row.original.matchedOfferId ? offerById.get(row.original.matchedOfferId) : undefined;
        return offer ? (
          <StatusChip tone='success' icon={CircleCheck} label={t('supplier.sales.rfq.table.matches', { price: formatMoney(offer.netPrice) })} />
        ) : (
          <StatusChip tone='warning' icon={CircleDashed} label={t('supplier.sales.rfq.table.needsChoice')} />
        );
      },
    });
    return cols;
  }, [offers.data, rfq?.targetPriceVisible, t]);

  const notFound = !rfqQuery.isLoading && !rfqQuery.isError && !rfq;

  return (
    <>
      <DetailPage
        header={{
          eyebrow: <BackLink to='/supplier/bids/board'>{t('supplier.sales.rfq.back')}</BackLink>,
          title: rfq?.title ?? (notFound ? t('supplier.sales.common.notFound') : '…'),
          status: rfq ? <StatusChip machine='rfq' status={rfq.status} size='md' /> : undefined,
          meta: rfq
            ? [rfq.buyerLegalName, rfq.number, rfq.scope === 'INVITATION' ? t('supplier.sales.rfq.invitation') : null].filter(Boolean).join(' · ')
            : undefined,
          actions: rfq ? (
            <>
              <Button variant='outline' onClick={askDialog.openDialog} disabled={closed}>
                <MessagesSquare aria-hidden />
                {t('supplier.sales.rfq.ask')}
              </Button>
              {myBid ? (
                <Link to='/supplier/bids/$rfqId/submit' params={{ rfqId }} className={buttonVariants()}>
                  <Send aria-hidden />
                  {t('supplier.sales.rfq.myBid')}
                </Link>
              ) : (
                <Button disabled={closed} onClick={() => navigate({ to: '/supplier/bids/$rfqId/submit', params: { rfqId } })}>
                  <Send aria-hidden />
                  {t('supplier.sales.rfq.submit')}
                </Button>
              )}
            </>
          ) : undefined,
        }}
        state={
          rfqQuery.isLoading
            ? { type: 'loading' }
            : rfqQuery.isError
              ? { type: 'error', onRetry: () => void rfqQuery.refetch() }
              : notFound
                ? { type: 'notFound', description: t('supplier.sales.common.notFoundText'), onBack: () => navigate({ to: '/supplier/bids/board' }) }
                : null
        }
        asideLabel={t('supplier.sales.rfq.terms.title')}
        aside={
          rfq ? (
            <>
              <Section title={t('supplier.sales.rfq.terms.title')}>
                <KeyValueList density='flush'
                  items={[
                    { label: t('supplier.sales.rfq.terms.buyer'), value: rfq.buyerName },
                    { label: t('supplier.sales.rfq.terms.address'), value: rfq.deliveryAddress },
                    { label: t('supplier.sales.rfq.terms.currency'), value: t('supplier.sales.rfq.terms.currencyValue', { currency: rfq.currency }) },
                    {
                      label: t('supplier.sales.rfq.terms.partial'),
                      value: t(rfq.partialQuantities ? 'supplier.sales.rfq.terms.allowed' : 'supplier.sales.rfq.terms.notAllowed'),
                      separated: true,
                    },
                    {
                      label: t('supplier.sales.rfq.terms.substitutes'),
                      value: t(rfq.substitutesAllowed ? 'supplier.sales.rfq.terms.substitutesAllowed' : 'supplier.sales.rfq.terms.notAllowed'),
                    },
                    {
                      label: t('supplier.sales.rfq.terms.award'),
                      value: t(rfq.awardPerLine ? 'supplier.sales.rfq.terms.perLine' : 'supplier.sales.rfq.terms.whole'),
                    },
                    { label: t('supplier.sales.rfq.terms.negotiation'), value: t('supplier.sales.rfq.terms.rounds', { count: rfq.negotiationRounds }) },
                  ]}
                />
              </Section>
              <Section title={t('supplier.sales.rfq.qa.title')}>
                {rfq.questions.length === 0 ? (
                  <p className='type-body text-muted-foreground'>{t('supplier.sales.rfq.qa.empty')}</p>
                ) : (
                  <ul className='flex flex-col divide-y divide-border'>
                    {rfq.questions.map((q) => (
                      <li key={q.id} className='flex gap-3 py-3 first:pt-0 last:pb-0'>
                        <span className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
                          <MessagesSquare aria-hidden className='size-4' />
                        </span>
                        <div className='flex min-w-0 flex-col'>
                          <span className='type-body-strong text-foreground'>„{q.text}”</span>
                          <span className='type-caption text-muted-foreground'>
                            {q.author || t('supplier.sales.rfq.qa.you')} ·{' '}
                            {q.answer ? t('supplier.sales.rfq.qa.answer', { answer: q.answer }) : t('supplier.sales.rfq.qa.waiting')}
                          </span>
                        </div>
                      </li>
                    ))}
                  </ul>
                )}
              </Section>
            </>
          ) : undefined
        }
      >
        {rfq ? (
          <>
            {closed ? (
              <Notice tone='warning' layout='banner' title={t('supplier.sales.rfq.closed')}>
                {rfq.status}
              </Notice>
            ) : (
              <CountdownTimer deadline={rfq.deadline} label={t('supplier.sales.rfq.countdown', { date: deadlineText })} />
            )}
            <Section
              title={t('supplier.sales.rfq.lines', { count: rfq.lines.length })}
              description={t(rfq.targetPriceVisible ? 'supplier.sales.rfq.targetVisible' : 'supplier.sales.rfq.targetHidden')}
            >
              <DataTable
                label={t('supplier.sales.rfq.table.label')}
                columns={columns}
                data={rfq.lines}
                getRowId={(l) => l.id}
                density='compact'
                variant='card'
              />
            </Section>
          </>
        ) : null}
      </DetailPage>
      {rfq ? <AskQuestionDialog rfq={rfq} open={askDialog.open} onOpenChange={askDialog.onOpenChange} /> : null}
    </>
  );
}
