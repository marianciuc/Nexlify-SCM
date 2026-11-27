import { Link, useNavigate } from '@tanstack/react-router';
import { CircleDot, CreditCard, FileText } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useInvoicePdf } from '@/api/billing/invoice-pdf';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { isApiError } from '@/api/http';
import { useBuyerInvoiceQuery } from '@/api/orders/buyer-docs-queries';
import type {
  BuyerInvoice,
  BuyerInvoiceCorrection,
  BuyerInvoiceLine,
  BuyerInvoicePayment,
} from '@/api/orders/buyer-docs-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Separator } from '@/components/ui/separator';
import {
  daysSince,
  daysUntil,
  formatDate,
  formatDateTime,
  formatMoney,
  formatNip,
  formatNumber,
  formatQuantity,
} from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';


import { isOpenInvoice, usePayOrderDialog } from './shared';
import { TransferDetailsDialog } from './TransferDetailsDialog';

type LineRow = BuyerInvoiceLine & { no: number };

/**
 * SCR-110 Faktura — szczegóły (Figma 92:8157; S1 partially paid, S2 overdue, S3 corrected, S4 cancelled via
 * `?scenario=partial|overdue|corrected|cancelled`). 84: .01 Opłać (Stripe) → DLG-108, .02 Zapłać przelewem → DLG-109,
 * .03 Podgląd PDF / .04 Korekta → DLG-010, .05 Zamówienie → SCR-108.
 */
