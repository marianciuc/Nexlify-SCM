import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useIdempotencyKey } from '@/api/billing/idempotency';
import { useSavePurchaseInvoice } from '@/api/billing/purchase-invoices';
import type { PurchaseInvoiceView } from '@/api/billing/settlements-types';
import { Notice } from '@/components/feedback/Notice';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import { Textarea } from '@/components/ui/textarea';
import { CounterpartyPicker } from '@/features/trade/counterparties/CounterpartyPicker';
import { formatMoney, fromIsoDay, toIsoDay } from '@/lib/format';

import { SettlementOutcomeUnknownNote } from '../OutcomeUnknownNote';
import { warsawToday } from '../payments/payment-dialog-model';
import { revealFirstProblem } from '../reveal-problem';
import { useSettlementError } from '../settlement-errors';

import { emptyForm, formOf, MAX_DUE, MIN_DATE, normalizeAmount, problemText, sumOf, toInvoiceInput, validateInvoice, type PurchaseField, type PurchaseForm } from './purchase-model';

export interface PurchaseInvoiceDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Given = edit this invoice (the supplier is fixed; amounts only while `actions.canEditAmounts`); absent = register a new one. */
  invoice?: PurchaseInvoiceView;
  onDone?: (view: PurchaseInvoiceView) => void;
}

/** Registers a supplier invoice (number, dates, net/VAT/gross in grosze, MPP, note) or edits one. One `Idempotency-Key` per opening; mounted only while open. */
export function PurchaseInvoiceDialog(props: PurchaseInvoiceDialogProps) {
  return props.open ? <PurchaseInvoiceDialogBody {...props} /> : null;
}

