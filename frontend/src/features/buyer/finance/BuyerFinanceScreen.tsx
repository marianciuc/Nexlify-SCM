import { useNavigate } from '@tanstack/react-router';
import { AlarmClock, Banknote, ChevronDown, CircleHelp, Clock, CreditCard } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { toGrosze } from '@/api/catalog/offers-pricing';
import { useBuyerCreditProfileQuery, useBuyerInvoicesQuery } from '@/api/orders/buyer-docs-queries';
import type { BuyerInvoice } from '@/api/orders/buyer-docs-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, type RowAction } from '@/components/data/DataTableCells';
import { KpiCard } from '@/components/data/KpiCard';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { daysSince, formatDate, formatMoney, formatTime } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DashboardPage } from '@/patterns/DashboardPage';

import { isOpenInvoice, usePayOrderDialog } from '../invoices/shared';

import { DeferredPaymentsSection } from './DeferredPaymentsSection';

const sameDay = (iso: string) => new Date(iso).toDateString() === new Date().toDateString();

/**
 * SCR-125 Finanse (zakupy) (Figma 121:67625; S1 tier D = `?scenario=tierD`): invoices to pay and overdue, payment
 * window by credit tier (48 / 24 h), own KYB + tier A–D (no factors), buyer credit limit "Niedostępne w tej wersji".
 * 84: .01 Opłać → DLG-108, .02 Faktura → SCR-110, .03 tier explanation.
 */
