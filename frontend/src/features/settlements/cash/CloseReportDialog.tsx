import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useIdempotencyKey } from '@/api/billing/idempotency';
import { useCloseCashReport } from '@/api/billing/settlements';
import type { CashRegisterView, CashReportView } from '@/api/billing/settlements-types';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { formatDate, fromIsoDay, toIsoDay } from '@/lib/format';

import { SettlementOutcomeUnknownNote } from '../OutcomeUnknownNote';
import { warsawToday } from '../payments/payment-dialog-model';
import { useSettlementError } from '../settlement-errors';

export interface CloseReportDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  register: CashRegisterView;
  onClosed?: (report: CashReportView) => void;
}

/** "Zamknij raport": the open period of the register ends on the chosen day (from the start of the period to today). */
export function CloseReportDialog(props: CloseReportDialogProps) {
  return props.open ? <CloseReportDialogBody {...props} /> : null;
}

function CloseReportDialogBody({ onOpenChange, register, onClosed }: CloseReportDialogProps) {
  const { t } = useTranslation();
  const toError = useSettlementError();
  const close = useCloseCashReport();
  const keys = useIdempotencyKey();
  const today = warsawToday();
  const [periodTo, setPeriodTo] = React.useState(today);
  const [submitted, setSubmitted] = React.useState(false);
  const problem = !periodTo ? 'required' : periodTo > today ? 'future' : periodTo < register.openFrom ? 'before' : null;
  const frozen = keys.locked || close.isPending;

  const submit = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSubmitted(true);
    if (problem) return;
    const sent = keys.send({ periodTo });
    close.mutate(
      { registerId: register.id, input: sent.body, idempotencyKey: sent.key },
      {
        onError: failure => keys.failed(failure),
        onSuccess: report => {
          keys.settled();
          toast.success(t('settlement.cash.close.closed', { number: report.number }));
          onOpenChange(false);
          onClosed?.(report);
        },
      }
    );
  };

  return (
    <FormDialog
      open
      onOpenChange={onOpenChange}
      size='md'
      title={t('settlement.cash.close.title', { code: register.code })}
      description={t('settlement.cash.close.description', { from: formatDate(register.openFrom) })}
      submitLabel={keys.locked ? t('settlement.payment.retry') : t('settlement.cash.close.submit')}
      onSubmit={submit}
      submitting={close.isPending}
      error={close.error ? toError(close.error) : null}
    >
      <div className='flex flex-col gap-4'>
        {keys.locked ? <SettlementOutcomeUnknownNote /> : null}
        <Field
          label={t('settlement.cash.close.periodTo')}
          required
          hint={t('settlement.cash.close.hint', { from: formatDate(register.openFrom) })}
          error={submitted && problem ? t(`settlement.cash.close.errors.${problem}`, { from: formatDate(register.openFrom) }) : undefined}
        >
          <DatePicker
            mode='single'
            value={periodTo ? fromIsoDay(periodTo) : undefined}
            onChange={date => setPeriodTo(date ? toIsoDay(date) : '')}
            disabled={frozen}
            disabledDays={[{ after: fromIsoDay(today) }, { before: fromIsoDay(register.openFrom) }]}
            aria-label={t('settlement.cash.close.periodTo')}
          />
        </Field>
      </div>
    </FormDialog>
  );
}
