import { createColumnHelper } from '@tanstack/react-table';
import { Check, CircleDot, Copy, Download, FileDiff, FileText, Hourglass, ListFilter } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { COMMISSION_PERIODS, useCommissionAccrualsQuery, type CommissionAccrual, type CommissionStatus } from '@/api/finance';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { downloadCsv } from '@/lib/csv';
import { EMPTY_VALUE, formatDate, formatMoney, intlLocale } from '@/lib/format';
import { ListPage } from '@/patterns';

import { formatRate } from '../common';

export interface CommissionsSearch {
  q?: string;
  period?: string;
  seller?: string;
  status?: string;
  /** Saved view "Do zafakturowania" (accrued, no invoice yet). */
  view?: 'toInvoice';
}

const str = (v: unknown) => (typeof v === 'string' && v ? v : undefined);
export const parseCommissionsSearch = (s: Record<string, unknown>): CommissionsSearch => ({
  q: str(s.q),
  period: str(s.period),
  seller: str(s.seller),
  status: str(s.status),
  view: s.view === 'toInvoice' ? 'toInvoice' : undefined,
});

const STATUS_META: Record<CommissionStatus, { tone: 'success' | 'warning' | 'info'; icon: typeof Check }> = {
  INVOICED: { tone: 'success', icon: Check },
  ACCRUED: { tone: 'warning', icon: Hourglass },
  CORRECTION: { tone: 'info', icon: FileDiff },
};

