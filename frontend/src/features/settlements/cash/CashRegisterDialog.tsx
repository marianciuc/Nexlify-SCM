import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useIdempotencyKey } from '@/api/billing/idempotency';
import { useSaveCashRegister } from '@/api/billing/settlements';
import type { CashRegisterInput, CashRegisterView } from '@/api/billing/settlements-types';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Input } from '@/components/ui/input';
import { Textarea } from '@/components/ui/textarea';
import { fromIsoDay, toIsoDay } from '@/lib/format';

import { SettlementOutcomeUnknownNote } from '../OutcomeUnknownNote';
import { normalizeMoney, warsawToday } from '../payments/payment-dialog-model';
import { useSettlementError } from '../settlement-errors';

export interface CashRegisterDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Edit this register; none = a new one. */
  register?: CashRegisterView;
  onSaved?: (register: CashRegisterView) => void;
}

interface Form {
  code: string;
  name: string;
  openingDate: string;
  openingBalance: string;
  note: string;
}

type FormErrors = Partial<Record<keyof Form, string>>;

const CODE = /^[A-Z0-9]{1,6}$/;

/** `0` is allowed here (the opening balance is ≥ 0), unlike a payment amount. */
const balanceOk = (raw: string) => (raw.trim() === '' ? false : /^\d{1,13}([.,]\d{1,2})?$/.test(raw.replace(/\s/g, '')));
const balanceText = (raw: string) => normalizeMoney(raw) ?? (balanceOk(raw) ? '0.00' : raw.trim());

export function cashRegisterErrors(form: Form, today: string): FormErrors {
  const errors: FormErrors = {};
  if (!CODE.test(form.code.trim())) errors.code = 'codeInvalid';
  if (!form.name.trim()) errors.name = 'nameRequired';
  if (!form.openingDate) errors.openingDate = 'dateRequired';
  else if (form.openingDate > today) errors.openingDate = 'dateFuture';
  if (!balanceOk(form.openingBalance)) errors.openingBalance = 'balanceInvalid';
  return errors;
}

/** "Nowa kasa" / "Edytuj kasę": code (immutable once saved), name, opening date and balance (locked once the register has documents). */
export function CashRegisterDialog(props: CashRegisterDialogProps) {
  return props.open ? <CashRegisterDialogBody {...props} /> : null;
}

function CashRegisterDialogBody({ onOpenChange, register, onSaved }: CashRegisterDialogProps) {
  const { t } = useTranslation();
  const toError = useSettlementError();
  const save = useSaveCashRegister();
  const keys = useIdempotencyKey();
  const today = warsawToday();
  const [form, setForm] = React.useState<Form>(() => ({
    code: register?.code ?? '',
    name: register?.name ?? '',
    openingDate: register?.openingDate ?? today,
    openingBalance: register?.openingBalance ?? '0.00',
    note: register?.note ?? '',
  }));
  const [submitted, setSubmitted] = React.useState(false);
  const set = (patch: Partial<Form>) => setForm(current => ({ ...current, ...patch }));
  const errors = cashRegisterErrors(form, today);
  const editing = Boolean(register);
  const openingLocked = editing && !register!.actions.canEdit;
  const frozen = keys.locked || save.isPending;
  const show = (key: keyof Form) => (submitted && errors[key] ? t(`settlement.cash.form.errors.${errors[key]}`) : undefined);

  const submit = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSubmitted(true);
    if (Object.keys(errors).length > 0) return;
    const input: CashRegisterInput = {
      code: form.code.trim(),
      name: form.name.trim(),
      openingDate: form.openingDate,
      openingBalance: balanceText(form.openingBalance),
      note: form.note.trim() || null,
    };
    const sent = keys.send(input);
    save.mutate(
      { id: register?.id, input: sent.body, idempotencyKey: sent.key },
      {
        onError: failure => keys.failed(failure),
        onSuccess: saved => {
          keys.settled();
          toast.success(t(editing ? 'settlement.cash.form.updated' : 'settlement.cash.form.created', { code: saved.code }));
          onOpenChange(false);
          onSaved?.(saved);
        },
      }
    );
  };

  return (
    <FormDialog
      open
      onOpenChange={onOpenChange}
      size='md'
      title={t(editing ? 'settlement.cash.form.titleEdit' : 'settlement.cash.form.titleNew')}
      description={t('settlement.cash.form.description')}
      submitLabel={keys.locked ? t('settlement.payment.retry') : t(editing ? 'settlement.cash.form.submitEdit' : 'settlement.cash.form.submitNew')}
      onSubmit={submit}
      submitting={save.isPending}
      error={save.error ? toError(save.error) : null}
    >
      <div className='flex flex-col gap-4'>
        {keys.locked ? <SettlementOutcomeUnknownNote /> : null}
        <div className='grid gap-4 sm:grid-cols-[8rem_minmax(0,1fr)]'>
          <Field label={t('settlement.cash.form.code')} required error={show('code')} hint={editing ? t('settlement.cash.form.codeLocked') : t('settlement.cash.form.codeHint')}>
            <Input
              value={form.code}
              onChange={e => set({ code: e.target.value.toUpperCase() })}
              disabled={frozen || editing}
              maxLength={6}
              aria-label={t('settlement.cash.form.code')}
              className='type-mono'
            />
          </Field>
          <Field label={t('settlement.cash.form.name')} required error={show('name')}>
            <Input value={form.name} onChange={e => set({ name: e.target.value })} disabled={frozen} maxLength={120} aria-label={t('settlement.cash.form.name')} />
          </Field>
        </div>
        <div className='grid gap-4 sm:grid-cols-2'>
          <Field label={t('settlement.cash.form.openingDate')} required error={show('openingDate')}>
            <DatePicker
              mode='single'
              value={form.openingDate ? fromIsoDay(form.openingDate) : undefined}
              onChange={date => set({ openingDate: date ? toIsoDay(date) : '' })}
              disabled={frozen || openingLocked}
              disabledDays={{ after: fromIsoDay(today) }}
              aria-label={t('settlement.cash.form.openingDate')}
            />
          </Field>
          <Field label={t('settlement.cash.form.openingBalance')} required error={show('openingBalance')}>
            <Input
              value={form.openingBalance}
              onChange={e => set({ openingBalance: e.target.value })}
              disabled={frozen || openingLocked}
              inputMode='decimal'
              suffix='zł'
              aria-label={t('settlement.cash.form.openingBalance')}
              className='text-right tabular-nums'
            />
          </Field>
        </div>
        <Field label={t('settlement.cash.form.note')} hint={t('settlement.cash.form.noteHint')}>
          <Textarea value={form.note} onChange={e => set({ note: e.target.value })} disabled={frozen} rows={2} maxLength={255} aria-label={t('settlement.cash.form.note')} />
        </Field>
        {openingLocked ? <p className='type-caption text-muted-foreground'>{t('settlement.cash.form.openingLocked')}</p> : null}
      </div>
    </FormDialog>
  );
}
