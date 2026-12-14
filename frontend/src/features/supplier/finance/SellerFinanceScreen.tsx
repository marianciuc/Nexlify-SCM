import { Link } from '@tanstack/react-router';
import {
  Banknote,
  CalendarDays,
  CircleCheck,
  CircleX,
  CreditCard,
  Download,
  Eye,
  Lock,
  Percent,
  ReceiptText,
  TrendingUp,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useAgreementsQuery, type AgreementView } from '@/api/billing/financing';
import { useInvoicePdf } from '@/api/billing/invoice-pdf';
import {
  useSellerFinanceQuery,
  type SellerInvoice,
  type SellerPayment,
  type SellerPayout,
} from '@/api/billing/seller-finance';
import { toGrosze } from '@/api/catalog/offers-pricing';
import { fixturesEnabled } from '@/api/fixtures-mode';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, type RowAction } from '@/components/data/DataTableCells';
import { KpiCard } from '@/components/data/KpiCard';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote } from '@/components/feedback/Notice';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Tabs, TabsCount, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { downloadCsv } from '@/lib/csv';
import { EMPTY_VALUE, formatDate, formatMoney, formatWeekdayDate } from '@/lib/format';
import { DashboardPage } from '@/patterns/DashboardPage';

import { pct, ReportsNav } from '../common/sales';

import { RegisterTransferDialog } from './RegisterTransferDialog';

type Tab = 'invoices' | 'payments' | 'payouts' | 'financing';
const signed = (v: string) => (toGrosze(v) > 0 ? `+${formatMoney(v)}` : formatMoney(v));