export function BuyerFinanceScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const invoices = useBuyerInvoicesQuery();
  const profile = useBuyerCreditProfileQuery();
  const pay = usePayOrderDialog();
  const [explain, setExplain] = React.useState(false);

  const open = React.useMemo(() => (invoices.data ?? []).filter(isOpenInvoice).sort((a, b) => (a.dueAt ?? '').localeCompare(b.dueAt ?? '')), [invoices.data]);
  const overdue = open.filter((i) => i.status === 'OVERDUE');
  const total = (list: BuyerInvoice[]) => formatMoney((list.reduce((s, i) => s + toGrosze(i.balance), 0) / 100).toFixed(2));
  const oldest = overdue.reduce((d, i) => Math.max(d, i.dueAt ? daysSince(i.dueAt) : 0), 0);
  const p = profile.data;

  const columns = React.useMemo<DataTableColumn<BuyerInvoice>[]>(
    () => [
      { id: 'number', header: t('buyer.finance.table.invoice'), meta: { label: t('buyer.finance.table.invoice'), type: 'mono', mobile: 'title', width: '170px' }, cell: ({ row }) => <span className='block truncate'>{row.original.number}</span> },
      { id: 'seller', header: t('buyer.finance.table.seller'), meta: { label: t('buyer.finance.table.seller'), mobile: 'subtitle' }, cell: ({ row }) => <span className='block truncate'>{row.original.issuer.name}</span> },
      { id: 'amount', header: t('buyer.finance.table.amount'), meta: { label: t('buyer.finance.table.amount'), type: 'number', width: '120px' }, cell: ({ row }) => formatMoney(row.original.balance) },
      {
        id: 'due',
        header: t('buyer.finance.table.due'),
        meta: { label: t('buyer.finance.table.due'), width: '110px' },
        cell: ({ row }) => {
          const due = row.original.dueAt;
          if (!due) return '—';
          return sameDay(due) ? t('buyer.finance.table.today', { time: formatTime(due) }) : formatDate(due);
        },
      },
      {
        id: 'status',
        header: t('buyer.finance.table.status'),
        meta: { label: t('buyer.finance.table.status'), type: 'status', width: '170px', mobile: 'trailing' },
        cell: ({ row }) => <StatusChip machine='invoice' status={row.original.status} />,
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => {
          const i = row.original;
          const actions: RowAction[] = [];
          if (i.payable) actions.push({ label: t('buyer.finance.actions.pay'), icon: CreditCard, onSelect: () => pay.open(i.orderId) });
          actions.push({ label: t('buyer.finance.actions.open'), onSelect: () => void navigate({ to: '/buyer/invoices/$invoiceId', params: { invoiceId: i.id } }) });
          return <ActionsCell actions={actions} />;
        },
      },
    ],
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [t, pay.open]
  );

  return (
    <DashboardPage
      header={{ title: t('buyer.finance.title'), subtitle: t('buyer.finance.subtitle') }}
      above={p?.tier === 'D' ? <Notice align='center' tone='warning' title={t('buyer.finance.tierD.title')} description={t('buyer.finance.tierD.description')} /> : null}
      kpiLabel={t('buyer.finance.kpi.label')}
      kpis={
        <>
          <KpiCard
            label={t('buyer.finance.kpi.toPay')}
            icon={Banknote}
            loading={invoices.isLoading}
            error={invoices.isError}
            onRetry={() => void invoices.refetch()}
            value={total(open)}
            delta={{ value: '', direction: 'up' }}
            comparison={t('buyer.finance.kpi.invoices', { count: open.length })}
          />
          <KpiCard
            label={t('buyer.finance.kpi.overdue')}
            icon={AlarmClock}
            loading={invoices.isLoading}
            error={invoices.isError}
            value={total(overdue)}
            delta={{ value: '', direction: 'up' }}
            comparison={overdue.length ? t('buyer.finance.kpi.overdueHint', { count: overdue.length, days: oldest }) : t('buyer.finance.kpi.noneOverdue')}
          />
          <KpiCard
            label={t('buyer.finance.kpi.window')}
            icon={Clock}
            loading={profile.isLoading}
            error={profile.isError}
            value={p ? t('buyer.finance.kpi.windowValue', { hours: p.paymentWindowHours }) : null}
            delta={{ value: '', direction: 'up' }}
            comparison={p ? t('buyer.finance.kpi.windowHint', { tier: p.tier }) : null}
          />
          <KpiCard
            label={t('buyer.finance.kpi.limit')}
            icon={CreditCard}
            value={t('buyer.finance.kpi.limitValue')}
            delta={{ value: '', direction: 'up' }}
            comparison={t('buyer.finance.kpi.limitHint')}
          />
        </>
      }
    >
      <div className='grid min-w-0 gap-6 lg:grid-cols-[minmax(0,1fr)_380px]'>
        <Section title={t('buyer.finance.table.title')} flush>
          <DataTable
            variant='plain'
            label={t('buyer.finance.table.label')}
            columns={columns}
            data={open}
            getRowId={(i) => i.id}
            loading={invoices.isLoading}
            error={invoices.isError ? { onRetry: () => void invoices.refetch() } : null}
            onRowClick={(i) => void navigate({ to: '/buyer/invoices/$invoiceId', params: { invoiceId: i.id } })}
            empty={<EmptyState size='inline' title={t('buyer.finance.table.empty')} />}
          />
        </Section>
        <Section title={t('buyer.finance.tier.title')}>
          <KeyValueList
            items={[
              {
                id: 'kyb',
                label: t('buyer.finance.tier.kyb'),
                value: p ? t('buyer.finance.tier.kybValue', { risk: p.kybRisk, state: t(p.kybVerified ? 'buyer.finance.tier.verified' : 'buyer.finance.tier.notVerified') }) : '—',
              },
              { id: 'level', label: t('buyer.finance.tier.level'), value: p?.tier ?? '—' },
              { id: 'window', label: t('buyer.finance.tier.window'), value: p ? t('buyer.finance.tier.windowValue', { hours: p.paymentWindowHours }) : '—' },
            ]}
          />
          <InfoNote icon={CircleHelp} className='mt-3'>
            {t('buyer.finance.tier.hint')}
          </InfoNote>
          <Button variant='link' size='sm' className='mt-2 h-auto px-0' aria-expanded={explain} onClick={() => setExplain((v) => !v)}>
            {explain ? t('buyer.finance.tier.explainHide') : t('buyer.finance.tier.explain')}
            <ChevronDown aria-hidden className={cn('transition-transform', explain && 'rotate-180')} />
          </Button>
          {explain ? (
            <ul className='type-caption mt-2 flex flex-col gap-1.5 text-muted-foreground'>
              {(['A', 'B', 'C', 'D'] as const).map((tier) => (
                <li key={tier} className={cn(p?.tier === tier && 'font-medium text-foreground')}>
                  {t(`buyer.finance.tier.levels.${tier}`)}
                </li>
              ))}
            </ul>
          ) : null}
        </Section>
      </div>
      <DeferredPaymentsSection />
      {pay.element}
    </DashboardPage>
  );
}
