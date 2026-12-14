import { Link, useNavigate } from '@tanstack/react-router';
import { Ban, FileCode2, FileText, PenLine, RefreshCw, ShieldCheck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { downloadInvoiceFile, useCancelDirectInvoice, useDirectInvoiceQuery, useRetryKsef } from '@/api/billing/direct-invoices';
import type { DirectInvoiceView, InvoiceFileKind, LineView, Party, RateTotalView } from '@/api/billing/direct-invoices-types';
import { toGrosze, fromGrosze } from '@/api/billing/invoice-money';
import { isApiError } from '@/api/http';
import { Notice } from '@/components/feedback/Notice';
import { KeyValueList, type KeyValueItem } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatDate, formatDateTime, formatMoney, formatNumber } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { formatNetPrice, TRADE_PATHS } from '../TradeAccess';

import { CorrectionDialog } from './CorrectionDialog';
import { invoiceTypeLabel, paymentMethodLabel, useInvoiceError } from './invoice-labels';
import { InvoicePaymentsBlock } from './InvoicePaymentsBlock';
import { KsefStatusBadge } from './KsefStatusBadge';

const DASH = '—';
const money = (value: string | null | undefined) => (value === null || value === undefined ? DASH : formatMoney(value));
export const vatLabel = (code: string | null | undefined) => (!code ? DASH : /^\d+$/.test(code) ? `${code}%` : code);
const quantity = (value: string | null | undefined, unit?: string) =>
  value === null || value === undefined ? DASH : `${formatNumber(value, { maximumFractionDigits: 3 })}${unit ? ` ${unit}` : ''}`;

function PartyBlock({ title, party, testId }: { title: string; party: Party; testId: string }) {
  const { t } = useTranslation();
  const address = [party.street, [party.postalCode, party.city].filter(Boolean).join(' ')].filter(Boolean).join(', ');
  return (
    <Section title={title} data-testid={testId}>
      <p className='type-body-strong'>{party.name}</p>
      <p className='type-body text-muted-foreground'>{address || DASH}</p>
      <p className='type-body text-muted-foreground'>
        {party.nip ? `${t('trade.invoices.card.nip')} ${party.nip}` : t('trade.invoices.card.noNip')}
      </p>
    </Section>
  );
}

const moneyCell = 'text-right tabular-nums';

/** Lines of an invoice, or before/after rows of a correction (the rows as stored; nothing is recomputed). */
function LinesTable({ lines, correction }: { lines: LineView[]; correction: boolean }) {
  const { t } = useTranslation();
  if (lines.length === 0) return <p className='type-body text-muted-foreground'>{t('trade.invoices.card.noLines')}</p>;
  return (
    <Table>
      <TableHeader>
        <TableRow>
          <TableHead>{t('trade.invoices.card.lines.name')}</TableHead>
          {correction ? <TableHead>{t('trade.invoices.card.lines.state')}</TableHead> : null}
          <TableHead className='text-right'>{t('trade.invoices.card.lines.quantity')}</TableHead>
          <TableHead className='text-right'>{t('trade.invoices.card.lines.price')}</TableHead>
          <TableHead>{t('trade.invoices.card.lines.vatCode')}</TableHead>
          <TableHead className='text-right'>{t('trade.invoices.card.lines.net')}</TableHead>
          {correction ? null : <TableHead className='text-right'>{t('trade.invoices.card.lines.vat')}</TableHead>}
          {correction ? null : <TableHead className='text-right'>{t('trade.invoices.card.lines.gross')}</TableHead>}
        </TableRow>
      </TableHeader>
      <TableBody>
        {lines.map(line =>
          correction ? (
            <React.Fragment key={line.id}>
              <TableRow data-testid={`correction-before-${line.id}`}>
                <TableCell rowSpan={2}>
                  {line.name}
                  {line.sku ? <span className='type-caption block text-muted-foreground'>{line.sku}</span> : null}
                </TableCell>
                <TableCell className='text-muted-foreground'>{t('trade.invoices.card.lines.before')}</TableCell>
                <TableCell className={moneyCell}>{quantity(line.beforeQuantity, line.unit)}</TableCell>
                <TableCell className={moneyCell}>{formatNetPrice(line.beforeUnitPriceNet) ?? DASH}</TableCell>
                <TableCell>{vatLabel(line.beforeVatCode)}</TableCell>
                <TableCell className={moneyCell}>{money(line.beforeNet)}</TableCell>
              </TableRow>
              <TableRow data-testid={`correction-after-${line.id}`}>
                <TableCell className='type-body-strong'>{t('trade.invoices.card.lines.after')}</TableCell>
                <TableCell className={moneyCell}>{quantity(line.quantity, line.unit)}</TableCell>
                <TableCell className={moneyCell}>{formatNetPrice(line.unitPriceNet) ?? DASH}</TableCell>
                <TableCell>{vatLabel(line.vatCode)}</TableCell>
                <TableCell className={moneyCell}>{money(line.net)}</TableCell>
              </TableRow>
            </React.Fragment>
          ) : (
            <TableRow key={line.id} data-testid={`invoice-line-${line.id}`}>
              <TableCell>
                {line.name}
                {line.sku ? <span className='type-caption block text-muted-foreground'>{line.sku}</span> : null}
              </TableCell>
              <TableCell className={moneyCell}>{quantity(line.quantity, line.unit)}</TableCell>
              <TableCell className={moneyCell}>{formatNetPrice(line.unitPriceNet) ?? DASH}</TableCell>
              <TableCell>{vatLabel(line.vatCode)}</TableCell>
              <TableCell className={moneyCell}>{money(line.net)}</TableCell>
              <TableCell className={moneyCell}>{money(line.vat)}</TableCell>
              <TableCell className={moneyCell}>{money(line.gross)}</TableCell>
            </TableRow>
          )
        )}
      </TableBody>
    </Table>
  );
}