const periodLabel = (period: string) => {
  const [y, m] = period.split('-').map(Number);
  return new Intl.DateTimeFormat(intlLocale(), { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(Date.UTC(y!, m! - 1, 15)));
};

const column = createColumnHelper<CommissionAccrual>();

/** SCR-602 Naliczenia prowizji (Figma 109:1461): accruals per seller/order, COMMISSION invoices; E "Brak naliczeń". */
export function CommissionsScreen({ search, onSearch }: { search: CommissionsSearch; onSearch: (patch: Partial<CommissionsSearch>) => void }) {
  const { t } = useTranslation();
  const query = useCommissionAccrualsQuery();
  const viewer = useUrlDialog('DLG-010');
  const [invoiceRow, setInvoiceRow] = React.useState<CommissionAccrual | null>(null);
  const period = search.period ?? COMMISSION_PERIODS[0];

  const all = React.useMemo(() => query.data ?? [], [query.data]);
  const sellers = React.useMemo(() => [...new Set(all.map((a) => a.sellerName))].sort(), [all]);
  const rows = React.useMemo(() => {
    const q = search.q?.trim().toLowerCase();
    return all.filter(
      (a) =>
        a.period === period &&
        (!search.seller || a.sellerName === search.seller) &&
        (!search.status || a.status === search.status) &&
        (search.view !== 'toInvoice' || a.status === 'ACCRUED') &&
        (!q || [a.orderNumber, a.sellerName, a.invoiceNumber ?? ''].some((v) => v.toLowerCase().includes(q)))
    );
  }, [all, period, search.q, search.seller, search.status, search.view]);

  const openInvoice = React.useCallback(
    (row: CommissionAccrual) => {
      if (!row.invoiceNumber) return;
      setInvoiceRow(row);
      viewer.openDialog();
    },
    [viewer]
  );

  const columns = React.useMemo<DataTableColumn<CommissionAccrual>[]>(
    () => [
      column.accessor('orderNumber', {
        header: t('finance.commissions.columns.order'),
        cell: (info) => <MonoCell>{info.getValue()}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '170px', mobile: 'title', label: t('finance.commissions.columns.order') },
      }),
      column.accessor('sellerName', {
        header: t('finance.commissions.columns.seller'),
        cell: (info) => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'subtitle', label: t('finance.commissions.columns.seller') },
      }),
      column.accessor('orderNet', {
        header: t('finance.commissions.columns.orderNet'),
        cell: (info) => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '130px', label: t('finance.commissions.columns.orderNet') },
      }),
      column.accessor('rate', {
        header: t('finance.commissions.columns.rate'),
        cell: (info) => <NumberCell>{formatRate(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '80px', label: t('finance.commissions.columns.rate') },
      }),
      column.accessor('commission', {
        header: t('finance.commissions.columns.commission'),
        cell: (info) => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '110px', label: t('finance.commissions.columns.commission') },
      }),
      column.accessor('invoiceNumber', {
        header: t('finance.commissions.columns.invoice'),
        cell: (info) => <MonoCell>{info.getValue() ?? EMPTY_VALUE}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '180px', label: t('finance.commissions.columns.invoice') },
      }),
      column.accessor('status', {
        header: t('finance.commissions.columns.status'),
        cell: (info) => {
          const status: CommissionStatus = info.getValue();
          const meta = STATUS_META[status];
          return <StatusChip tone={meta.tone} icon={meta.icon} label={t(`finance.commissions.statusLabel.${status}`)} />;
        },
        enableSorting: false,
        meta: { type: 'status', width: '150px', mobile: 'trailing', label: t('finance.commissions.columns.status') },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('finance.common.rowActions')}</span>,
        cell: (info) => (
          <ActionsCell
            actions={[
              ...(info.row.original.invoiceNumber
                ? [{ label: t('finance.commissions.openInvoice'), icon: FileText, onSelect: () => openInvoice(info.row.original) }]
                : []),
              {
                label: t('finance.commissions.openOrder'),
                icon: Copy,
                onSelect: () => {
                  void navigator.clipboard?.writeText(info.row.original.orderNumber);
                  toast.success(t('finance.commissions.copied'));
                },
              },
            ]}
          />
        ),
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('finance.common.rowActions') },
      }),
    ],
    [openInvoice, t]
  );

  const filtered = Boolean(search.q || search.seller || search.status || search.view);
  const exportCsv = () => {
    toast.info(t('finance.common.downloading'));
    downloadCsv(
      `${t('finance.commissions.csvFile')}-${period}`,
      (['order', 'seller', 'orderNet', 'rate', 'commission', 'invoice', 'status'] as const).map((k) => t(`finance.commissions.columns.${k}`)),
      rows.map((r) => [r.orderNumber, r.sellerName, r.orderNet, r.rate, r.commission, r.invoiceNumber ?? '', t(`finance.commissions.statusLabel.${r.status}`)])
    );
  };

  return (
    <>
      <ListPage
        header={{
          title: t('finance.commissions.title'),
          subtitle: t('finance.commissions.subtitle'),
          actions: (
            <Button variant='outline' disabled={rows.length === 0} onClick={exportCsv}>
              <Download aria-hidden />
              {t('finance.common.exportCsv')}
            </Button>
          ),
        }}
        table={{
          label: t('finance.commissions.tableLabel'),
          columns,
          data: rows,
          getRowId: (r) => r.id,
          loading: query.isLoading,
          error: query.isError ? { title: t('finance.common.loadError'), onRetry: () => void query.refetch() } : null,
          onRowClick: (row) => openInvoice(row),
          empty: filtered ? (
            <EmptyState
              size='inline'
              title={t('finance.common.filteredEmptyTitle')}
              description={t('finance.common.filteredEmptyDescription')}
              actions={
                <Button variant='outline' size='sm' onClick={() => onSearch({ q: undefined, seller: undefined, status: undefined, view: undefined })}>
                  {t('finance.common.clearFilters')}
                </Button>
              }
            />
          ) : (
            <EmptyState size='page' title={t('finance.commissions.empty.title')} />
          ),
          toolbar: (table) => (
            <FilterBar
              search={{ value: search.q ?? '', onChange: (q) => onSearch({ q: q || undefined }), placeholder: t('finance.commissions.searchPlaceholder') }}
              filters={
                <>
                  <FacetMenu
                    icon={CircleDot}
                    label={t('finance.common.period')}
                    renderTriggerLabel={(o) => t('finance.common.periodValue', { period: o?.label ?? periodLabel(period) })}
                    options={COMMISSION_PERIODS.map((p) => ({ value: p, label: periodLabel(p) }))}
                    value={period}
                    onValueChange={(p) => onSearch({ period: p && p !== COMMISSION_PERIODS[0] ? p : undefined })}
                  />
                  <FacetMenu
                    icon={CircleDot}
                    label={t('finance.commissions.seller')}
                    renderTriggerLabel={(o) => (o ? `${t('finance.commissions.seller')}: ${String(o.label)}` : t('finance.commissions.seller'))}
                    allLabel={t('finance.common.all')}
                    options={sellers.map((s) => ({ value: s, label: s }))}
                    value={search.seller ?? ''}
                    onValueChange={(seller) => onSearch({ seller: seller || undefined })}
                  />
                  <FacetMenu
                    icon={CircleDot}
                    label={t('finance.commissions.status')}
                    renderTriggerLabel={(o) => (o ? `${t('finance.commissions.status')}: ${String(o.label)}` : t('finance.commissions.status'))}
                    allLabel={t('finance.common.all')}
                    options={(['ACCRUED', 'INVOICED', 'CORRECTION'] as const).map((s) => ({ value: s, label: t(`finance.commissions.statusLabel.${s}`) }))}
                    value={search.status ?? ''}
                    onValueChange={(status) => onSearch({ status: status || undefined })}
                  />
                </>
              }
              trailing={
                <>
                  <FacetMenu
                    variant='ghost'
                    align='end'
                    icon={ListFilter}
                    label={t('finance.common.view')}
                    renderTriggerLabel={(o) => `${t('finance.common.view')}: ${String(o?.label ?? t('finance.common.all'))}`}
                    options={[
                      { value: 'all', label: t('finance.common.all') },
                      { value: 'toInvoice', label: t('finance.commissions.viewToInvoice') },
                    ]}
                    value={search.view ?? 'all'}
                    onValueChange={(view) => onSearch({ view: view === 'toInvoice' ? 'toInvoice' : undefined })}
                  />
                  <DataTableColumnsMenu table={table} />
                </>
              }
            />
          ),
        }}
      />
      {invoiceRow?.invoiceNumber ? (
        <PdfViewerDialog
          open={viewer.open}
          onOpenChange={viewer.onOpenChange}
          documentNumber={invoiceRow.invoiceNumber}
          documentType={t('finance.commissions.invoiceType')}
          date={formatDate(invoiceRow.accruedAt)}
        >
          {/* TODO(api): PDF from svc-billing; fixture preview until then. */}
          <KeyValueList
            items={[
              { label: t('finance.commissions.columns.seller'), value: invoiceRow.sellerName },
              { label: t('finance.commissions.columns.order'), value: invoiceRow.orderNumber, mono: true },
              { label: t('finance.commissions.columns.orderNet'), value: formatMoney(invoiceRow.orderNet) },
              { label: t('finance.commissions.columns.rate'), value: formatRate(invoiceRow.rate) },
              { label: t('finance.commissions.columns.commission'), value: formatMoney(invoiceRow.commission) },
            ]}
          />
        </PdfViewerDialog>
      ) : null}
    </>
  );
}
