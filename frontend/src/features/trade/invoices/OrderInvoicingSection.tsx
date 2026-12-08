import { Link } from '@tanstack/react-router';
import { FileText, Receipt, ReceiptText, RefreshCw } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { downloadInvoiceFile, useOrderInvoicing, useRetryKsef } from '@/api/billing/direct-invoices';
import type { DirectInvoiceSummary, OrderInvoicing } from '@/api/billing/direct-invoices-types';
import { moneyGreater, subQty } from '@/api/billing/invoice-money';
import type { SalesOrder, SalesOrderStatus } from '@/api/trade';
import { Notice } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useCan } from '@/lib/access';
import { formatDate, formatMoney, formatNumber } from '@/lib/format';

import { useBaseUnit } from '../orders/line-units';
import { WithReason } from '../orders/order-ui';
import { TRADE_PATHS } from '../TradeAccess';

import { AdvanceInvoiceDialog } from './AdvanceInvoiceDialog';
import { invoiceTypeLabel, useInvoiceError } from './invoice-labels';
import { InvoicePaymentCell } from './InvoicePaymentCell';
import { IssueInvoiceDialog } from './IssueInvoiceDialog';
import { KsefStatusBadge } from './KsefStatusBadge';

const PROFORMA_STATUSES: SalesOrderStatus[] = ['DRAFT', 'CONFIRMED', 'PARTIALLY_ISSUED', 'ISSUED'];
const ADVANCE_STATUSES: SalesOrderStatus[] = ['CONFIRMED', 'PARTIALLY_ISSUED'];
const INVOICE_STATUSES: SalesOrderStatus[] = ['CONFIRMED', 'PARTIALLY_ISSUED', 'ISSUED', 'CLOSED'];

const ORDER_TONE = { NOT_INVOICED: 'neutral', PARTIALLY_INVOICED: 'progress', INVOICED: 'success' } as const;

/** The invoicing status of an order (`invoiceStatus`): not, partially or fully invoiced. */
export function InvoiceStatusChip({ status, size }: { status: string | null | undefined; size?: 'sm' | 'md' }) {
  const { t } = useTranslation();
  if (!status) return null;
  const known = status in ORDER_TONE ? (status as keyof typeof ORDER_TONE) : 'NOT_INVOICED';
  return (
    <StatusChip tone={ORDER_TONE[known]} label={t(`trade.invoices.orderStatus.${known}`)} size={size} data-testid='invoice-status' />
  );
}

/** Σ (issued − invoiced) over the lines of the order, in base units; billing's numbers, not the order's copy. */
export function remainingToInvoice(order: Pick<SalesOrder, 'lines'>, invoicing: Pick<OrderInvoicing, 'lines'> | undefined): number {
  const invoiced = new Map((invoicing?.lines ?? []).map(l => [l.orderLineId, l.invoicedBase]));
  return order.lines.reduce((sum, line) => sum + Math.max(0, subQty(line.issuedBase, invoiced.get(line.id) ?? 0)), 0);
}

/** `zafakturowano / do zafakturowania` in the base unit of the line (read from the product for a pack-unit line). */
function ProgressValue({ line, invoiced, remaining }: { line: SalesOrder['lines'][number]; invoiced: number; remaining: number }) {
  const { t } = useTranslation();
  const base = useBaseUnit({
    productId: line.productId,
    name: line.name,
    unit: line.unit,
    unitLabel: line.unit,
    baseUnit: line.quantity === line.baseQuantity ? line.unit : null,
    baseUnitLabel: line.unit,
  });
  return (
    <>
      {t('trade.invoices.lines.progressValue', {
        invoiced: formatNumber(invoiced),
        remaining: formatNumber(remaining),
        unit: base?.label ?? '',
      }).trim()}
    </>
  );
}

