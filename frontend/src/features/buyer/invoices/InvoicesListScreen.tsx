import { useNavigate } from '@tanstack/react-router';
import type { RowSelectionState } from '@tanstack/react-table';
import {
  AlarmClock,
  Banknote,
  CircleCheck,
  CircleDot,
  CreditCard,
  Download,
  FileDiff,
  ListFilter,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useInvoicePdf } from '@/api/billing/invoice-pdf';
import { toGrosze } from '@/api/catalog/offers-pricing';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { useBuyerInvoicesQuery } from '@/api/orders/buyer-docs-queries';
import type { BuyerInvoice, BuyerInvoiceKind } from '@/api/orders/buyer-docs-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, type RowAction } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar } from '@/components/data/FilterBar';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { EmptyState } from '@/components/feedback/EmptyState';
import { toast } from '@/components/overlays/toast';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { statusCodes } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { downloadCsv } from '@/lib/csv';
import { daysSince, EMPTY_VALUE, formatDate, formatMoney } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { isOpenInvoice, usePayOrderDialog } from './shared';

const PAGE_SIZE = 20;
const KINDS: BuyerInvoiceKind[] = ['GOODS', 'TRANSPORT', 'CORRECTION'];
const sum = (list: BuyerInvoice[], pick: (i: BuyerInvoice) => string) => (list.reduce((s, i) => s + toGrosze(pick(i)), 0) / 100).toFixed(2);

/**
 * SCR-109 Faktury (Figma 93:9302; E1 131:12161). Invoices follow the purchase-order store (paid orders → paid
 * invoices, FK corrections from resolved disputes). 84: .01 row → SCR-110, .02 Opłać → DLG-108, .03 PDF → DLG-010,
 * .04 status / kind filter; "Opłać zaznaczone" pays the selected invoices of one order.
 */