function PurchaseInvoiceDialogBody({ onOpenChange, invoice, onDone }: PurchaseInvoiceDialogProps) {
  const { t } = useTranslation();
  const toError = useSettlementError();
  const save = useSavePurchaseInvoice();
  const keys = useIdempotencyKey();
  const editing = Boolean(invoice);
  const [form, setForm] = React.useState<PurchaseForm>(() => (invoice ? formOf(invoice) : emptyForm()));
  const [submitted, setSubmitted] = React.useState(false);
  const today = warsawToday();
  const patch = (next: Partial<PurchaseForm>) => setForm(current => ({ ...current, ...next }));
  const amountsLocked = editing && !invoice!.actions.canEditAmounts;
  const problems = validateInvoice(form, today, amountsLocked);
  const frozen = keys.locked || save.isPending;
  const shown = (field: PurchaseField) => (submitted ? problemText(t, problems[field]) : undefined);
  const sum = sumOf(form.net, form.vat, false);
  const operationError = save.error ? toError(save.error) : null;

  React.useEffect(() => {
    if (save.error) revealFirstProblem();
  }, [save.error]);

  const submit = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSubmitted(true);
    if (Object.keys(problems).length > 0) {
      revealFirstProblem();
      return;
    }
    const sent = keys.send(toInvoiceInput(form, invoice?.purchaseOrder?.id ?? null));
    save.mutate(
      { id: invoice?.id, input: sent.body, idempotencyKey: sent.key },
      {
        onError: failure => keys.failed(failure),
        onSuccess: view => {
          keys.settled();
          toast.success(t(editing ? 'settlement.purchase.dialog.updated' : 'settlement.purchase.dialog.registered', { number: view.number }));
          onOpenChange(false);
          onDone?.(view);
        },
      }
    );
  };

  const money = (field: 'net' | 'vat' | 'gross', label: string) => (
    <Field label={label} required error={shown(field)}>
      <Input value={form[field]} onChange={e => patch({ [field]: e.target.value })} disabled={frozen || amountsLocked} inputMode='decimal' suffix='zł' aria-label={label} className='text-right tabular-nums' />
    </Field>
  );
  const date = (field: 'issueDate' | 'receivedDate' | 'dueDate', label: string, required: boolean, disabledDays: Array<{ before: Date } | { after: Date }>) => (
    <Field label={label} required={required} error={shown(field)}>
      <DatePicker mode='single' value={form[field] ? fromIsoDay(form[field]) : undefined} onChange={d => patch({ [field]: d ? toIsoDay(d) : '' })} disabled={frozen} disabledDays={disabledDays} aria-label={label} />
    </Field>
  );
  const issue = form.issueDate ? fromIsoDay(form.issueDate) : undefined;
  const after = { after: fromIsoDay(today) };
  const before = { before: issue ?? fromIsoDay(MIN_DATE) };

  return (
    <FormDialog
      open
      onOpenChange={onOpenChange}
      size='lg'
      title={editing ? t('settlement.purchase.dialog.editTitle', { number: invoice!.number }) : t('settlement.purchase.dialog.newTitle')}
      description={t(editing ? 'settlement.purchase.dialog.editDescription' : 'settlement.purchase.dialog.newDescription')}
      submitLabel={keys.locked ? t('settlement.purchase.retry') : t(editing ? 'settlement.purchase.dialog.save' : 'settlement.purchase.dialog.register')}
      onSubmit={submit}
      submitting={save.isPending}
      error={operationError}
    >
      <div className='flex flex-col gap-4'>
        {keys.locked ? <SettlementOutcomeUnknownNote /> : null}
        <Field label={t('settlement.purchase.fields.supplier')} required error={shown('counterpartyId')}>
          <CounterpartyPicker value={form.counterpartyId || null} onChange={c => patch({ counterpartyId: c?.id ?? '' })} kind='SUPPLIER' clearable={false} disabled={frozen || editing} aria-label={t('settlement.purchase.fields.supplier')} />
        </Field>
        <div className='grid gap-4 sm:grid-cols-2'>
          <Field label={t('settlement.purchase.fields.number')} required error={shown('number')}>
            <Input value={form.number} onChange={e => patch({ number: e.target.value })} disabled={frozen} maxLength={64} aria-label={t('settlement.purchase.fields.number')} />
          </Field>
          <Field label={t('settlement.purchase.fields.ksef')} error={shown('ksefNumber')} hint={t('settlement.purchase.fields.ksefHint')}>
            <Input value={form.ksefNumber} onChange={e => patch({ ksefNumber: e.target.value })} disabled={frozen} maxLength={64} aria-label={t('settlement.purchase.fields.ksef')} className='type-mono' />
          </Field>
        </div>
        <div className='grid gap-4 sm:grid-cols-3'>
          {date('issueDate', t('settlement.purchase.fields.issueDate'), true, [{ before: fromIsoDay(MIN_DATE) }, after])}
          {date('receivedDate', t('settlement.purchase.fields.receivedDate'), false, [before, after])}
          {date('dueDate', t('settlement.purchase.fields.dueDate'), false, [before, { after: fromIsoDay(MAX_DUE) }])}
        </div>
        <p className='type-caption text-muted-foreground'>{t('settlement.purchase.fields.dueHint')}</p>
        {amountsLocked ? (
          <Notice tone='info' layout='inline' title={t('settlement.purchase.dialog.amountsLockedTitle')}>
            {t('settlement.purchase.dialog.amountsLocked')}
          </Notice>
        ) : null}
        <div className='grid gap-4 sm:grid-cols-3'>
          {money('net', t('settlement.purchase.fields.net'))}
          {money('vat', t('settlement.purchase.fields.vat'))}
          {money('gross', t('settlement.purchase.fields.gross'))}
        </div>
        {!amountsLocked && sum !== null && normalizeAmount(form.gross, false) === null ? (
          <p className='type-caption text-muted-foreground'>{t('settlement.purchase.dialog.sumHint', { sum: formatMoney(sum) })}</p>
        ) : null}
        <label className='type-body flex items-center gap-2'>
          <Checkbox checked={form.splitPayment} onCheckedChange={checked => patch({ splitPayment: checked === true })} disabled={frozen || amountsLocked} />
          {t('settlement.purchase.fields.splitPayment')}
        </label>
        <Field label={t('settlement.purchase.fields.note')} error={shown('note')}>
          <Textarea value={form.note} onChange={e => patch({ note: e.target.value })} disabled={frozen} rows={2} aria-label={t('settlement.purchase.fields.note')} />
        </Field>
      </div>
    </FormDialog>
  );
}