/** SCR-226 Finanse sprzedawcy. 84: .01 → DLG-214, .02 Faktura → DLG-010, .03 Eksport CSV. */
export function SellerFinanceScreen() {
  const { t } = useTranslation();
  const query = useSellerFinanceQuery();
  const agreements = useAgreementsQuery('seller');
  const transfer = useUrlDialog('DLG-214');
  const [tab, setTab] = React.useState<Tab>('invoices');
  const [preselect, setPreselect] = React.useState<string | null>(null);
  const [doc, setDoc] = React.useState<SellerInvoice | null>(null);
  const docFile = useInvoicePdf(doc?.number);
  const finance = query.data;

  const openTransfer = React.useCallback(
    (invoiceId: string | null) => {
      setPreselect(invoiceId);
      transfer.openDialog();
    },
    [transfer],
  );

  const invoiceColumns = React.useMemo<DataTableColumn<SellerInvoice>[]>(
    () => [
      {
        id: 'number',
        header: t('supplier.sales.finance.invoices.number'),
        meta: { label: t('supplier.sales.finance.invoices.number'), mobile: 'title', width: '200px' },
        cell: ({ row }) => (
          <span className='flex flex-col'>
            <span className='type-mono'>{row.original.number}</span>
            {row.original.orderNumber ? <span className='type-caption text-muted-foreground'>{row.original.orderNumber}</span> : null}
          </span>
        ),
      },
      { id: 'buyer', header: t('supplier.sales.finance.invoices.buyer'), meta: { label: t('supplier.sales.finance.invoices.buyer'), mobile: 'subtitle' }, cell: ({ row }) => row.original.buyer },
      { id: 'gross', header: t('supplier.sales.finance.invoices.gross'), meta: { label: t('supplier.sales.finance.invoices.gross'), type: 'number', width: '120px' }, cell: ({ row }) => formatMoney(row.original.gross) },
      {
        id: 'paid',
        header: t('supplier.sales.finance.invoices.paid'),
        meta: { label: t('supplier.sales.finance.invoices.paid'), type: 'number', width: '120px' },
        cell: ({ row }) => (row.original.kind === 'CORRECTION' ? EMPTY_VALUE : formatMoney(row.original.paid)),
      },
      {
        id: 'method',
        header: t('supplier.sales.finance.invoices.method'),
        meta: { label: t('supplier.sales.finance.invoices.method'), width: '130px', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) => t(`supplier.sales.finance.methods.${row.original.method}`),
      },
      {
        id: 'commission',
        header: t('supplier.sales.finance.invoices.commission'),
        meta: { label: t('supplier.sales.finance.invoices.commission'), type: 'number', width: '110px' },
        cell: ({ row }) => (row.original.commission ? signed(row.original.commission) : EMPTY_VALUE),
      },
      {
        id: 'status',
        header: t('supplier.sales.finance.invoices.status'),
        meta: { label: t('supplier.sales.finance.invoices.status'), width: '130px', mobile: 'trailing', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) => <StatusChip machine='sellerInvoice' status={row.original.status} />,
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => {
          const inv = row.original;
          const actions: RowAction[] = [{ label: t('supplier.sales.finance.invoices.show'), icon: Eye, onSelect: () => setDoc(inv) }];
          if (inv.kind === 'GOODS' && toGrosze(inv.balance) > 0) {
            actions.push({ label: t('supplier.sales.finance.register'), icon: Banknote, onSelect: () => openTransfer(inv.id) });
          }
          return <ActionsCell label={t('supplier.sales.common.more')} actions={actions} />;
        },
      },
    ],
    [t, openTransfer],
  );

  const paymentColumns = React.useMemo<DataTableColumn<SellerPayment>[]>(
    () => [
      { id: 'date', header: t('supplier.sales.finance.payments.date'), meta: { label: t('supplier.sales.finance.payments.date'), width: '120px', mobile: 'subtitle' }, cell: ({ row }) => formatDate(row.original.bookedAt) },
      { id: 'invoice', header: t('supplier.sales.finance.payments.invoice'), meta: { label: t('supplier.sales.finance.payments.invoice'), type: 'mono', width: '190px', mobile: 'title' }, cell: ({ row }) => row.original.invoiceNumber || EMPTY_VALUE },
      { id: 'buyer', header: t('supplier.sales.finance.invoices.buyer'), meta: { label: t('supplier.sales.finance.invoices.buyer') }, cell: ({ row }) => row.original.buyer },
      { id: 'method', header: t('supplier.sales.finance.invoices.method'), meta: { label: t('supplier.sales.finance.invoices.method'), width: '130px' }, cell: ({ row }) => t(`supplier.sales.finance.methods.${row.original.method}`) },
      { id: 'reference', header: t('supplier.sales.finance.payments.reference'), meta: { label: t('supplier.sales.finance.payments.reference'), width: '190px' }, cell: ({ row }) => row.original.reference },
      { id: 'amount', header: t('supplier.sales.finance.payments.amount'), meta: { label: t('supplier.sales.finance.payments.amount'), type: 'number', width: '130px', mobile: 'trailing' }, cell: ({ row }) => <span className='type-body-strong'>{formatMoney(row.original.amount)}</span> },
    ],
    [t],
  );

  const payoutColumns = React.useMemo<DataTableColumn<SellerPayout>[]>(
    () => [
      { id: 'date', header: t('supplier.sales.finance.payouts.date'), meta: { label: t('supplier.sales.finance.payouts.date'), mobile: 'title' }, cell: ({ row }) => formatWeekdayDate(row.original.date) },
      {
        id: 'source',
        header: t('supplier.sales.finance.payouts.source'),
        meta: { label: t('supplier.sales.finance.payouts.source'), width: '240px', mobile: 'subtitle' },
        cell: ({ row }) => <span data-testid='payout-source'>{t(`supplier.sales.finance.payouts.sources.${row.original.source}`)}</span>,
      },
      {
        id: 'order',
        header: t('supplier.sales.finance.payouts.order'),
        meta: { label: t('supplier.sales.finance.payouts.order'), type: 'mono', width: '170px' },
        cell: ({ row }) => row.original.orderNumber ?? EMPTY_VALUE,
      },
      { id: 'invoices', header: t('supplier.sales.finance.payouts.invoices'), meta: { label: t('supplier.sales.finance.payouts.invoices'), type: 'number', width: '100px' }, cell: ({ row }) => row.original.invoices },
      {
        id: 'status',
        header: t('supplier.sales.finance.invoices.status'),
        meta: { label: t('supplier.sales.finance.invoices.status'), width: '150px', mobile: 'trailing', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) =>
          row.original.status === 'PAID' ? (
            <StatusChip tone='success' icon={CircleCheck} label={t('supplier.sales.finance.payouts.paid')} />
          ) : row.original.status === 'FAILED' ? (
            <StatusChip tone='danger' icon={CircleX} label={t('supplier.sales.finance.payouts.failed')} />
          ) : (
            <StatusChip tone='info' icon={CalendarDays} label={t('supplier.sales.finance.payouts.planned')} />
          ),
      },
      { id: 'amount', header: t('supplier.sales.finance.payments.amount'), meta: { label: t('supplier.sales.finance.payments.amount'), type: 'number', width: '140px' }, cell: ({ row }) => <span className='type-body-strong'>{formatMoney(row.original.amount)}</span> },
    ],
    [t],
  );

  const financingColumns = React.useMemo<DataTableColumn<AgreementView>[]>(
    () => [
      { id: 'order', header: t('supplier.sales.finance.deferred.order'), meta: { label: t('supplier.sales.finance.deferred.order'), type: 'mono', width: '170px', mobile: 'title' }, cell: ({ row }) => row.original.orderNumber },
      { id: 'buyer', header: t('supplier.sales.finance.invoices.buyer'), meta: { label: t('supplier.sales.finance.invoices.buyer'), mobile: 'subtitle' }, cell: ({ row }) => row.original.buyer },
      { id: 'term', header: t('supplier.sales.finance.deferred.term'), meta: { label: t('supplier.sales.finance.deferred.term'), type: 'number', width: '110px' }, cell: ({ row }) => t('supplier.sales.finance.deferred.days', { count: row.original.termDays }) },
      { id: 'due', header: t('supplier.sales.finance.deferred.due'), meta: { label: t('supplier.sales.finance.deferred.due'), width: '120px' }, cell: ({ row }) => formatDate(row.original.dueAt) },
      { id: 'payout', header: t('supplier.sales.finance.deferred.payout'), meta: { label: t('supplier.sales.finance.deferred.payout'), type: 'number', width: '140px' }, cell: ({ row }) => <span className='type-body-strong'>{formatMoney(row.original.sellerPayout)}</span> },
      {
        id: 'status',
        header: t('supplier.sales.finance.invoices.status'),
        meta: { label: t('supplier.sales.finance.invoices.status'), width: '150px', mobile: 'trailing', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) => (
          <StatusChip
            tone={row.original.status === 'REPAID' ? 'success' : row.original.status === 'OVERDUE' ? 'danger' : 'info'}
            label={t(`supplier.sales.finance.deferred.status.${row.original.status}`)}
          />
        ),
      },
    ],
    [t],
  );

  const exportCsv = () => {
    if (!finance) return;
    toast.info(t('supplier.sales.orders.downloading'));
    downloadCsv(
      'finanse-faktury.csv',
      ['Faktura', 'Zamówienie', 'Kupujący', 'Brutto', 'Zapłacono', 'Metoda', 'Prowizja', 'Status'],
      finance.invoices.map((i) => [i.number, i.orderNumber ?? '', i.buyer, i.gross, i.paid, t(`supplier.sales.finance.methods.${i.method}`), i.commission ?? '', t(`status.sellerInvoice.${i.status}`)].map((v) => String(v).replace(/^(-?\d+)\.(\d{2})$/, '$1,$2'))),
    );
  };

  const loading = query.isLoading;
  const empty = finance ? finance.invoices.length === 0 : false;
  const commissionPct = finance && toGrosze(finance.inflowMonth) > 0 ? (Math.abs(toGrosze(finance.commissionMonth)) / toGrosze(finance.inflowMonth)) * 100 : null;

  return (
    <>
      <DashboardPage
        header={{
          title: t('supplier.sales.finance.title'),
          subtitle: t('supplier.sales.finance.subtitle'),
          actions: (
            <>
              <Link to='/supplier/payments' data-testid='finance-payments-link' className={buttonVariants({ variant: 'outline' })}>
                <CreditCard aria-hidden />
                {t('supplier.sales.finance.paymentsLink')}
              </Link>
              <Button variant='outline' onClick={exportCsv} disabled={empty || !finance}>
                <Download aria-hidden />
                {t('supplier.sales.orders.export')}
              </Button>
              <Button onClick={() => openTransfer(null)} disabled={empty}>
                <Banknote aria-hidden />
                {t('supplier.sales.finance.register')}
              </Button>
            </>
          ),
        }}
        above={<ReportsNav />}
        kpiLabel={t('supplier.sales.finance.kpi.label')}
        kpis={
          empty ? undefined : (
            <>
              <KpiCard
                label={t('supplier.sales.finance.kpi.receivables')}
                icon={ReceiptText}
                loading={loading}
                error={query.isError}
                onRetry={() => void query.refetch()}
                value={finance ? formatMoney(finance.receivables) : undefined}
                delta={{ value: '', direction: 'up' }}
                comparison={finance ? t('supplier.sales.finance.kpi.invoices', { count: finance.receivablesCount }) : undefined}
              />
              <KpiCard
                label={t('supplier.sales.finance.kpi.inflow')}
                icon={TrendingUp}
                loading={loading}
                error={query.isError}
                value={finance ? formatMoney(finance.inflowMonth) : undefined}
                delta={finance ? { value: `+${finance.inflowDeltaPct}\u00a0%`, direction: 'up' } : undefined}
                comparison={t('supplier.sales.finance.kpi.vsPrevious')}
              />
              <KpiCard
                label={t('supplier.sales.finance.kpi.commission')}
                icon={Percent}
                loading={loading}
                error={query.isError}
                value={finance ? formatMoney(finance.commissionMonth) : undefined}
                delta={{ value: commissionPct !== null ? pct(commissionPct) : '', direction: 'up', positive: true }}
                comparison={t('supplier.sales.finance.kpi.ofInflow')}
              />
              <KpiCard
                label={t('supplier.sales.finance.kpi.payout')}
                icon={CalendarDays}
                loading={loading}
                error={query.isError}
                value={finance?.nextPayout ? formatMoney(finance.nextPayout.amount) : null}
                delta={{ value: '', direction: 'up' }}
                comparison={finance?.nextPayout ? formatWeekdayDate(finance.nextPayout.date) : undefined}
              />
            </>
          )
        }
      >
        {empty ? (
          <EmptyState size='page' title={t('supplier.sales.finance.empty')} description={t('supplier.sales.finance.emptyText')} />
        ) : (
          <div className='flex min-w-0 flex-col gap-4'>
            <Tabs value={tab} onValueChange={(v) => setTab(v as Tab)}>
              <TabsList variant='line' aria-label={t('supplier.sales.finance.tabs.label')}>
                <TabsTrigger value='invoices'>
                  {t('supplier.sales.finance.tabs.invoices')}
                  {finance ? <TabsCount>{finance.invoices.length}</TabsCount> : null}
                </TabsTrigger>
                <TabsTrigger value='payments'>{t('supplier.sales.finance.tabs.payments')}</TabsTrigger>
                <TabsTrigger value='payouts'>{t('supplier.sales.finance.tabs.payouts')}</TabsTrigger>
                <TabsTrigger value='financing' data-testid='finance-tab-financing'>
                  {t('supplier.sales.finance.tabs.financing')}
                  {agreements.data?.length ? <TabsCount>{agreements.data.length}</TabsCount> : null}
                </TabsTrigger>
              </TabsList>
            </Tabs>
            {tab === 'invoices' ? (
              <DataTable
                label={t('supplier.sales.finance.tabs.invoices')}
                columns={invoiceColumns}
                data={finance?.invoices ?? []}
                getRowId={(i) => i.id}
                loading={loading}
                error={query.isError ? { onRetry: () => void query.refetch() } : null}
                onRowClick={(i) => setDoc(i)}
              />
            ) : tab === 'payments' ? (
              <DataTable label={t('supplier.sales.finance.tabs.payments')} columns={paymentColumns} data={finance?.payments ?? []} getRowId={(p) => p.id} loading={loading} />
            ) : tab === 'payouts' ? (
              <DataTable label={t('supplier.sales.finance.tabs.payouts')} columns={payoutColumns} data={finance?.payouts ?? []} getRowId={(p) => p.id} loading={loading} />
            ) : (
              <div className='flex flex-col gap-3' data-testid='seller-deferred-list'>
                <InfoNote icon={Lock}>{t('supplier.sales.finance.deferred.note')}</InfoNote>
                <DataTable
                  label={t('supplier.sales.finance.tabs.financing')}
                  columns={financingColumns}
                  data={agreements.data ?? []}
                  getRowId={(a) => a.id}
                  loading={agreements.isLoading}
                  error={agreements.isError ? { onRetry: () => void agreements.refetch() } : null}
                  empty={<EmptyState size='inline' title={t('supplier.sales.finance.deferred.empty')} />}
                />
              </div>
            )}
          </div>
        )}
      </DashboardPage>
      <RegisterTransferDialog open={transfer.open} onOpenChange={transfer.onOpenChange} invoices={finance?.invoices ?? []} initialInvoiceId={preselect} />
      <PdfViewerDialog
        open={Boolean(doc)}
        onOpenChange={(open) => (open ? undefined : setDoc(null))}
        documentNumber={doc?.number ?? ''}
        documentType={t(doc?.kind === 'CORRECTION' ? 'supplier.sales.finance.correctionType' : 'supplier.sales.orderDetail.documents.invoiceType')}
        date={doc ? formatDate(doc.issuedAt) : undefined}
        src={docFile.src}
        loading={docFile.loading}
        error={docFile.error}
        onDownload={fixturesEnabled() ? () => toast.info(t('supplier.sales.orders.downloading'), { duration: 3000 }) : undefined}
      />
    </>
  );
}
