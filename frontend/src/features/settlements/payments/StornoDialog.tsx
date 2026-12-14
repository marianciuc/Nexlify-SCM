import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useIdempotencyKey } from '@/api/billing/idempotency';
import { useCashRegister, useStornoPayment } from '@/api/billing/settlements';
import type { PaymentView } from '@/api/billing/settlements-types';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Textarea } from '@/components/ui/textarea';
import { formatDate, fromIsoDay, toIsoDay } from '@/lib/format';

import { SettlementOutcomeUnknownNote } from '../OutcomeUnknownNote';
import { REASON_MAX } from '../ReasonDialog';
import { useSettlementError } from '../settlement-errors';

import { validateStornoDate } from './allocate-model';
import { warsawToday } from './payment-dialog-model';

export interface StornoDialogProps {
  payment: PaymentView;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/**
 * Black storno of a cash document of a closed report: the opposite document is dated in the open period of the register
 * (today by default, never before the register's open-from day). One `Idempotency-Key` per opening; mounted only while open.
 */
export function StornoDialog(props: StornoDialogProps) {
  return props.open ? <StornoDialogBody {...props} /> : null;
}

function StornoDialogBody({ payment, onOpenChange }: StornoDialogProps) {
  const { t } = useTranslation();
  const toError = useSettlementError();
  const storno = useStornoPayment();
  const keys = useIdempotencyKey();
  const register = useCashRegister(payment.register?.id);
  const openFrom = register.data?.openFrom;
  const today = warsawToday();
  const [date, setDate] = React.useState(today);
  const [reason, setReason] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);
  const trimmed = reason.trim();
  const reasonProblem = !trimmed ? t('settlement.reason.required') : trimmed.length > REASON_MAX ? t('settlement.reason.tooLong', { max: REASON_MAX }) : undefined;
  const dateProblem = validateStornoDate(date, today, openFrom);
  const frozen = keys.locked || storno.isPending;

  const submit = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSubmitted(true);
    if (reasonProblem || dateProblem) return;
    const sent = keys.send({ date, reason: trimmed });
    storno.mutate(
      { id: payment.id, input: sent.body, idempotencyKey: sent.key },
      {
        onError: failure => keys.failed(failure),
        onSuccess: view => {
          keys.settled();
          toast.success(t('settlement.storno.saved', { number: view.number }));
          onOpenChange(false);
        },
      }
    );
  };

  const openFromLabel = openFrom ? formatDate(openFrom) : '';
  return (
    <FormDialog
      open
      onOpenChange={onOpenChange}
      title={t('settlement.storno.title', { number: payment.number })}
      description={t('settlement.storno.description', { opposite: payment.docType === 'KP' ? 'KW' : 'KP' })}
      submitLabel={keys.locked ? t('settlement.reason.retry') : t('settlement.storno.submit')}
      destructive
      onSubmit={submit}
      submitting={storno.isPending}
      error={storno.error ? toError(storno.error) : null}
    >
      <div className='flex flex-col gap-4'>
        {keys.locked ? <SettlementOutcomeUnknownNote /> : null}
        <Field
          label={t('settlement.storno.date')}
          required
          hint={openFrom ? t('settlement.storno.dateHint', { date: openFromLabel }) : undefined}
          error={dateProblem && (submitted || dateProblem !== 'dateRequired') ? t(`settlement.payment.errors.${dateProblem}`, { openFrom: openFromLabel }) : undefined}
        >
          <DatePicker
            mode='single'
            value={date ? fromIsoDay(date) : undefined}
            onChange={picked => setDate(picked ? toIsoDay(picked) : '')}
            disabled={frozen}
            disabledDays={[{ after: fromIsoDay(today) }, ...(openFrom ? [{ before: fromIsoDay(openFrom) }] : [])]}
            aria-label={t('settlement.storno.date')}
          />
        </Field>
        <Field label={t('settlement.reason.label')} required error={submitted ? reasonProblem : undefined} hint={t('settlement.reason.hint')}>
          <Textarea value={reason} onChange={e => setReason(e.target.value)} disabled={frozen} rows={3} aria-label={t('settlement.reason.label')} />
        </Field>
      </div>
    </FormDialog>
  );
}
