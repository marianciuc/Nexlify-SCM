import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCorrectionProposal, useCreateCorrection, useFreshDirectInvoices, useIdempotencyKey } from '@/api/billing/direct-invoices';
import type { CorrectionInput, DirectInvoiceView } from '@/api/billing/direct-invoices-types';
import { Notice } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Textarea } from '@/components/ui/textarea';
import { formatMoney, formatNumber } from '@/lib/format';

import {
  afterNetOf,
  currentLines,
  fieldChanges,
  previewCorrection,
  rowChanged,
  rowErrors,
  rowOf,
  VAT_CODES,
  type CorrectionRowState,
} from './correction-model';
import { useInvoiceError } from './invoice-labels';
import { OutcomeUnknownNote } from './OutcomeUnknownNote';

const REASON_MAX = 255;
const vatLabel = (code: string) => (/^\d+$/.test(code) ? `${code}%` : code);

type Typed = Partial<Pick<CorrectionRowState, 'quantity' | 'unitPriceNet' | 'vatCode'>>;

export interface CorrectionDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** The invoice to correct (a VAT, settlement or advance invoice). */
  invoice: DirectInvoiceView;
  onCreated?: (correction: DirectInvoiceView) => void;
}

/**
 * Line-level correction of an invoice. The lines are shown in their CURRENT state (after the corrections issued so
 * far); quantity only goes down (>= 0), price and VAT code may change either way (an advance keeps its VAT codes: it
 * is a correction of the advance amount). "Korekta do zera" zeroes every line. After a WZ storno the quantities start
 * from the server's proposal. The preview is display only: the server computes the correction. One `Idempotency-Key`
 * per opened dialog.
 */