export function InvoicesListScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useBuyerInvoicesQuery();
  const pay = usePayOrderDialog();
  const [search, setSearch] = React.useState('');
  const [status, setStatus] = React.useState('');
  const [kind, setKind] = React.useState('');
  const [issuer, setIssuer] = React.useState('');
  const [view, setView] = React.useState<'all' | 'toPay'>('all');
  const [page, setPage] = React.useState(1);
  const [selection, setSelection] = React.useState<RowSelectionState>({});
  const [pdf, setPdf] = React.useState<BuyerInvoice | null>(null);
  const pdfFile = useInvoicePdf(pdf?.number);

  const invoices = React.useMemo(() => query.data ?? [], [query.data]);
  const issuers = React.useMemo(() => [...new Set(invoices.map((i) => i.issuer.name))].sort(), [invoices]);
  const rows = React.useMemo(() => {
    const q = search.trim().toLowerCase();
    return invoices.filter(
      (i) =>
        (!q || `${i.number} ${i.orderNumber}`.toLowerCase().includes(q)) &&
        (!status || i.status === status) &&
        (!kind || i.kind === kind) &&
        (!issuer || i.issuer.name === issuer) &&
        (view === 'all' || isOpenInvoice(i))
    );
  }, [invoices, search, status, kind, issuer, view]);
  const reset = <T,>(set: (v: T) => void) => (v: T) => (set(v), setPage(1));

  const open = (i: BuyerInvoice) => navigate({ to: '/buyer/invoices/$invoiceId', params: { invoiceId: i.id } });

  const columns = React.useMemo<DataTableColumn<BuyerInvoice>[]>(
    () => [
      {
        id: 'number',
        header: t('buyer.invoiceList.table.number'),
        enableHiding: false,
        meta: { label: t('buyer.invoiceList.table.number'), mobile: 'title', width: '190px' },
        cell: ({ row }) => (
          <span className='flex min-w-0 flex-col'>
            <span className='type-mono truncate text-foreground'>{row.original.number}</span>
            <span className='type-caption truncate font-mono text-muted-foreground'>{row.original.orderNumber}</span>
          </span>
        ),
      },
      {
        id: 'issuer',
        header: t('buyer.invoiceList.table.issuer'),
        meta: { label: t('buyer.invoiceList.table.issuer'), mobile: 'subtitle' },
        cell: ({ row }) => (
          <span className='flex min-w-0 flex-col'>
            <span className='block truncate'>{row.original.issuer.name}</span>
            <span className='type-caption truncate text-muted-foreground'>{t(`buyer.invoiceList.kinds.${row.original.kind}`)}</span>
          </span>
        ),
      },
      { id: 'gross', header: t('buyer.invoiceList.table.gross'), meta: { label: t('buyer.invoiceList.table.gross'), type: 'number', width: '120px' }, cell: ({ row }) => formatMoney(row.original.gross) },
      {
        id: 'paid',
        header: t('buyer.invoiceList.table.paid'),
        meta: { label: t('buyer.invoiceList.table.paid'), type: 'number', width: '120px' },
        cell: ({ row }) => (row.original.kind === 'CORRECTION' ? EMPTY_VALUE : formatMoney(row.original.paid)),
      },
      {
        id: 'balance',
        header: t('buyer.invoiceList.table.balance'),
        meta: { label: t('buyer.invoiceList.table.balance'), type: 'number', width: '120px' },
        cell: ({ row }) => (row.original.kind === 'CORRECTION' ? EMPTY_VALUE : formatMoney(row.original.balance)),
      },
      {
        id: 'due',
        header: t('buyer.invoiceList.table.due'),
        meta: { label: t('buyer.invoiceList.table.due'), width: '110px', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) => (row.original.dueAt ? formatDate(row.original.dueAt) : EMPTY_VALUE),
      },
      {
        id: 'status',
        header: t('buyer.invoiceList.table.status'),
        meta: { label: t('buyer.invoiceList.table.status'), type: 'status', width: '170px', mobile: 'trailing' },
        cell: ({ row }) => <StatusChip machine='invoice' status={row.original.status} />,
      },
      {
        id: 'actions',
        header: '',
        enableHiding: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => {
          const i = row.original;
          const actions: RowAction[] = [{ label: t('buyer.invoiceList.actions.open'), onSelect: () => open(i) }];
          if (i.payable) actions.push({ label: t('buyer.invoiceList.actions.pay'), icon: CreditCard, onSelect: () => pay.open(i.orderId) });
          if (isOpenInvoice(i))
            actions.push({ label: t('buyer.invoiceList.actions.transfer'), onSelect: () => navigate({ to: '/buyer/invoices/$invoiceId', params: { invoiceId: i.id }, search: { dialog: 'DLG-109' } }) });
          actions.push({ label: t('buyer.invoiceList.actions.pdf'), icon: Download, onSelect: () => setPdf(i) });
          actions.push({ label: t('buyer.invoiceList.actions.order'), separated: true, onSelect: () => navigate({ to: '/buyer/orders/$orderId', params: { orderId: i.orderId } }) });
          return <ActionsCell actions={actions} />;
        },
      },
    ],
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [t, pay.open]
  );

  const paySelected = () => {
    const chosen = invoices.filter((i) => selection[i.id]);
    if (!chosen.length) return toast.info(t('buyer.invoiceList.selectFirst'));
    const orderIds = new Set(chosen.map((i) => i.orderId));
    if (orderIds.size > 1) return toast.error(t('buyer.invoiceList.oneOrder'), { description: t('buyer.invoiceList.oneOrderText') });
    if (!chosen.some((i) => i.payable)) return toast.error(t('buyer.invoiceList.notPayable'), { description: t('buyer.errors.INVOICE_NOT_PAYABLE.description') });
    pay.open(chosen[0]!.orderId);
  };

  const exportCsv = () => {
    toast.info(t('buyer.invoiceList.downloading'), { duration: 3000 });
    downloadCsv(
      `${t('buyer.invoiceList.csvFile')}.csv`,
      [t('buyer.invoiceList.table.number'), t('buyer.invoiceList.table.kind'), t('buyer.invoiceList.table.order'), t('buyer.invoiceList.table.issuer'), t('buyer.invoiceList.table.gross'), t('buyer.invoiceList.table.paid'), t('buyer.invoiceList.table.balance'), t('buyer.invoiceList.table.due'), t('buyer.invoiceList.table.status')],
      rows.map((i) => [i.number, t(`buyer.invoiceList.kinds.${i.kind}`), i.orderNumber, i.issuer.name, i.gross.replace('.', ','), i.paid.replace('.', ','), i.balance.replace('.', ','), i.dueAt ? formatDate(i.dueAt) : '', t(`status.invoice.${i.status}`)])
    );
  };

  // KPIs (Figma 93:9302): to pay, overdue, paid this month, corrections.
  const openInv = invoices.filter(isOpenInvoice);
  const overdue = openInv.filter((i) => i.status === 'OVERDUE');
  const oldestOverdue = overdue.reduce((d, i) => Math.max(d, i.dueAt ? daysSince(i.dueAt) : 0), 0);
  const now = new Date();
  const thisMonth = (iso: string) => iso.slice(0, 7) === now.toISOString().slice(0, 7);
  const paymentsThisMonth = invoices.flatMap((i) => i.payments).filter((p) => thisMonth(p.at));
  const corrections = invoices.filter((i) => i.kind === 'CORRECTION');
  const hasData = invoices.length > 0;

  return (
    <>
      <ListPage
        header={{
          title: t('buyer.invoiceList.title'),
          subtitle: t('buyer.invoiceList.subtitle'),
          actions: (
            <>
              <Button variant='outline' onClick={exportCsv} disabled={!rows.length}>
                <Download aria-hidden />
                {t('buyer.invoiceList.exportCsv')}
              </Button>
              <Button onClick={paySelected}>
                <CreditCard aria-hidden />
                {t('buyer.invoiceList.paySelected')}
              </Button>
            </>
          ),
        }}
        above={
          hasData || query.isLoading ? (
            <KpiGrid label={t('buyer.invoiceList.kpi.label')}>
              <KpiCard
                label={t('buyer.invoiceList.kpi.toPay')}
                icon={Banknote}
                loading={query.isLoading}
                value={formatMoney(sum(openInv, (i) => i.balance))}
                delta={{ value: '', direction: 'up' }}
                comparison={t('buyer.invoiceList.kpi.invoices', { count: openInv.length })}
              />
              <KpiCard
                label={t('buyer.invoiceList.kpi.overdue')}
                icon={AlarmClock}
                loading={query.isLoading}
                value={formatMoney(sum(overdue, (i) => i.balance))}
                delta={overdue.length ? { value: t('buyer.invoiceList.kpi.invoices', { count: overdue.length }), direction: 'down', positive: false } : { value: '', direction: 'up' }}
                comparison={overdue.length ? t('buyer.invoiceList.kpi.overdueSince', { days: oldestOverdue }) : t('buyer.invoiceList.kpi.noneOverdue')}
              />
              <KpiCard
                label={t('buyer.invoiceList.kpi.paidIn', { month: t(`buyer.invoiceList.kpi.monthsIn.${now.getMonth() + 1}`) })}
                icon={CircleCheck}
                loading={query.isLoading}
                value={formatMoney((paymentsThisMonth.reduce((s, p) => s + toGrosze(p.amount), 0) / 100).toFixed(2))}
                delta={{ value: '', direction: 'up' }}
                comparison={t('buyer.invoiceList.kpi.payments', { count: paymentsThisMonth.length })}
              />
              <KpiCard
                label={t('buyer.invoiceList.kpi.corrections')}
                icon={FileDiff}
                loading={query.isLoading}
                value={formatMoney(sum(corrections, (i) => i.gross))}
                delta={{ value: '', direction: 'up' }}
                comparison={t('buyer.invoiceList.kpi.documents', { count: corrections.length })}
              />
            </KpiGrid>
          ) : null
        }
        table={{
          label: t('buyer.invoiceList.table.label'),
          columns,
          data: rows.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE),
          getRowId: (i) => i.id,
          selectable: true,
          rowSelection: selection,
          onRowSelectionChange: setSelection,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: (i) => void open(i),
          toolbar: (table) => (
            <FilterBar
              search={{ value: search, onChange: reset(setSearch), placeholder: t('buyer.invoiceList.search') }}
              filters={
                <>
                  <FacetMenu
                    icon={CircleDot}
                    label={t('buyer.invoiceList.filters.status')}
                    allLabel={t('buyer.invoiceList.filters.all')}
                    options={statusCodes('invoice').map((s) => ({ value: s, label: t(`status.invoice.${s}`) }))}
                    value={status}
                    onValueChange={reset(setStatus)}
                    renderTriggerLabel={(o) => t('buyer.invoiceList.filters.statusValue', { value: o?.label ?? t('buyer.invoiceList.filters.allLower') })}
                  />
                  <FacetMenu
                    icon={CircleDot}
                    label={t('buyer.invoiceList.filters.kind')}
                    allLabel={t('buyer.invoiceList.filters.all')}
                    options={KINDS.map((k) => ({ value: k, label: t(`buyer.invoiceList.kinds.${k}`) }))}
                    value={kind}
                    onValueChange={reset(setKind)}
                    renderTriggerLabel={(o) => t('buyer.invoiceList.filters.kindValue', { value: o?.label ?? t('buyer.invoiceList.filters.allLower') })}
                  />
                  <FacetMenu
                    icon={CircleDot}
                    label={t('buyer.invoiceList.filters.issuer')}
                    allLabel={t('buyer.invoiceList.filters.all')}
                    options={issuers.map((s) => ({ value: s, label: s }))}
                    value={issuer}
                    onValueChange={reset(setIssuer)}
                    renderTriggerLabel={(o) => (o ? t('buyer.invoiceList.filters.issuerValue', { value: o.label }) : t('buyer.invoiceList.filters.issuer'))}
                  />
                </>
              }
              trailing={
                <>
                  <FacetMenu
                    variant='ghost'
                    align='end'
                    icon={ListFilter}
                    label={t('buyer.invoiceList.filters.view')}
                    options={[
                      { value: 'all', label: t('buyer.invoiceList.filters.viewAll') },
                      { value: 'toPay', label: t('buyer.invoiceList.filters.viewToPay') },
                    ]}
                    value={view}
                    onValueChange={(v) => reset(setView)((v || 'all') as 'all' | 'toPay')}
                    renderTriggerLabel={(o) => t('buyer.invoiceList.filters.viewValue', { value: o?.label ?? t('buyer.invoiceList.filters.viewAll') })}
                  />
                  <DataTableColumnsMenu table={table} />
                </>
              }
            />
          ),
          empty: hasData ? (
            <EmptyState size='inline' title={t('buyer.invoiceList.emptyFiltered')} />
          ) : (
            <EmptyState size='page' title={t('buyer.invoiceList.empty')} description={t('buyer.invoiceList.emptyText')} />
          ),
        }}
        pagination={rows.length > PAGE_SIZE ? { page, pageSize: PAGE_SIZE, total: rows.length, onPageChange: setPage, itemLabel: t('buyer.invoiceList.itemLabel') } : undefined}
      />
      {pay.element}
      <PdfViewerDialog
        open={Boolean(pdf)}
        onOpenChange={(o) => !o && setPdf(null)}
        documentNumber={pdf?.number ?? ''}
        documentType={pdf?.kind === 'CORRECTION' ? t('buyer.invoice.correctionType') : t('buyer.invoice.documentType')}
        date={pdf ? formatDate(pdf.issuedAt) : undefined}
        src={pdfFile.src}
        loading={pdfFile.loading}
        error={pdfFile.error}
        onDownload={fixturesEnabled() ? () => toast.info(t('buyer.invoice.downloading'), { duration: 3000 }) : undefined}
      />
    </>
  );
}
