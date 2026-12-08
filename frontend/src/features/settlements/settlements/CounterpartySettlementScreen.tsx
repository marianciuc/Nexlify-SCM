import { Link } from '@tanstack/react-router';
import { FileText, Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { toGrosze } from '@/api/billing/invoice-money';
import { useCounterpartySettlement } from '@/api/billing/settlements';
import type { CounterpartySettlementView, OpenItemView, PaymentDirection, PaymentSummary } from '@/api/billing/settlements-types';
import { isApiError } from '@/api/http';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useCan } from '@/lib/access';
import { formatDate, formatMoney } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { FINANCE_PATHS } from '../finance-paths';
import { PaymentDialog } from '../payments/PaymentDialog';

import { DunningDialog } from './DunningDialog';
import { OpenItemsTable } from './OpenItemsTable';

/** The cap of every list on the card (the server sends at most this many items per side and payments of a kind). */
export const CARD_LIST_CAP = 100;

const positive = (amount: string): boolean => (toGrosze(amount) ?? 0n) > 0n;

/** SCR-F06 Rozrachunki — kontrahent: the balance, both sides' open items with days and interest, unallocated and recent payments, payment and dunning actions. */
export function CounterpartySettlementScreen({ counterpartyId }: { counterpartyId: string }) {
  const { t } = useTranslation();
  const query = useCounterpartySettlement(counterpartyId);
  const back = (
    <BackLink to={FINANCE_PATHS.settlements} variant='link'>
      {t('settlement.counterpartyCard.back')}
    </BackLink>
  );
  if (!query.data) {
    const missing = query.isError && isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('settlement.counterpartyCard.title') }}
        state={query.isLoading ? { type: 'loading' } : query.isError && !missing ? { type: 'error', onRetry: () => void query.refetch() } : { type: 'notFound' }}
      >
        {null}
      </DetailPage>
    );
  }
  return <CounterpartyCard key={counterpartyId} view={query.data} back={back} />;
}

function Stat({ label, children, note, testId }: { label: string; children: React.ReactNode; note?: React.ReactNode; testId?: string }) {
  return (
    <div className='flex min-w-0 flex-col gap-0.5' data-testid={testId}>
      <span className='type-caption text-muted-foreground'>{label}</span>
      <span className='type-heading-3 tabular-nums'>{children}</span>
      {note ? <span className='type-caption text-muted-foreground'>{note}</span> : null}
    </div>
  );
}

function CounterpartyCard({ view, back }: { view: CounterpartySettlementView; back: React.ReactNode }) {
  const { t } = useTranslation();
  const canOperate = useCan('finance.operate');
  const [dialog, setDialog] = React.useState<PaymentDirection | 'dunning' | null>(null);
  const { counterparty, summary } = view;
  useCrumbLabel(counterparty.name);
  const net = toGrosze(summary.net) ?? 0n;
  const overdueReceivables = positive(summary.receivableOverdue);
  const address = [counterparty.street, [counterparty.postalCode, counterparty.city].filter(Boolean).join(' ')].filter(Boolean).join(', ');

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: counterparty.name,
          meta: [counterparty.nip ? `NIP ${counterparty.nip}` : null, address || null].filter((x): x is string => Boolean(x)),
          actions: canOperate ? (
            <>
              <Button type='button' onClick={() => setDialog('IN')}>
                <Plus aria-hidden />
                {t('settlement.counterpartyCard.registerIn')}
              </Button>
              <Button type='button' variant='outline' onClick={() => setDialog('OUT')}>
                <Plus aria-hidden />
                {t('settlement.counterpartyCard.registerOut')}
              </Button>
              {overdueReceivables ? (
                <Button type='button' variant='outline' onClick={() => setDialog('dunning')}>
                  <FileText aria-hidden />
                  {t('settlement.counterpartyCard.dunning')}
                </Button>
              ) : null}
            </>
          ) : undefined,
        }}
        above={
          <div className='grid grid-cols-2 gap-4 rounded-lg border border-border bg-card p-5 lg:grid-cols-5' data-testid='settlement-summary'>
            <Stat label={t('settlement.counterpartyCard.summary.receivable')} note={overdueReceivables ? t('settlement.counterpartyCard.summary.overdue', { amount: formatMoney(summary.receivableOverdue) }) : undefined}>
              {formatMoney(summary.receivableOpen)}
            </Stat>
            <Stat label={t('settlement.counterpartyCard.summary.payable')} note={positive(summary.payableOverdue) ? t('settlement.counterpartyCard.summary.overdue', { amount: formatMoney(summary.payableOverdue) }) : undefined}>
              {formatMoney(summary.payableOpen)}
            </Stat>
            <Stat
              label={t('settlement.counterpartyCard.summary.unallocated')}
              note={positive(summary.unallocatedOut) ? t('settlement.counterpartyCard.summary.unallocatedOut', { amount: formatMoney(summary.unallocatedOut) }) : undefined}
            >
              {formatMoney(summary.unallocatedIn)}
            </Stat>
            <Stat
              label={t('settlement.counterpartyCard.summary.net')}
              note={
                <>
                  {net === 0n ? null : <span className='block'>{t(net > 0n ? 'settlement.settlements.counterparties.owesUs' : 'settlement.settlements.counterparties.weOwe')}</span>}
                  {summary.lastPaymentDate ? <span className='block'>{t('settlement.counterpartyCard.summary.lastPayment', { date: formatDate(summary.lastPaymentDate) })}</span> : null}
                </>
              }
            >
              {formatMoney(summary.net)}
            </Stat>
            <Stat
              label={t('settlement.counterpartyCard.summary.delay')}
              note={summary.interestEstimate !== null && positive(summary.interestEstimate) ? t('settlement.counterpartyCard.summary.interest', { amount: formatMoney(summary.interestEstimate) }) : undefined}
            >
              {(summary.oldestOverdueDays ?? 0) > 0 ? t('settlement.days', { count: summary.oldestOverdueDays! }) : '—'}
            </Stat>
          </div>
        }
      >
        <div className='flex min-w-0 flex-col gap-5'>
          <ItemsSection title={t('settlement.settlements.tabs.receivables')} rows={view.receivables} side='receivables' counterpartyId={counterparty.id} />
          <ItemsSection title={t('settlement.settlements.tabs.payables')} rows={view.payables} side='payables' counterpartyId={counterparty.id} />
          <PaymentsSection title={t('settlement.counterpartyCard.unallocated')} rows={view.unallocatedPayments} empty={t('settlement.counterpartyCard.unallocatedNone')} showUnallocated />
          <PaymentsSection title={t('settlement.counterpartyCard.recent')} rows={view.recentPayments} empty={t('settlement.counterpartyCard.recentNone')} all={FINANCE_PATHS.payments} counterpartyId={counterparty.id} />
        </div>
      </DetailPage>

      <PaymentDialog
        open={dialog === 'IN' || dialog === 'OUT'}
        onOpenChange={open => !open && setDialog(null)}
        direction={dialog === 'OUT' ? 'OUT' : 'IN'}
        preset={{ counterpartyId: counterparty.id, purpose: 'COUNTERPARTY' }}
      />
      <DunningDialog open={dialog === 'dunning'} onOpenChange={open => !open && setDialog(null)} counterpartyId={counterparty.id} counterpartyName={counterparty.name} />
    </>
  );
}