function InvoiceRow({ invoice, canManage }: { invoice: DirectInvoiceSummary; canManage: boolean }) {
  const { t } = useTranslation();
  const rejected = invoice.ksefStatus === 'REJECTED';
  const retry = useRetryKsef();
  const toError = useInvoiceError();
  const [fileError, setFileError] = React.useState<unknown>(null);
  const failure = retry.error ?? fileError;
  const pdf = async () => {
    setFileError(null);
    try {
      await downloadInvoiceFile(invoice.id, 'pdf');
    } catch (error) {
      setFileError(error);
    }
  };
  return (
    <TableRow data-testid={`invoice-row-${invoice.id}`}>
      <TableCell>
        <span className={invoice.status === 'CANCELLED' ? 'line-through' : undefined}>
          {invoiceTypeLabel(t, invoice.kind, invoice.faKind)}
        </span>
        {invoice.status === 'CANCELLED' ? (
          <span className='type-caption ml-2 text-muted-foreground'>{t('trade.invoices.status.CANCELLED')}</span>
        ) : null}
      </TableCell>
      <TableCell className='type-mono'>
        <Link to={TRADE_PATHS.invoice(invoice.id)} className='text-primary hover:underline' data-testid={`invoice-link-${invoice.id}`}>
          {invoice.number}
        </Link>
      </TableCell>
      <TableCell>{formatDate(invoice.issuedAt)}</TableCell>
      <TableCell className='text-right tabular-nums'>{formatMoney(invoice.gross)}</TableCell>
      <TableCell>
        <InvoicePaymentCell invoice={invoice} />
      </TableCell>
      <TableCell>
        <div className='flex flex-col items-start gap-1'>
          <KsefStatusBadge
            status={invoice.ksefStatus}
            errorCode={invoice.ksefErrorCode}
            errorText={invoice.ksefErrorText}
          />
          {invoice.ksefNumber ? (
            <span className='type-mono type-caption text-muted-foreground break-all' title={t('trade.invoices.ksefNumber')}>
              {invoice.ksefNumber}
            </span>
          ) : null}
          {rejected && canManage && invoice.actions.canRetryKsef ? (
            <Button
              type='button'
              size='sm'
              variant='outline'
              loading={retry.isPending}
              onClick={() => retry.mutate(invoice.id, { onSuccess: () => toast.success(t('trade.invoices.ksefProblem.retried')) })}
            >
              <RefreshCw aria-hidden />
              {t('trade.invoices.ksefProblem.retry')}
            </Button>
          ) : null}
          {failure ? (
            <span role='alert' className='type-caption text-destructive'>
              {toError(failure).title}. {toError(failure).description}
            </span>
          ) : null}
        </div>
      </TableCell>
      <TableCell className='text-right'>
        <Button
          type='button'
          size='sm'
          variant='ghost'
          onClick={() => void pdf()}
          aria-label={t('trade.invoices.pdfOf', { number: invoice.number })}
        >
          <FileText aria-hidden />
          {t('trade.invoices.pdf')}
        </Button>
      </TableCell>
    </TableRow>
  );
}

/**
 * Invoicing of a sales order (SCR-T07): what is invoiced and what is left, pro forma / advance / invoice buttons
 * for those who may issue, and the invoices with their KSeF status. Not rendered without `invoice.read`; without
 * `invoice.manage` it is the list only.
 */
