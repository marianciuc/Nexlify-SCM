import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useIdempotencyKey } from '@/api/billing/idempotency';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { Textarea } from '@/components/ui/textarea';

import { SettlementOutcomeUnknownNote } from './OutcomeUnknownNote';
import { useSettlementError } from './settlement-errors';

export const REASON_MAX = 255;

export interface ReasonDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** "Otwórz raport RK/K1/2026/001 ponownie" — the question with its object. */
  title: React.ReactNode;
  description?: React.ReactNode;
  /** Verb + object of the confirm button ("Otwórz ponownie"). */
  confirmLabel: string;
  /** Label of the reason field; defaults to "Powód". */
  reasonLabel?: string;
  destructive?: boolean;
  /**
   * Runs the request (`mutateAsync` of the settlement hook). The `Idempotency-Key` belongs to this opening of the dialog:
   * it stays the same while the outcome is unknown ("Spróbuj ponownie" resends the first reason) and is new after a
   * definite answer. A rejected promise keeps the dialog open and shows the error.
   */
  onConfirm: (reason: string, idempotencyKey: string) => Promise<unknown>;
}

/** A dialog that asks for a reason (1–255 characters) before an action — reopen a report, cancel, storno, release. */
export function ReasonDialog(props: ReasonDialogProps) {
  return props.open ? <ReasonDialogBody {...props} /> : null;
}

function ReasonDialogBody({ onOpenChange, title, description, confirmLabel, reasonLabel, destructive, onConfirm }: ReasonDialogProps) {
  const { t } = useTranslation();
  const toError = useSettlementError();
  const keys = useIdempotencyKey();
  const [reason, setReason] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);
  const [pending, setPending] = React.useState(false);
  const [error, setError] = React.useState<unknown>(null);
  const trimmed = reason.trim();
  const problem = !trimmed ? t('settlement.reason.required') : trimmed.length > REASON_MAX ? t('settlement.reason.tooLong', { max: REASON_MAX }) : null;
  const frozen = keys.locked || pending;

  const submit = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSubmitted(true);
    if (problem) return;
    const sent = keys.send({ reason: trimmed });
    setPending(true);
    setError(null);
    try {
      await onConfirm(sent.body.reason, sent.key);
      keys.settled();
      onOpenChange(false);
    } catch (failure) {
      keys.failed(failure);
      setError(failure);
    } finally {
      setPending(false);
    }
  };

  return (
    <FormDialog
      open
      onOpenChange={onOpenChange}
      title={title}
      description={description}
      submitLabel={keys.locked ? t('settlement.reason.retry') : confirmLabel}
      destructive={destructive}
      onSubmit={event => void submit(event)}
      submitting={pending}
      error={error ? toError(error) : null}
    >
      <div className='flex flex-col gap-4'>
        {keys.locked ? <SettlementOutcomeUnknownNote /> : null}
        <Field label={reasonLabel ?? t('settlement.reason.label')} required error={submitted ? (problem ?? undefined) : undefined} hint={t('settlement.reason.hint')}>
          <Textarea value={reason} onChange={e => setReason(e.target.value)} disabled={frozen} rows={3} aria-label={reasonLabel ?? t('settlement.reason.label')} />
        </Field>
      </div>
    </FormDialog>
  );
}