/** Totals per VAT code; a correction shows the difference. `vat`/`gross` may be absent on an old correction. */
function TotalsTable({
  totals,
  invoice,
  correction,
  settlement,
}: {
  totals: RateTotalView[];
  invoice: DirectInvoiceView;
  correction: boolean;
  /** A settlement invoice: the rows are the value of the delivery; the header amounts are what is DUE after the advances. */
  settlement: boolean;
}) {
  const { t } = useTranslation();
  const prefix = correction ? 'trade.invoices.card.totals.diff' : 'trade.invoices.card.totals';
  const sumOf = (key: 'net' | 'vat' | 'gross') =>
    totals.some(r => toGrosze(r[key]) === null) ? null : fromGrosze(totals.reduce((sum, r) => sum + (toGrosze(r[key]) ?? 0n), 0n));
  const total = settlement ? { net: sumOf('net'), vat: sumOf('vat'), gross: sumOf('gross') } : invoice;
  return (
    <Table>
      <TableHeader>
        <TableRow>
          <TableHead>{t('trade.invoices.card.lines.vatCode')}</TableHead>
          <TableHead className='text-right'>{t(`${prefix}.net`)}</TableHead>
          <TableHead className='text-right'>{t(`${prefix}.vat`)}</TableHead>
          <TableHead className='text-right'>{t(`${prefix}.gross`)}</TableHead>
        </TableRow>
      </TableHeader>
      <TableBody>
        {totals.map(row => (
          <TableRow key={row.vatCode} data-testid={`rate-${row.vatCode}`}>
            <TableCell>{vatLabel(row.vatCode)}</TableCell>
            <TableCell className={moneyCell}>{money(row.net)}</TableCell>
            <TableCell className={moneyCell}>{money(row.vat)}</TableCell>
            <TableCell className={moneyCell}>{money(row.gross)}</TableCell>
          </TableRow>
        ))}
        <TableRow data-testid='invoice-total'>
          <TableCell className='type-body-strong'>{t(settlement ? 'trade.invoices.card.totals.deliverySum' : `${prefix}.sum`)}</TableCell>
          <TableCell className={`${moneyCell} type-body-strong`}>{money(total.net)}</TableCell>
          <TableCell className={`${moneyCell} type-body-strong`}>{money(total.vat)}</TableCell>
          <TableCell className={`${moneyCell} type-body-strong`}>{money(total.gross)}</TableCell>
        </TableRow>
      </TableBody>
    </Table>
  );
}