export function OrderInvoicingSection({ order }: { order: SalesOrder }) {
  const { t } = useTranslation();
  const canRead = useCan('invoice.read');
  const canManage = useCan('invoice.manage');
  const query = useOrderInvoicing(order.id, canRead);
  const [dialog, setDialog] = React.useState<null | 'PROFORMA' | 'DIRECT' | 'ADVANCE'>(null);
  if (!canRead) return null;

  // an answer that is not an invoicing state is a load error, never "nothing invoiced"
  const malformed = query.data !== undefined && !Array.isArray(query.data.invoices);
  const invoicing = malformed ? undefined : query.data;
  const loadFailed = query.isError || malformed;
  const remaining = remainingToInvoice(order, invoicing);
  const covered = invoicing?.coveredByAdvances ?? false;
  const status = order.status;
  const showProforma = canManage && PROFORMA_STATUSES.includes(status);
  const showAdvance = canManage && ADVANCE_STATUSES.includes(status) && !covered;
  const showIssue = canManage && INVOICE_STATUSES.includes(status) && !covered;
  const nothingToInvoice = remaining <= 0;
  const unusedAdvance = invoicing ? moneyGreater(invoicing.advancesRemainingGross, '0.00') : false;
  const byLine = new Map((invoicing?.lines ?? []).map(l => [l.orderLineId, l.invoicedBase]));
  const showLines = invoicing !== undefined && status !== 'DRAFT' && status !== 'CANCELLED' && order.lines.some(l => l.issuedBase > 0 || (byLine.get(l.id) ?? 0) > 0);

  const actions = (
    <>
      {showProforma ? (
        <Button type='button' variant='outline' size='sm' disabled={!invoicing} onClick={() => setDialog('PROFORMA')}>
          <ReceiptText aria-hidden />
          {t('trade.invoices.actions.proforma')}
        </Button>
      ) : null}
      {showAdvance ? (
        <Button type='button' variant='outline' size='sm' disabled={!invoicing} onClick={() => setDialog('ADVANCE')}>
          <Receipt aria-hidden />
          {t('trade.invoices.actions.advance')}
        </Button>
      ) : null}
      {showIssue ? (
        <WithReason reason={invoicing && nothingToInvoice ? t('trade.invoices.reason.nothingToInvoice') : null} testId='invoice-disabled-reason'>
          <Button type='button' size='sm' disabled={nothingToInvoice || !invoicing} onClick={() => setDialog('DIRECT')}>
            <FileText aria-hidden />
            {t('trade.invoices.actions.issue')}
          </Button>
        </WithReason>
      ) : null}
    </>
  );

  return (
    <>
      <Section title={t('trade.invoices.title')} actions={actions} data-testid='order-invoicing'>
        <div className='flex flex-col gap-4'>
          {!canManage ? <p className='type-caption text-muted-foreground'>{t('trade.invoices.readOnlyNote')}</p> : null}
          {loadFailed ? (
            <Notice
              tone='danger'
              layout='inline'
              title={t('trade.invoices.loadError')}
              action={
                <Button type='button' size='sm' variant='outline' onClick={() => void query.refetch()}>
                  {t('trade.invoices.retry')}
                </Button>
              }
            />
          ) : null}
          {order.status === 'CLOSED' && unusedAdvance && invoicing ? (
            <Notice tone='warning' layout='inline' title={t('trade.invoices.closedWarning.title')} role='alert'>
              {t('trade.invoices.closedWarning.text', { remaining: formatMoney(invoicing.advancesRemainingGross) })}
            </Notice>
          ) : null}
          {covered ? (
            <Notice tone='info' layout='inline' title={t('trade.invoices.coveredNote')} data-testid='covered-note' />
          ) : null}
          {invoicing && moneyGreater(invoicing.advancesGross, '0.00') ? (
            <p className='type-body' data-testid='advances-summary'>
              {t('trade.invoices.advances.summary', {
                gross: formatMoney(invoicing.advancesGross),
                remaining: formatMoney(invoicing.advancesRemainingGross),
              })}
            </p>
          ) : null}

          {invoicing && invoicing.invoices.length === 0 ? (
            <p className='type-body text-muted-foreground'>{t('trade.invoices.empty')}</p>
          ) : null}
          {invoicing && invoicing.invoices.length > 0 ? (
            <Table aria-label={t('trade.invoices.title')}>
              <TableHeader>
                <TableRow>
                  <TableHead>{t('trade.invoices.columns.kind')}</TableHead>
                  <TableHead>{t('trade.invoices.columns.number')}</TableHead>
                  <TableHead>{t('trade.invoices.columns.issuedAt')}</TableHead>
                  <TableHead className='text-right'>{t('trade.invoices.columns.gross')}</TableHead>
                  <TableHead>{t('trade.invoices.columns.payment')}</TableHead>
                  <TableHead>{t('trade.invoices.columns.ksef')}</TableHead>
                  <TableHead className='w-24' />
                </TableRow>
              </TableHeader>
              <TableBody>
                {invoicing.invoices.map(invoice => (
                  <InvoiceRow key={invoice.id} invoice={invoice} canManage={canManage} />
                ))}
              </TableBody>
            </Table>
          ) : null}

          {showLines ? (
            <Table aria-label={t('trade.invoices.lines.title')} data-testid='invoicing-lines'>
              <TableHeader>
                <TableRow>
                  <TableHead>{t('trade.invoices.lines.product')}</TableHead>
                  <TableHead className='text-right'>{t('trade.invoices.lines.issued')}</TableHead>
                  <TableHead className='text-right'>{t('trade.invoices.lines.progress')}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {order.lines.map(line => {
                  const invoiced = byLine.get(line.id) ?? 0;
                  const left = Math.max(0, subQty(line.issuedBase, invoiced));
                  return (
                    <TableRow key={line.id} data-testid={`invoicing-line-${line.id}`}>
                      <TableCell>
                        {line.name}
                        <span className='type-mono type-caption ml-2 text-muted-foreground'>{line.sku}</span>
                      </TableCell>
                      <TableCell className='text-right tabular-nums'>{formatNumber(line.issuedBase)}</TableCell>
                      <TableCell className='text-right tabular-nums' data-testid={`invoicing-progress-${line.id}`}>
                        <ProgressValue line={line} invoiced={invoiced} remaining={left} />
                      </TableCell>
                    </TableRow>
                  );
                })}
              </TableBody>
            </Table>
          ) : null}
          {invoicing && invoicing.invoices.some(i => i.kind !== 'PROFORMA') ? (
            <p className='type-caption text-muted-foreground' data-testid='vat-note'>
              {t('trade.invoices.vatNote')}
            </p>
          ) : null}
        </div>
      </Section>
      <IssueInvoiceDialog
        open={dialog === 'PROFORMA' || dialog === 'DIRECT'}
        onOpenChange={next => !next && setDialog(null)}
        salesOrderId={order.id}
        kind={dialog === 'PROFORMA' ? 'PROFORMA' : 'DIRECT'}
      />
      <AdvanceInvoiceDialog
        open={dialog === 'ADVANCE'}
        onOpenChange={next => !next && setDialog(null)}
        salesOrderId={order.id}
        counterpartyId={order.counterpartyId ?? null}
        orderGross={order.totalGross == null ? null : order.totalGross.toFixed(2)}
        advancesGross={invoicing?.advancesGross ?? '0.00'}
      />
    </>
  );
}
