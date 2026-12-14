import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { downloadSettlementFile } from '@/api/billing/settlements';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Input } from '@/components/ui/input';

import { useSettlementError } from '../settlement-errors';

export const DUNNING_MIN_DAYS = 1;
export const DUNNING_MAX_DAYS = 30;
export const DUNNING_DEFAULT_DAYS = 7;

export interface DunningDialogProps {
  counterpartyId: string;
  counterpartyName: string;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** "Wezwanie do zapłaty": the deadline in days (1–30) and the PDF of the overdue receivables. Mounted only while open. */
export function DunningDialog(props: DunningDialogProps) {
  return props.open ? <DunningDialogBody {...props} /> : null;
}

function DunningDialogBody({ counterpartyId, counterpartyName, onOpenChange }: DunningDialogProps) {
  const { t } = useTranslation();
  const toError = useSettlementError();
  const [days, setDays] = React.useState(String(DUNNING_DEFAULT_DAYS));
  const [submitted, setSubmitted] = React.useState(false);
  const [pending, setPending] = React.useState(false);
  const [error, setError] = React.useState<unknown>(null);
  const value = /^\d{1,3}$/.test(days.trim()) ? Number(days.trim()) : NaN;
  const valid = Number.isInteger(value) && value >= DUNNING_MIN_DAYS && value <= DUNNING_MAX_DAYS;

  const submit = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSubmitted(true);
    if (!valid) return;
    setPending(true);
    setError(null);
    try {
      await downloadSettlementFile('dunning', { counterpartyId, deadlineDays: value });
      toast.success(t('settlement.dunning.downloaded'));
      onOpenChange(false);
    } catch (failure) {
      setError(failure);
    } finally {
      setPending(false);
    }
  };

  return (
    <FormDialog
      open
      onOpenChange={onOpenChange}
      size='sm'
      title={t('settlement.dunning.title')}
      description={t('settlement.dunning.description', { name: counterpartyName })}
      submitLabel={t('settlement.dunning.submit')}
      onSubmit={event => void submit(event)}
      submitting={pending}
      error={error ? toError(error) : null}
    >
      <Field label={t('settlement.dunning.deadline')} required error={submitted && !valid ? t('settlement.dunning.deadlineInvalid', { min: DUNNING_MIN_DAYS, max: DUNNING_MAX_DAYS }) : undefined} hint={t('settlement.dunning.deadlineHint')}>
        <Input type='number' inputMode='numeric' min={DUNNING_MIN_DAYS} max={DUNNING_MAX_DAYS} step={1} value={days} onChange={e => setDays(e.target.value)} disabled={pending} aria-label={t('settlement.dunning.deadline')} className='text-right tabular-nums' />
      </Field>
    </FormDialog>
  );
}