/** SCR-T12 Faktura — karta: header, parties, lines (before/after for a correction), totals, KSeF, files and actions. */
export function InvoiceScreen({ invoiceId }: { invoiceId: string }) {
  const { t } = useTranslation();
  const query = useDirectInvoiceQuery(invoiceId);
  const back = (
    <BackLink to={TRADE_PATHS.invoices} variant='link'>
      {t('trade.invoices.card.back')}
    </BackLink>
  );
  if (!query.data) {
    const missing = query.isError && isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('trade.invoices.card.title') }}
        state={
          query.isLoading
            ? { type: 'loading' }
            : query.isError && !missing
              ? { type: 'error', onRetry: () => void query.refetch() }
              : { type: 'notFound' }
        }
      >
        {null}
      </DetailPage>
    );
  }
  return <InvoiceView key={invoiceId} invoice={query.data} back={back} />;
}

function InvoiceView({ invoice, back }: { invoice: DirectInvoiceView; back: React.ReactNode }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const toError = useInvoiceError();
  const cancel = useCancelDirectInvoice();
  const retry = useRetryKsef();
  const [confirming, setConfirming] = React.useState(false);
  const [correcting, setCorrecting] = React.useState(false);
  const [fileError, setFileError] = React.useState<unknown>(null);
  const { actions } = invoice;
  const lines = invoice.lines ?? [];
  const totals = invoice.totals ?? [];
  const advances = invoice.advances ?? [];
  const corrections = invoice.corrections ?? [];
  const settlement = invoice.faKind === 'ROZ';
  const deliveryGross = totals.some(r => toGrosze(r.gross) === null)
    ? null
    : fromGrosze(totals.reduce((sum, r) => sum + (toGrosze(r.gross) ?? 0n), 0n));
  const correction = invoice.kind === 'DIRECT_CORRECTION';
  const cancelled = invoice.status === 'CANCELLED';
  // a positive assigned amount goes back (a negative one was paid out and is not "returned")
  // the money assigned to the invoice goes back to the counterparty's unallocated payments (WS-4 §5.8.3)
  const releasesPayments = invoice.settled !== null && invoice.settled !== undefined && (toGrosze(invoice.settled) ?? 0n) > 0n;
  useCrumbLabel(invoice.number);

  const download = async (kind: InvoiceFileKind) => {
    setFileError(null);
    try {
      await downloadInvoiceFile(invoice.id, kind);
    } catch (error) {
      setFileError(error);
    }
  };
  const failure = retry.error ?? fileError;
  const banner = failure ? toError(failure) : null;

  const headerActions = (
    <>
      {actions.canCorrect ? (
        <Button type='button' onClick={() => setCorrecting(true)}>
          <PenLine aria-hidden />
          {t('trade.invoices.card.actions.correct')}
        </Button>
      ) : null}
      {actions.canRetryKsef ? (
        <Button
          type='button'
          variant='outline'
          loading={retry.isPending}
          onClick={() => retry.mutate(invoice.id, { onSuccess: () => toast.success(t('trade.invoices.ksefProblem.retried')) })}
        >
          <RefreshCw aria-hidden />
          {t('trade.invoices.ksefProblem.retry')}
        </Button>
      ) : null}
      {actions.canCancel ? (
        <Button type='button' variant='outline' onClick={() => setConfirming(true)}>
          <Ban aria-hidden />
          {t('trade.invoices.card.actions.cancel')}
        </Button>
      ) : null}
    </>
  );

  const sale = invoice.saleDateFrom && invoice.saleDateFrom !== invoice.saleDate
    ? `${formatDate(invoice.saleDateFrom)} – ${formatDate(invoice.saleDate)}`
    : formatDate(invoice.saleDate);
  const details: KeyValueItem[] = [
    { id: 'type', label: t('trade.invoices.card.type'), value: invoiceTypeLabel(t, invoice.kind, invoice.faKind) },
    { id: 'issued', label: t('trade.invoices.card.issuedAt'), value: formatDate(invoice.issuedAt) },
    { id: 'sale', label: t('trade.invoices.card.saleDate'), value: sale },
    ...(invoice.dueDate ? [{ id: 'due', label: t('trade.invoices.card.dueDate'), value: formatDate(invoice.dueDate) }] : []),
    ...(invoice.paymentMethod
      ? [{ id: 'payment', label: t('trade.invoices.card.paymentMethod'), value: paymentMethodLabel(t, invoice.paymentMethod) }]
      : []),
    ...(invoice.splitPayment ? [{ id: 'split', label: t('trade.invoices.card.splitPayment'), value: t('trade.invoices.card.yes') }] : []),
    ...(invoice.bankAccount ? [{ id: 'bank', label: t('trade.invoices.card.bankAccount'), value: invoice.bankAccount, mono: true }] : []),
    ...(invoice.salesOrderId
      ? [
          {
            id: 'order',
            label: t('trade.invoices.card.order'),
            value: (
              <Link to={TRADE_PATHS.salesOrder(invoice.salesOrderId)} className='type-mono text-primary hover:underline' data-testid='order-link'>
                {invoice.salesOrderNumber ?? invoice.salesOrderId}
              </Link>
            ),
          },
        ]
      : []),
    ...(invoice.correctsInvoiceId
      ? [
          {
            id: 'corrects',
            label: t('trade.invoices.card.corrects'),
            value: (
              <Link to={TRADE_PATHS.invoice(invoice.correctsInvoiceId)} className='type-mono text-primary hover:underline' data-testid='corrects-link'>
                {invoice.correctsNumber ?? invoice.correctsInvoiceId}
              </Link>
            ),
          },
        ]
      : []),
    ...(invoice.reason ? [{ id: 'reason', label: t('trade.invoices.card.reason'), value: invoice.reason }] : []),
    ...(invoice.exemptionBasisText
      ? [{ id: 'exemption', label: t('trade.invoices.card.exemption'), value: `${invoice.exemptionBasisKind ? `${invoice.exemptionBasisKind}: ` : ''}${invoice.exemptionBasisText}` }]
      : []),
  ];

  const ksefApplies = invoice.kind !== 'PROFORMA';
  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: invoice.number,
          monoTitle: true,
          status: (
            <>
              <StatusChip tone='neutral' label={invoiceTypeLabel(t, invoice.kind, invoice.faKind)} size='md' />
              {cancelled ? <StatusChip tone='danger' label={t('trade.invoices.status.CANCELLED')} size='md' /> : null}
            </>
          ),
          actions: headerActions,
        }}
        above={
          <>
            {cancelled ? (
              <Notice tone='info' layout='banner' title={t('trade.invoices.card.cancelledTitle')}>
                {t('trade.invoices.card.cancelledText')}
              </Notice>
            ) : null}
            {banner ? (
              <Notice tone='danger' layout='banner' title={banner.title} role='alert'>
                {banner.description}
              </Notice>
            ) : null}
          </>
        }
      >
        <div className='flex min-w-0 flex-col gap-5'>
          <Section title={t('trade.invoices.card.document')} data-testid='invoice-details'>
            <KeyValueList items={details} />
          </Section>

          <InvoicePaymentsBlock invoice={invoice} />

          <div className='grid min-w-0 gap-5 md:grid-cols-2'>
            <PartyBlock title={t('trade.invoices.card.seller')} party={invoice.seller} testId='invoice-seller' />
            <PartyBlock title={t('trade.invoices.card.buyer')} party={invoice.buyer} testId='invoice-buyer' />
          </div>

          {ksefApplies ? (
            <Section title={t('trade.invoices.card.ksef')} data-testid='invoice-ksef'>
              <div className='flex flex-col gap-3'>
                <KsefStatusBadge status={invoice.ksefStatus} errorCode={invoice.ksefErrorCode} errorText={invoice.ksefErrorText} size='md' />
                {invoice.ksefStatus === 'NOT_APPLICABLE' ? (
                  <p className='type-caption text-muted-foreground'>{t('trade.invoices.card.ksefNotApplicable')}</p>
                ) : null}
                {invoice.ksefNumber ? (
                  <KeyValueList
                    items={[
                      { id: 'number', label: t('trade.invoices.ksefNumber'), value: <span data-testid='ksef-number'>{invoice.ksefNumber}</span>, mono: true },
                      ...(invoice.ksefAcceptedAt
                        ? [{ id: 'accepted', label: t('trade.invoices.card.ksefAcceptedAt'), value: formatDateTime(invoice.ksefAcceptedAt) }]
                        : []),
                    ]}
                  />
                ) : null}
              </div>
            </Section>
          ) : null}

          <Section title={t(correction ? 'trade.invoices.card.correctionLines' : 'trade.invoices.card.linesTitle')} flush>
            <LinesTable lines={lines} correction={correction} />
          </Section>

          {totals.length > 0 ? (
            <Section title={t(correction ? 'trade.invoices.card.correctionTotals' : settlement ? 'trade.invoices.card.deliveryTotals' : 'trade.invoices.card.totalsTitle')} flush>
              <TotalsTable totals={totals} invoice={invoice} correction={correction} settlement={settlement} />
            </Section>
          ) : null}

          {advances.length > 0 || settlement ? (
            <Section title={t('trade.invoices.card.deductions')} data-testid='invoice-deductions'>
              <ul className='flex flex-col gap-2'>
                {advances.map(a => (
                  <li key={a.advanceInvoiceId} className='flex flex-wrap items-center justify-between gap-3' data-testid={`deduction-${a.advanceInvoiceId}`}>
                    <Link to={TRADE_PATHS.invoice(a.advanceInvoiceId)} className='type-mono text-primary hover:underline'>
                      {a.number}
                    </Link>
                    <span className='tabular-nums'>{money(a.deductedGross)}</span>
                  </li>
                ))}
              </ul>
              <KeyValueList
                className='mt-3'
                items={[
                  { id: 'delivery', label: t('trade.invoices.card.deliveryValue'), value: money(deliveryGross) },
                  { id: 'deducted', label: t('trade.invoices.card.deductedTotal'), value: money(invoice.advanceDeductedGross) },
                  { id: 'due', label: t('trade.invoices.card.amountDue'), value: money(invoice.gross), total: true },
                ]}
              />
            </Section>
          ) : null}

          {corrections.length > 0 ? (
            <Section title={t('trade.invoices.card.corrections')} data-testid='invoice-corrections'>
              <ul className='flex flex-col gap-2'>
                {corrections.map(c => (
                  <li key={c.id} className='flex flex-wrap items-center justify-between gap-3'>
                    <Link to={TRADE_PATHS.invoice(c.id)} className='type-mono text-primary hover:underline'>
                      {c.number}
                    </Link>
                    <span className='tabular-nums'>{money(c.gross)}</span>
                  </li>
                ))}
              </ul>
            </Section>
          ) : null}

          <Section title={t('trade.invoices.card.files')} data-testid='invoice-files'>
            <div className='flex flex-wrap gap-2'>
              <Button type='button' variant='outline' onClick={() => void download('pdf')}>
                <FileText aria-hidden />
                {t('trade.invoices.card.download.pdf')}
              </Button>
              {invoice.hasXml && invoice.kind !== 'PROFORMA' ? (
                <Button type='button' variant='outline' onClick={() => void download('xml')}>
                  <FileCode2 aria-hidden />
                  {t('trade.invoices.card.download.xml')}
                </Button>
              ) : null}
              {invoice.hasUpo ? (
                <Button type='button' variant='outline' onClick={() => void download('upo')}>
                  <ShieldCheck aria-hidden />
                  {t('trade.invoices.card.download.upo')}
                </Button>
              ) : null}
            </div>
          </Section>
        </div>
      </DetailPage>

      <ConfirmDialog
        open={confirming}
        onOpenChange={next => {
          if (next) return;
          setConfirming(false);
          cancel.reset();
        }}
        type='destructive'
        title={t('trade.invoices.card.cancelDialog.title', { number: invoice.number })}
        description={t('trade.invoices.card.cancelDialog.description')}
        confirmLabel={t('trade.invoices.card.cancelDialog.confirm')}
        onConfirm={async () => {
          await cancel.mutateAsync(invoice.id);
          setConfirming(false);
          toast.success(t('trade.invoices.card.cancelled', { number: invoice.number }));
        }}
      >
        {releasesPayments ? (
          <Notice
            tone='info'
            layout='inline'
            title={t('trade.invoices.card.cancelDialog.releasesPayments', { settled: formatMoney(invoice.settled) })}
            data-testid='cancel-releases-payments'
          />
        ) : null}
        {cancel.error ? (
          <p role='alert' className='type-caption text-destructive'>
            {`${toError(cancel.error).title}. ${toError(cancel.error).description}`}
          </p>
        ) : null}
      </ConfirmDialog>

      {/* kept while open: after the write the original may no longer be correctable (the new correction waits for
          KSeF), and an unmounted dialog never runs its success callback, which opens the new correction */}
      {actions.canCorrect || correcting ? (
        <CorrectionDialog
          open={correcting}
          onOpenChange={setCorrecting}
          invoice={invoice}
          onCreated={created => void navigate({ to: TRADE_PATHS.invoice(created.id) })}
        />
      ) : null}
    </>
  );
}
