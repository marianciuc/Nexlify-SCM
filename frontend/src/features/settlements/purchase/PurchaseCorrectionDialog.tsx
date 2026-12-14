import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useIdempotencyKey } from '@/api/billing/idempotency';
import { useCorrectPurchaseInvoice } from '@/api/billing/purchase-invoices';
import type { PurchaseInvoiceView } from '@/api/billing/settlements-types';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Input } from '@/components/ui/input';
import { Textarea } from '@/components/ui/textarea';
import { formatMoney, fromIsoDay, toIsoDay } from '@/lib/format';

import { SettlementOutcomeUnknownNote } from '../OutcomeUnknownNote';
import { warsawToday } from '../payments/payment-dialog-model';
import { revealFirstProblem } from '../reveal-problem';
import { useSettlementError } from '../settlement-errors';

import { emptyCorrection, normalizeAmount, problemText, sumOf, toCorrectionInput, validateCorrection, type CorrectionField, type CorrectionForm } from './purchase-model';

export interface PurchaseCorrectionDialogProps {
  invoice: PurchaseInvoiceView;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/**
 * The supplier's correction of a registered invoice: its own number and date, signed net, VAT and gross (a credit note is
 * negative; net + vat = gross is checked in grosze) and the reason. One `Idempotency-Key` per opening.
 */
export function PurchaseCorrectionDialog(props: PurchaseCorrectionDialogProps) {
  return props.open ? <PurchaseCorrectionDialogBody {...props} /> : null;
}

function PurchaseCorrectionDialogBody({ invoice, onOpenChange }: PurchaseCorrectionDialogProps) {
  const { t } = useTranslation();
  const toError = useSettlementError();
  const correct = useCorrectPurchaseInvoice();
  const keys = useIdempotencyKey();
  const [form, setForm] = React.useState<CorrectionForm>(emptyCorrection);
  const [submitted, setSubmitted] = React.useState(false);
  const today = warsawToday();
  const patch = (next: Partial<CorrectionForm>) => setForm(current => ({ ...current, ...next }));
  const problems = validateCorrection(form, today, invoice.issueDate);
  const frozen = keys.locked || correct.isPending;
  const shown = (field: CorrectionField) => (submitted ? problemText(t, problems[field]) : undefined);
  const sum = sumOf(form.net, form.vat, true);
  const operationError = correct.error ? toError(correct.error) : null;

  React.useEffect(() => {
    if (correct.error) revealFirstProblem();
  }, [correct.error]);

  const submit = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSubmitted(true);
    if (Object.keys(problems).length > 0) {
      revealFirstProblem();
      return;
    }
    const sent = keys.send(toCorrectionInput(form));
    correct.mutate(
      { id: invoice.id, input: sent.body, idempotencyKey: sent.key },
      {
        onError: failure => keys.failed(failure),
        onSuccess: () => {
          keys.settled();
          toast.success(t('settlement.purchase.correction.saved', { number: sent.body.number }));
          onOpenChange(false);
        },
      }
    );
  };

  const money = (field: 'net' | 'vat' | 'gross', label: string) => (
    <Field label={label} required error={shown(field)}>
      <Input value={form[field]} onChange={e => patch({ [field]: e.target.value })} disabled={frozen} inputMode='text' suffix='zł' aria-label={label} className='text-right tabular-nums' />
    </Field>
  );

  return (
    <FormDialog
      open
      onOpenChange={onOpenChange}
      size='md'
      title={t('settlement.purchase.correction.title', { number: invoice.number })}
      description={t('settlement.purchase.correction.description', { supplier: invoice.counterparty.name })}
      submitLabel={keys.locked ? t('settlement.purchase.retry') : t('settlement.purchase.correction.submit')}
      onSubmit={submit}
      submitting={correct.isPending}
      error={operationError}
    >
      <div className='flex flex-col gap-4'>
        {keys.locked ? <SettlementOutcomeUnknownNote /> : null}
        <div className='grid gap-4 sm:grid-cols-2'>
          <Field label={t('settlement.purchase.correction.number')} required error={shown('number')}>
            <Input value={form.number} onChange={e => patch({ number: e.target.value })} disabled={frozen} maxLength={64} aria-label={t('settlement.purchase.correction.number')} />
          </Field>
          <Field label={t('settlement.purchase.fields.issueDate')} required error={shown('issueDate')}>
            <DatePicker
              mode='single'
              value={form.issueDate ? fromIsoDay(form.issueDate) : undefined}
              onChange={date => patch({ issueDate: date ? toIsoDay(date) : '' })}
              disabled={frozen}
              disabledDays={[{ before: fromIsoDay(invoice.issueDate) }, { after: fromIsoDay(today) }]}
              aria-label={t('settlement.purchase.fields.issueDate')}
            />
          </Field>
        </div>
        <p className='type-caption text-muted-foreground'>{t('settlement.purchase.correction.signedHint')}</p>
        <div className='grid gap-4 sm:grid-cols-3'>
          {money('net', t('settlement.purchase.fields.net'))}
          {money('vat', t('settlement.purchase.fields.vat'))}
          {money('gross', t('settlement.purchase.fields.gross'))}
        </div>
        {sum !== null && normalizeAmount(form.gross, true) === null ? (
          <p className='type-caption text-muted-foreground'>{t('settlement.purchase.correction.sumHint', { sum: formatMoney(sum) })}</p>
        ) : null}
        <Field label={t('settlement.purchase.correction.reason')} required error={shown('reason')}>
          <Textarea value={form.reason} onChange={e => patch({ reason: e.target.value })} disabled={frozen} rows={3} aria-label={t('settlement.purchase.correction.reason')} />
        </Field>
      </div>
    </FormDialog>
  );
}