export function InvoiceDetailScreen({ invoiceId }: { invoiceId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useBuyerInvoiceQuery(invoiceId);
  const invoice = query.data;
  const transfer = useUrlDialog('DLG-109');
  const pay = usePayOrderDialog();
  const [pdf, setPdf] = React.useState<{ number: string; type: string; date?: string } | null>(null);
  const pdfFile = useInvoicePdf(pdf?.number);

  const back = (
    <BackLink to='/buyer/invoices' variant='link'>{t('buyer.invoice.back')}</BackLink>
  );

  if (!invoice) {
    const notFound = isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: invoiceId, monoTitle: true }}
        state={
          query.isError
            ? {
                type: notFound ? 'notFound' : 'error',
                title: notFound ? t('buyer.invoice.notFound') : undefined,
                onRetry: notFound ? undefined : () => void query.refetch(),
                onBack: () => void navigate({ to: '/buyer/invoices' }),
              }
            : { type: 'loading' }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const open = isOpenInvoice(invoice);
  const documentType = invoice.kind === 'CORRECTION' ? t('buyer.invoice.correctionType') : t('buyer.invoice.documentType');
  const actions = [
    <Button key='pdf' variant='outline' onClick={() => setPdf({ number: invoice.number, type: documentType, date: formatDate(invoice.issuedAt) })}>
      <FileText aria-hidden />
      {t('buyer.invoice.pdf')}
    </Button>,
    open ? (
      <Button key='transfer' variant='outline' onClick={transfer.openDialog}>
        <CircleDot aria-hidden />
        {t('buyer.invoice.transfer')}
      </Button>
    ) : null,
    invoice.payable ? (
      <Button key='pay' onClick={() => pay.open(invoice.orderId)}>
        <CreditCard aria-hidden />
        {t('buyer.invoice.payStripe')}
      </Button>
    ) : null,
  ].filter(Boolean);

  return (
    <DetailPage
      header={{
        eyebrow: back,
        title: invoice.number,
        monoTitle: true,
        status: <StatusChip size='md' machine='invoice' status={invoice.status} />,
        meta: (
          <>
            {t('buyer.invoice.meta', { type: t(`buyer.invoice.types.${invoice.kind}`), issuer: invoice.issuer.name })}{' '}
            <Link to='/buyer/orders/$orderId' params={{ orderId: invoice.orderId }} className='text-primary underline-offset-4 hover:underline'>
              {invoice.orderNumber}
            </Link>
          </>
        ),
        actions,
      }}
      above={<InvoiceBanner invoice={invoice} />}
      aside={
        <>
          <Settlement invoice={invoice} />
          <Issuer invoice={invoice} />
          {open && invoice.status !== 'CANCELLED' ? <InfoNote>{t('buyer.invoice.partialHint')}</InfoNote> : null}
        </>
      }
      asideLabel={t('buyer.invoice.settlement.title')}
    >
      <Lines invoice={invoice} />
      {invoice.kind !== 'CORRECTION' ? <Payments payments={invoice.payments} /> : null}
      {invoice.corrections.length ? (
        <Corrections corrections={invoice.corrections} onOpen={(c) => setPdf({ number: c.number, type: t('buyer.invoice.correctionType'), date: formatDate(c.at) })} />
      ) : null}

      <TransferDetailsDialog open={transfer.open} onOpenChange={transfer.onOpenChange} invoice={invoice} />
      {pay.element}
      <PdfViewerDialog
        open={Boolean(pdf)}
        onOpenChange={(o) => !o && setPdf(null)}
        documentNumber={pdf?.number ?? ''}
        documentType={pdf?.type ?? documentType}
        date={pdf?.date}
        src={pdfFile.src}
        loading={pdfFile.loading}
        error={pdfFile.error}
        onDownload={fixturesEnabled() ? () => toast.info(t('buyer.invoice.downloading'), { duration: 3000 }) : undefined}
      />
    </DetailPage>
  );
}

function InvoiceBanner({ invoice }: { invoice: BuyerInvoice }) {
  const { t } = useTranslation();
  const correction = invoice.corrections[0];
  if (invoice.kind === 'CORRECTION')
    return <Notice align='center' tone='info' title={t('buyer.invoice.banner.correction.title')} description={t('buyer.invoice.banner.correction.description', { number: invoice.correctsNumber ?? '' })} />;
  if (invoice.status === 'CANCELLED') return <Notice align='center' tone='warning' title={t('buyer.invoice.banner.cancelled.title')} description={t('buyer.invoice.banner.cancelled.description')} />;
  if (invoice.status === 'OVERDUE' && invoice.dueAt)
    return <Notice align='center' tone='warning' title={t('buyer.invoice.banner.overdue.title')} description={t('buyer.invoice.banner.overdue.description', { date: formatDate(invoice.dueAt), days: daysSince(invoice.dueAt) })} />;
  if (correction) return <Notice align='center' tone='info' title={t('buyer.invoice.banner.corrected.title')} description={t('buyer.invoice.banner.corrected.description', { number: correction.number, amount: formatMoney(correction.gross) })} />;
  if (invoice.status === 'PARTIALLY_PAID')
    return (
      <Notice align='center'
        tone='warning'
        title={t('buyer.invoice.banner.partial.title')}
        description={t('buyer.invoice.banner.partial.description', { paid: formatMoney(invoice.paid), gross: formatMoney(invoice.gross), balance: formatMoney(invoice.balance) })}
      />
    );
  return null;
}

function Lines({ invoice }: { invoice: BuyerInvoice }) {
  const { t } = useTranslation();
  const rows = invoice.lines.map((l, i) => ({ ...l, no: i + 1 }));
  const columns = React.useMemo<DataTableColumn<LineRow>[]>(
    () => [
      { id: 'no', header: t('buyer.invoice.lines.no'), meta: { label: t('buyer.invoice.lines.no'), width: '56px', mobile: 'hidden' }, cell: ({ row }) => row.original.no },
      { id: 'name', header: t('buyer.invoice.lines.name'), meta: { label: t('buyer.invoice.lines.name'), mobile: 'title' }, cell: ({ row }) => <span className='block truncate'>{row.original.name}</span> },
      {
        id: 'quantity',
        header: t('buyer.invoice.lines.quantity'),
        meta: { label: t('buyer.invoice.lines.quantity'), width: '110px' },
        cell: ({ row }) => <span className='type-body-strong tabular-nums'>{formatQuantity(row.original.quantity, row.original.unit)}</span>,
      },
      { id: 'price', header: t('buyer.invoice.lines.unitPrice'), meta: { label: t('buyer.invoice.lines.unitPrice'), type: 'number', width: '110px' }, cell: ({ row }) => formatMoney(row.original.unitPrice) },
      { id: 'vat', header: t('buyer.invoice.lines.vat'), meta: { label: t('buyer.invoice.lines.vat'), width: '70px', headerClassName: 'pl-6', cellClassName: 'pl-6' }, cell: ({ row }) => `${formatNumber(row.original.vatRate)}\u00a0%` },
      { id: 'net', header: t('buyer.invoice.lines.net'), meta: { label: t('buyer.invoice.lines.net'), type: 'number', width: '130px', mobile: 'trailing' }, cell: ({ row }) => formatMoney(row.original.net) },
    ],
    [t]
  );
  return (
    <Section title={t('buyer.invoice.lines.title')}>
      <DataTable
        label={t('buyer.invoice.lines.title')}
        columns={columns}
        data={rows}
        getRowId={(r) => String(r.no)}
        footer={
          <div className='type-body flex items-center justify-between px-3 py-3'>
            <span className='pl-[44px]'>{t('buyer.invoice.lines.total')}</span>
            <span className='tabular-nums'>{formatMoney(invoice.net)}</span>
          </div>
        }
      />
    </Section>
  );
}

function Payments({ payments }: { payments: BuyerInvoicePayment[] }) {
  const { t } = useTranslation();
  const columns = React.useMemo<DataTableColumn<BuyerInvoicePayment>[]>(
    () => [
      { id: 'date', header: t('buyer.invoice.payments.date'), meta: { label: t('buyer.invoice.payments.date'), width: '150px', mobile: 'subtitle' }, cell: ({ row }) => formatDateTime(row.original.at) },
      { id: 'method', header: t('buyer.invoice.payments.method'), meta: { label: t('buyer.invoice.payments.method'), mobile: 'title' }, cell: ({ row }) => t(`buyer.invoice.payments.methods.${row.original.method}`) },
      { id: 'reference', header: t('buyer.invoice.payments.reference'), meta: { label: t('buyer.invoice.payments.reference'), type: 'mono', width: '170px' }, cell: ({ row }) => <span className='block truncate'>{row.original.reference}</span> },
      { id: 'amount', header: t('buyer.invoice.payments.amount'), meta: { label: t('buyer.invoice.payments.amount'), type: 'number', width: '120px', mobile: 'trailing' }, cell: ({ row }) => formatMoney(row.original.amount) },
      {
        id: 'status',
        header: t('buyer.invoice.payments.status'),
        meta: { label: t('buyer.invoice.payments.status'), type: 'status', width: '140px' },
        cell: ({ row }) =>
          row.original.status === 'BOOKED' ? <StatusChip tone='success' label={t('buyer.invoice.payments.booked')} /> : <StatusChip tone='progress' label={t('buyer.invoice.payments.pending')} />,
      },
    ],
    [t]
  );
  return (
    <Section title={t('buyer.invoice.payments.title')}>
      <DataTable
        label={t('buyer.invoice.payments.title')}
        columns={columns}
        data={payments}
        getRowId={(p) => p.id}
        empty={<EmptyState size='inline' title={t('buyer.invoice.payments.empty')} />}
      />
    </Section>
  );
}

function Corrections({ corrections, onOpen }: { corrections: BuyerInvoiceCorrection[]; onOpen: (c: BuyerInvoiceCorrection) => void }) {
  const { t } = useTranslation();
  const columns = React.useMemo<DataTableColumn<BuyerInvoiceCorrection>[]>(
    () => [
      { id: 'number', header: t('buyer.invoice.corrections.number'), meta: { label: t('buyer.invoice.corrections.number'), type: 'mono', mobile: 'title' }, cell: ({ row }) => row.original.number },
      { id: 'date', header: t('buyer.invoice.corrections.date'), meta: { label: t('buyer.invoice.corrections.date'), width: '120px' }, cell: ({ row }) => formatDate(row.original.at) },
      { id: 'dispute', header: t('buyer.invoice.corrections.dispute'), meta: { label: t('buyer.invoice.corrections.dispute'), type: 'mono', width: '170px' }, cell: ({ row }) => row.original.disputeNumber },
      { id: 'amount', header: t('buyer.invoice.corrections.amount'), meta: { label: t('buyer.invoice.corrections.amount'), type: 'number', width: '120px', mobile: 'trailing' }, cell: ({ row }) => formatMoney(row.original.gross) },
    ],
    [t]
  );
  return (
    <Section title={t('buyer.invoice.corrections.title')}>
      <DataTable label={t('buyer.invoice.corrections.title')} columns={columns} data={corrections} getRowId={(c) => c.number} onRowClick={onOpen} />
    </Section>
  );
}

function Settlement({ invoice }: { invoice: BuyerInvoice }) {
  const { t } = useTranslation();
  const due = invoice.dueAt;
  const dueLabel = !due
    ? '—'
    : invoice.status === 'PAID' || invoice.status === 'CANCELLED'
      ? formatDate(due)
      : daysUntil(due) > 0
        ? t('buyer.invoice.settlement.dueIn', { date: formatDate(due), days: daysUntil(due) })
        : daysSince(due) > 0
          ? t('buyer.invoice.settlement.duePast', { date: formatDate(due), days: daysSince(due) })
          : t('buyer.invoice.settlement.dueToday', { date: formatDate(due) });
  return (
    <Section title={t('buyer.invoice.settlement.title')}>
      <KeyValueList
        items={[
          { id: 'net', label: t('buyer.invoice.settlement.net'), value: formatMoney(invoice.net) },
          { id: 'vat', label: t('buyer.invoice.settlement.vat'), value: formatMoney(invoice.vat) },
          { id: 'gross', label: t('buyer.invoice.settlement.gross'), value: formatMoney(invoice.gross) },
        ]}
      />
      {invoice.kind !== 'CORRECTION' ? (
        <>
          <Separator className='my-2' />
          <KeyValueList
            items={[
              { id: 'paid', label: t('buyer.invoice.settlement.paid'), value: <span className='text-status-success-fg'>{formatMoney(invoice.paid)}</span> },
              { id: 'balance', label: t('buyer.invoice.settlement.balance'), value: <span className='type-heading-3'>{formatMoney(invoice.balance)}</span> },
              { id: 'due', label: t('buyer.invoice.settlement.due'), value: dueLabel },
            ]}
          />
        </>
      ) : null}
    </Section>
  );
}

function Issuer({ invoice }: { invoice: BuyerInvoice }) {
  const { t } = useTranslation();
  return (
    <Section title={t('buyer.invoice.issuer.title')}>
      <KeyValueList
        items={[
          { id: 'company', label: t('buyer.invoice.issuer.company'), value: invoice.issuer.name },
          { id: 'nip', label: t('buyer.invoice.issuer.nip'), value: formatNip(invoice.issuer.nip), mono: true },
          { id: 'issued', label: t('buyer.invoice.issuer.issued'), value: formatDate(invoice.issuedAt) },
          { id: 'sale', label: t('buyer.invoice.issuer.sale'), value: formatDate(invoice.saleDate) },
          ...(invoice.correctsNumber ? [{ id: 'corrects', label: t('buyer.invoice.issuer.corrects'), value: invoice.correctsNumber, mono: true }] : []),
          { id: 'ksef', label: t('buyer.invoice.issuer.ksef'), value: <span className='break-all'>{invoice.ksef}</span>, mono: true },
        ]}
      />
    </Section>
  );
}