function ItemsSection({ title, rows, side, counterpartyId }: { title: string; rows: OpenItemView[]; side: 'receivables' | 'payables'; counterpartyId: string }) {
  const { t } = useTranslation();
  return (
    <Section title={title} flush>
      <OpenItemsTable
        rows={rows}
        label={t('settlement.counterpartyCard.itemsLabel', { side: title.toLowerCase() })}
        variant='plain'
        empty={<p className='type-body px-4 py-6 text-muted-foreground'>{t('settlement.counterpartyCard.itemsNone')}</p>}
        footer={
          rows.length >= CARD_LIST_CAP ? (
            <p className='type-caption px-4 py-2 text-muted-foreground'>
              {t('settlement.counterpartyCard.capped')}{' '}
              <Link to={FINANCE_PATHS.settlements} search={{ tab: side, counterpartyId }} className='text-primary hover:underline'>
                {t('settlement.counterpartyCard.cappedAll')}
              </Link>
            </p>
          ) : undefined
        }
      />
    </Section>
  );
}

function PaymentsSection({ title, rows, empty, showUnallocated, all, counterpartyId }: { title: string; rows: PaymentSummary[]; empty: string; showUnallocated?: boolean; all?: string; counterpartyId?: string }) {
  const { t } = useTranslation();
  return (
    <Section
      title={title}
      flush
      actions={all && rows.length > 0 ? (
        <Link to={all} search={{ counterpartyId }} className='type-body text-primary hover:underline'>
          {t('settlement.counterpartyCard.allPayments')}
        </Link>
      ) : undefined}
    >
      {rows.length === 0 ? (
        <p className='type-body px-4 py-6 text-muted-foreground'>{empty}</p>
      ) : (
        <Table aria-label={title}>
          <TableHeader>
            <TableRow>
              <TableHead>{t('settlement.payments.columns.date')}</TableHead>
              <TableHead>{t('settlement.payments.columns.number')}</TableHead>
              <TableHead>{t('settlement.counterpartyCard.paymentTitle')}</TableHead>
              <TableHead className='text-right'>{t('settlement.payments.columns.amount')}</TableHead>
              {showUnallocated ? <TableHead className='text-right'>{t('settlement.payments.columns.unallocated')}</TableHead> : null}
            </TableRow>
          </TableHeader>
          <TableBody>
            {rows.map(p => (
              <TableRow key={p.id}>
                <TableCell>{formatDate(p.date)}</TableCell>
                <TableCell className='whitespace-normal'>
                  <Link to={FINANCE_PATHS.payment(p.id)} className='type-mono text-primary hover:underline'>
                    {p.number}
                  </Link>
                  {p.status === 'CANCELLED' ? <StatusChip tone='danger' label={t('settlement.recordStatus.CANCELLED')} /> : null}
                </TableCell>
                <TableCell className='whitespace-normal'>{p.description ?? t(`settlement.method.${p.method}`)}</TableCell>
                <TableCell className='text-right tabular-nums'>
                  {p.direction === 'IN' ? '+' : '−'}
                  {formatMoney(p.amount)}
                </TableCell>
                {showUnallocated ? <TableCell className='text-right tabular-nums'>{formatMoney(p.unallocated)}</TableCell> : null}
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </Section>
  );
}