export function CorrectionDialog({ open, onOpenChange, invoice, onCreated }: CorrectionDialogProps) {
  const { t } = useTranslation();
  const toError = useInvoiceError();
  const create = useCreateCorrection();
  // Opening always reads the invoice and its corrections again (the card may be older than the server): nothing can
  // be edited or sent until those reads have landed. Once they have, the dialog works on that SNAPSHOT: a later
  // background refetch (focus, reconnect, a poll of the card) never changes the lines or resets what was typed.
  const [openedAt, setOpenedAt] = React.useState(Number.POSITIVE_INFINITY);
  const [snapshot, setSnapshot] = React.useState<{ invoice: DirectInvoiceView; corrections: DirectInvoiceView[] } | null>(null);
  const settled = (q: { dataUpdatedAt: number; isFetching: boolean }) => q.dataUpdatedAt >= openedAt && !q.isFetching;
  const [own] = useFreshDirectInvoices([invoice.id], open && snapshot === null);
  const ownReady = open && snapshot === null && own !== undefined && settled(own) && !own.isError;
  const earlier = useFreshDirectInvoices(ownReady ? (own?.data?.corrections ?? []).map(c => c.id) : [], ownReady);
  const subject = snapshot?.invoice ?? own?.data ?? invoice;
  const advance = subject.kind === 'ADVANCE';
  const proposal = useCorrectionProposal(invoice.id, { enabled: open && invoice.kind === 'DIRECT' });
  const [typed, setTyped] = React.useState<Record<string, Typed>>({});
  const [zeroAll, setZeroAll] = React.useState(false);
  const [reason, setReason] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);
  const keys = useIdempotencyKey();
  const seeded = React.useRef(false);

  React.useEffect(() => {
    setSnapshot(null);
    if (!open) {
      setOpenedAt(Number.POSITIVE_INFINITY);
      return;
    }
    setOpenedAt(Date.now());
    keys.reset();
    seeded.current = false;
    setTyped({});
    setZeroAll(false);
    setReason('');
    setSubmitted(false);
    create.reset();
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps

  const allLanded = ownReady && earlier.every(q => settled(q) && !q.isError);
  React.useEffect(() => {
    if (!allLanded || !own?.data) return;
    setSnapshot({ invoice: own.data, corrections: earlier.map(q => q.data).filter((d): d is DirectInvoiceView => Boolean(d)) });
  }, [allLanded]); // eslint-disable-line react-hooks/exhaustive-deps

  const loadFailed = snapshot === null && (Boolean(own?.isError) || earlier.some(q => q.isError));
  const loading = open && snapshot === null && !loadFailed;
  const locked = keys.locked;
  const ready = snapshot !== null;
  const editable = ready && !locked && !create.isPending;
  const lines = React.useMemo(() => currentLines(subject, snapshot?.corrections ?? []), [subject, snapshot]);
  const retryLoad = () => {
    if (own?.isError) void own.refetch();
    earlier.forEach(q => q.isError && void q.refetch());
  };

  // after a WZ storno the quantities start from the proposal (unless the user already typed something)
  React.useEffect(() => {
    if (!open || !ready || seeded.current || !proposal.data) return;
    seeded.current = true;
    if (!proposal.data.changed) return;
    const known = new Set(lines.map(l => l.id));
    setTyped(prev => {
      const next = { ...prev };
      for (const p of proposal.data!.lines) {
        if (known.has(p.invoiceLineId) && !next[p.invoiceLineId]) next[p.invoiceLineId] = { quantity: p.proposedQuantity };
      }
      return next;
    });
    setReason(prev => prev || t('trade.invoices.correction.stornoReason'));
  }, [open, ready, proposal.data, lines, t]);

  const rows = lines.map(line => rowOf(line, typed[line.id]));
  const errors = rows.map(rowErrors);
  const changed = rows.filter(rowChanged);
  const preview = previewCorrection(rows, { advance });
  const reasonError = reason.trim() === '';
  const lineError = errors.some(e => e.quantity || e.price);
  const nothing = changed.length === 0 && !zeroAll;
  const proposed = proposal.data?.changed === true;

  const edit = (id: string, patch: Typed) => {
    setZeroAll(false);
    setTyped(prev => ({ ...prev, [id]: { ...prev[id], ...patch } }));
  };
  const zero = () => {
    setZeroAll(true);
    setTyped(Object.fromEntries(lines.map(l => [l.id, { quantity: '0' }])));
  };

  const submit = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSubmitted(true);
    if (reasonError || lineError || nothing) return;
    const input: CorrectionInput = zeroAll
      ? { reason: reason.trim(), zeroAll: true }
      : { reason: reason.trim(), lines: changed.map(r => ({ invoiceLineId: r.id, ...fieldChanges(r) })) };
    // while the outcome is unknown `send` returns the key and the body of the FIRST send, not the form's
    const sent = keys.send(input);
    create.mutate(
      { id: invoice.id, input: sent.body, idempotencyKey: sent.key },
      {
        onError: error => keys.failed(error),
        onSuccess: correction => {
          keys.settled();
          toast.success(t('trade.invoices.correction.created', { number: correction.number }));
          onOpenChange(false);
          onCreated?.(correction);
        },
      }
    );
  };

  const errorText = (code?: string) => (code ? t(`trade.invoices.correction.errors.${code}`) : undefined);

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='xl'
      title={t('trade.invoices.correction.title', { number: invoice.number })}
      description={t(advance ? 'trade.invoices.correction.descriptionAdvance' : 'trade.invoices.correction.description')}
      submitLabel={locked ? t('trade.invoices.outcomeUnknown.retry') : t('trade.invoices.correction.submit')}
      onSubmit={submit}
      submitting={create.isPending}
      submitDisabled={!ready || lines.length === 0}
      error={create.error ? toError(create.error) : null}
      footerStart={
        <Button type='button' variant='outline' disabled={!editable || lines.length === 0} onClick={zero}>
          {t('trade.invoices.correction.zeroAll')}
        </Button>
      }
    >
      {/* min-w-0: a grid item of the dialog's form may shrink below its table, which then scrolls inside the dialog */}
      <div className='flex min-w-0 flex-col gap-4'>
        {locked ? <OutcomeUnknownNote /> : null}
        {loadFailed ? (
          <Notice
            tone='danger'
            layout='inline'
            title={t('trade.invoices.correction.loadError')}
            role='alert'
            action={
              <Button type='button' size='sm' variant='outline' onClick={retryLoad}>
                {t('trade.invoices.retry')}
              </Button>
            }
          />
        ) : null}
        {proposed ? (
          <Notice tone='info' layout='inline' title={t('trade.invoices.correction.proposalTitle')} data-testid='correction-proposal'>
            {t('trade.invoices.correction.proposalText')}
          </Notice>
        ) : null}
        {loading ? <p className='type-body text-muted-foreground'>{t('trade.invoices.correction.loading')}</p> : null}
        {ready && lines.length === 0 ? <p className='type-body text-muted-foreground'>{t('trade.invoices.card.noLines')}</p> : null}

        {lines.length > 0 ? (
          <Table data-testid='correction-lines'>
            <TableHeader>
              <TableRow>
                <TableHead>{t('trade.invoices.card.lines.name')}</TableHead>
                <TableHead className='text-right'>{t('trade.invoices.correction.current')}</TableHead>
                <TableHead>{t('trade.invoices.correction.quantityAfter')}</TableHead>
                <TableHead>{t('trade.invoices.correction.priceAfter')}</TableHead>
                <TableHead>{t('trade.invoices.card.lines.vatCode')}</TableHead>
                <TableHead className='text-right'>{t('trade.invoices.correction.netAfter')}</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {rows.map((row, index) => {
                const line = lines[index]!;
                const e = errors[index]!;
                return (
                  <TableRow key={row.id} data-testid={`correction-row-${row.id}`}>
                    <TableCell className='min-w-40 whitespace-normal break-words align-top'>
                      {line.name}
                      {line.sku ? <span className='type-caption block text-muted-foreground'>{line.sku}</span> : null}
                    </TableCell>
                    <TableCell className='text-right tabular-nums'>
                      {formatNumber(line.quantity, { maximumFractionDigits: 3 })} {line.unit}
                    </TableCell>
                    <TableCell className='min-w-32 align-top'>
                      <Input
                        value={row.quantity}
                        inputMode='decimal'
                        disabled={!editable}
                        suffix={line.unit}
                        onChange={ev => edit(row.id, { quantity: ev.target.value })}
                        aria-label={t('trade.invoices.correction.quantityOf', { name: line.name })}
                        aria-invalid={e.quantity ? true : undefined}
                        aria-describedby={e.quantity ? `quantity-error-${row.id}` : undefined}
                        className='text-right tabular-nums'
                      />
                      {e.quantity ? (
                        <p id={`quantity-error-${row.id}`} role='alert' className='type-caption mt-1 text-destructive' data-testid={`quantity-error-${row.id}`}>
                          {errorText(e.quantity)}
                        </p>
                      ) : null}
                    </TableCell>
                    <TableCell className='min-w-32 align-top'>
                      <Input
                        value={row.unitPriceNet}
                        inputMode='decimal'
                        disabled={!editable}
                        suffix='zł'
                        onChange={ev => edit(row.id, { unitPriceNet: ev.target.value })}
                        aria-label={t('trade.invoices.correction.priceOf', { name: line.name })}
                        aria-invalid={e.price ? true : undefined}
                        aria-describedby={e.price ? `price-error-${row.id}` : undefined}
                        className='text-right tabular-nums'
                      />
                      {e.price ? (
                        <p id={`price-error-${row.id}`} role='alert' className='type-caption mt-1 text-destructive' data-testid={`price-error-${row.id}`}>
                          {errorText(e.price)}
                        </p>
                      ) : null}
                    </TableCell>
                    <TableCell className='align-top'>
                      <Select value={row.vatCode} onValueChange={v => edit(row.id, { vatCode: v })} disabled={advance || !editable}>
                        <SelectTrigger className='w-24' aria-label={t('trade.invoices.correction.vatOf', { name: line.name })}>
                          <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                          {VAT_CODES.map(code => (
                            <SelectItem key={code} value={code}>
                              {vatLabel(code)}
                            </SelectItem>
                          ))}
                        </SelectContent>
                      </Select>
                    </TableCell>
                    <TableCell className='text-right tabular-nums align-top'>{formatMoney(afterNetOf(row))}</TableCell>
                  </TableRow>
                );
              })}
            </TableBody>
          </Table>
        ) : null}

        {lines.length > 0 ? (
          <Field
            label={t('trade.invoices.correction.reason')}
            required
            hint={t('trade.invoices.correction.reasonHint')}
            error={submitted && reasonError ? t('trade.invoices.correction.errors.reasonRequired') : undefined}
          >
            <Textarea
              value={reason}
              onChange={ev => setReason(ev.target.value)}
              disabled={!editable}
              maxLength={REASON_MAX}
              rows={2}
              aria-label={t('trade.invoices.correction.reason')}
            />
          </Field>
        ) : null}

        {submitted && nothing && !reasonError && !lineError ? (
          <p role='alert' className='type-caption text-destructive' data-testid='correction-empty'>
            {t('trade.invoices.correction.errors.nothingChanged')}
          </p>
        ) : null}

        {lines.length > 0 ? (
          <div data-testid='correction-preview'>
            <p className='type-body-strong mb-2'>{t('trade.invoices.correction.preview')}</p>
            {preview.perRate.length === 0 ? (
              <p className='type-caption text-muted-foreground'>{t('trade.invoices.correction.previewEmpty')}</p>
            ) : (
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>{t('trade.invoices.card.lines.vatCode')}</TableHead>
                    <TableHead className='text-right'>{t('trade.invoices.card.totals.diff.net')}</TableHead>
                    <TableHead className='text-right'>{t('trade.invoices.card.totals.diff.vat')}</TableHead>
                    <TableHead className='text-right'>{t('trade.invoices.card.totals.diff.gross')}</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {preview.perRate.map(r => (
                    <TableRow key={r.vatCode} data-testid={`preview-rate-${r.vatCode}`}>
                      <TableCell>{vatLabel(r.vatCode)}</TableCell>
                      <TableCell className='text-right tabular-nums'>{formatMoney(r.net)}</TableCell>
                      <TableCell className='text-right tabular-nums'>{formatMoney(r.vat)}</TableCell>
                      <TableCell className='text-right tabular-nums'>{formatMoney(r.gross)}</TableCell>
                    </TableRow>
                  ))}
                  <TableRow data-testid='preview-total'>
                    <TableCell className='type-body-strong'>{t('trade.invoices.card.totals.diff.sum')}</TableCell>
                    <TableCell className='text-right tabular-nums type-body-strong'>{formatMoney(preview.net)}</TableCell>
                    <TableCell className='text-right tabular-nums type-body-strong'>{formatMoney(preview.vat)}</TableCell>
                    <TableCell className='text-right tabular-nums type-body-strong'>{formatMoney(preview.gross)}</TableCell>
                  </TableRow>
                </TableBody>
              </Table>
            )}
            <p className='type-caption mt-2 text-muted-foreground'>{t('trade.invoices.correction.previewNote')}</p>
          </div>
        ) : null}
      </div>
    </FormDialog>
  );
}
