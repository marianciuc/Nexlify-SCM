import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useIdempotencyKey } from '@/api/billing/idempotency';
import { toGrosze } from '@/api/billing/invoice-money';
import { useAllocationProposal, useCashRegisters, useOpenItems, useRegisterPayment, warningsOf } from '@/api/billing/settlements';
import type { AllocationInput, PaymentDirection, PaymentMethodKind, PaymentPurpose, PaymentView, PaymentWarning } from '@/api/billing/settlements-types';
import { isApiError } from '@/api/http';
import { Notice } from '@/components/feedback/Notice';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { ToggleGroup, ToggleGroupItem } from '@/components/ui/toggle-group';
import { CounterpartyPicker } from '@/features/trade/counterparties/CounterpartyPicker';
import { formatDate, formatMoney, fromIsoDay, toIsoDay } from '@/lib/format';
import { cn } from '@/lib/utils';

import { SettlementOutcomeUnknownNote } from '../OutcomeUnknownNote';
import { useSettlementError } from '../settlement-errors';

import { AllocationRowsEditor } from './AllocationRowsEditor';
import { normalizeMoney, remaining, toInput, validate, warsawToday, type AllocationFormRow, type PaymentForm } from './payment-dialog-model';

const METHODS: PaymentMethodKind[] = ['CASH', 'BANK_TRANSFER', 'CARD', 'OTHER'];
const PURPOSES: Record<PaymentDirection, PaymentPurpose[]> = {
  IN: ['COUNTERPARTY', 'BANK_WITHDRAWAL', 'OTHER'],
  OUT: ['COUNTERPARTY', 'BANK_DEPOSIT', 'OTHER'],
};

export interface PaymentDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  direction: PaymentDirection;
  preset?: {
    method?: PaymentMethodKind;
    registerId?: string;
    counterpartyId?: string;
    purpose?: PaymentPurpose;
    amount?: string;
    /** `label` (the document number) names a row that is not among the counterparty's open items, e.g. a refund. */
    allocations?: Array<AllocationInput & { label?: string }>;
  };
  onDone?: (view: PaymentView) => void;
}

/**
 * The one dialog that registers a payment (KP/KW of a register, a bank transfer, a card or other payment) with an optional
 * allocation to the open documents of the counterparty. One `Idempotency-Key` per opening. Mounted only while open, so every
 * opening starts from the preset.
 */
export function PaymentDialog(props: PaymentDialogProps) {
  return props.open ? <PaymentDialogBody {...props} /> : null;
}

function initialForm({ direction, preset }: Pick<PaymentDialogProps, 'direction' | 'preset'>): PaymentForm {
  const purpose = preset?.purpose ?? 'COUNTERPARTY';
  return {
    direction,
    method: preset?.method ?? 'CASH',
    purpose,
    date: warsawToday(),
    registerId: preset?.registerId ?? '',
    counterpartyId: preset?.counterpartyId ?? '',
    partyName: '',
    description: '',
    bankReference: '',
    splitPayment: false,
    amount: preset?.amount ?? '',
    rows: (preset?.allocations ?? []).map(a => ({ targetType: a.targetType, targetId: a.targetId, amount: a.amount })),
  };
}

function PaymentDialogBody({ onOpenChange, direction, preset, onDone }: PaymentDialogProps) {
  const { t } = useTranslation();
  const toError = useSettlementError();
  const register = useRegisterPayment();
  const keys = useIdempotencyKey();
  const [form, setForm] = React.useState<PaymentForm>(() => initialForm({ direction, preset }));
  const [submitted, setSubmitted] = React.useState(false);
  const [warnings, setWarnings] = React.useState<PaymentWarning[]>([]);
  const [acknowledged, setAcknowledged] = React.useState(false);
  const [nothingProposed, setNothingProposed] = React.useState(false);
  const today = warsawToday();
  const patch = (next: Partial<PaymentForm>) => setForm(current => ({ ...current, ...next }));

  const registers = useCashRegisters('ACTIVE');
  const activeRegisters = React.useMemo(() => registers.data ?? [], [registers.data]);
  // a single register is the obvious choice; a preset register wins
  React.useEffect(() => {
    if (form.method === 'CASH' && !form.registerId && activeRegisters.length === 1) patch({ registerId: activeRegisters[0]!.id });
  }, [form.method, form.registerId, activeRegisters]);
  const chosenRegister = activeRegisters.find(r => r.id === form.registerId);

  const counterpartyPayment = form.purpose === 'COUNTERPARTY';
  const openItems = useOpenItems(
    { counterpartyId: form.counterpartyId, side: direction === 'IN' ? 'RECEIVABLE' : 'PAYABLE', size: 100 },
    counterpartyPayment && Boolean(form.counterpartyId)
  );
  const items = React.useMemo(() => (openItems.data?.content ?? []).filter(i => (toGrosze(i.open) ?? 0n) > 0n), [openItems.data]);
  const openByTarget = React.useMemo(() => Object.fromEntries(items.map(i => [i.id, i.open])), [items]);
  // preset rows that are not among the open items (the refund of an overpaid sales invoice in an OUT dialog) are fixed lines
  // of the payment: shown, counted, never replaced by auto-allocate, gone only with the dialog
  const presetLabels = React.useMemo(() => new Map((preset?.allocations ?? []).map(a => [a.targetId, a.label ?? a.targetId])), []); // eslint-disable-line react-hooks/exhaustive-deps
  const itemsLoaded = openItems.isSuccess || !counterpartyPayment || !form.counterpartyId;
  const fixedRows = React.useMemo(
    () => (itemsLoaded ? form.rows.filter(r => presetLabels.has(r.targetId) && !items.some(i => i.id === r.targetId)) : []),
    [itemsLoaded, form.rows, presetLabels, items]
  );
  const editableRows = React.useMemo(() => form.rows.filter(r => !fixedRows.includes(r)), [form.rows, fixedRows]);
  const proposal = useAllocationProposal(counterpartyPayment ? form.counterpartyId : null, direction, normalizeMoney(form.amount) ?? '');

  const locked = keys.locked;
  const frozen = locked || register.isPending;
  const errors = validate(form, today, openByTarget, form.method === 'CASH' ? chosenRegister?.openFrom : undefined);
  const left = remaining(form.amount, form.rows);
  const leftNegative = (toGrosze(left) ?? 0n) < 0n;
  const periodClosed = errors.date === 'periodClosedToday' || errors.date === 'dateClosedPeriod';

  const error = register.error;
  const insufficient = isApiError(error) && error.code === 'CASH_INSUFFICIENT_FUNDS';
  const needsAcknowledgement = warnings.length > 0;

  const warningsRef = React.useRef<HTMLDivElement>(null);
  const amountRef = React.useRef<HTMLDivElement>(null);
  // the save button turns disabled and the block appears below the fold: bring it into view and focus it
  React.useEffect(() => {
    if (!warnings.length) return;
    warningsRef.current?.scrollIntoView?.({ block: 'nearest' });
    warningsRef.current?.querySelector<HTMLElement>('[role=checkbox]')?.focus();
  }, [warnings]);
  React.useEffect(() => {
    if (!insufficient) return;
    amountRef.current?.scrollIntoView?.({ block: 'nearest' });
    amountRef.current?.querySelector<HTMLElement>('input')?.focus();
  }, [insufficient, error]);

  const setMethod = (method: PaymentMethodKind) => {
    // a bank deposit / withdrawal is a cash document only
    patch({ method, ...(method !== 'CASH' && form.purpose !== 'COUNTERPARTY' && form.purpose !== 'OTHER' ? { purpose: 'COUNTERPARTY' as const } : {}) });
  };
  const setPurpose = (purpose: PaymentPurpose) => {
    patch({ purpose, ...(purpose === 'BANK_DEPOSIT' || purpose === 'BANK_WITHDRAWAL' ? { method: 'CASH' as const } : {}), ...(purpose === 'COUNTERPARTY' ? { partyName: '' } : { counterpartyId: '', rows: [] }) });
  };

  const autoAllocate = async () => {
    const answer = await proposal.refetch();
    const rows: AllocationFormRow[] = (answer.data ?? []).map(r => ({ targetType: r.targetType, targetId: r.targetId, amount: r.amount }));
    // the oldest-first plan skips advance invoices: say so instead of leaving the click without an effect
    setNothingProposed(rows.length === 0);
    patch({ rows: [...fixedRows, ...rows] });
  };

  const submit = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSubmitted(true);
    if (Object.keys(errors).length > 0) return;
    if (needsAcknowledgement && !acknowledged) return;
    const body = toInput(form, needsAcknowledgement && acknowledged ? warnings : []);
    const sent = keys.send(body);
    register.mutate(
      { idempotencyKey: sent.key, input: sent.body },
      {
        onError: failure => {
          // a 422 for unacknowledged warnings is a definite answer: `failed` takes a new key for the acknowledged resend
          keys.failed(failure);
          const pending = warningsOf(failure);
          if (pending.length > 0) {
            setWarnings(pending);
            setAcknowledged(false);
          }
        },
        onSuccess: view => {
          keys.settled();
          toast.success(t('settlement.payment.saved', { number: view.number }));
          onOpenChange(false);
          onDone?.(view);
        },
      }
    );
  };

  const fieldError = (key: keyof PaymentForm) =>
    (submitted || (key === 'date' && periodClosed)) && errors[key]
      ? t(`settlement.payment.errors.${errors[key]}`, { openFrom: chosenRegister ? formatDate(chosenRegister.openFrom) : '' })
      : undefined;
  const amountError = insufficient
    ? t('settlement.payment.insufficientFunds', { register: chosenRegister?.code ?? '', balance: chosenRegister ? formatMoney(chosenRegister.balance) : '' })
    : fieldError('amount');
  const operationError = error && !insufficient && warningsOf(error).length === 0 ? toError(error) : null;
  const typedDate = form.date ? fromIsoDay(form.date) : undefined;
  const partyLabel = direction === 'IN' ? t('settlement.payment.payer') : t('settlement.payment.payee');

  return (
    <FormDialog
      open
      onOpenChange={onOpenChange}
      size='lg'
      title={t(direction === 'IN' ? 'settlement.payment.titleIn' : 'settlement.payment.titleOut')}
      description={t(`settlement.payment.description.${form.method === 'CASH' ? (direction === 'IN' ? 'CASH_IN' : 'CASH_OUT') : form.method}`)}
      submitLabel={locked ? t('settlement.payment.retry') : t(direction === 'IN' ? 'settlement.payment.submitIn' : 'settlement.payment.submitOut')}
      submitDisabled={needsAcknowledgement && !acknowledged && !locked}
      onSubmit={submit}
      submitting={register.isPending}
      error={operationError}
    >
      <div className='flex flex-col gap-4'>
        {locked ? <SettlementOutcomeUnknownNote /> : null}

        <Field label={t('settlement.payment.method')}>
          <ToggleGroup
            type='single'
            variant='outline'
            value={form.method}
            onValueChange={next => next && setMethod(next as PaymentMethodKind)}
            disabled={frozen}
            aria-label={t('settlement.payment.method')}
            className='w-full'
          >
            {METHODS.map(method => (
              <ToggleGroupItem key={method} value={method} className='flex-1' aria-label={t(`settlement.method.${method}`)}>
                {t(`settlement.method.${method}`)}
              </ToggleGroupItem>
            ))}
          </ToggleGroup>
        </Field>

        <div className='grid gap-4 sm:grid-cols-2'>
          {form.method === 'CASH' ? (
            <Field
              id='payment-register'
              label={t('settlement.payment.register')}
              required
              error={fieldError('registerId')}
              hint={chosenRegister ? t('settlement.payment.registerHint', { date: formatDate(chosenRegister.openFrom) }) : undefined}
            >
              <Select value={form.registerId} onValueChange={value => patch({ registerId: value })} disabled={frozen}>
                <SelectTrigger id='payment-register' className='w-full'>
                  <SelectValue placeholder={t('settlement.payment.registerPlaceholder')} />
                </SelectTrigger>
                <SelectContent>
                  {activeRegisters.map(r => (
                    <SelectItem key={r.id} value={r.id}>
                      {r.code} · {r.name}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </Field>
          ) : null}
          {form.method === 'BANK_TRANSFER' ? (
            <Field label={t('settlement.payment.bankReference')} hint={t('settlement.payment.bankReferenceHint')}>
              <Input
                value={form.bankReference}
                onChange={e => patch({ bankReference: e.target.value })}
                disabled={frozen}
                maxLength={128}
                aria-label={t('settlement.payment.bankReference')}
              />
            </Field>
          ) : null}
          <Field label={t('settlement.payment.date')} required error={fieldError('date')}>
            <DatePicker
              mode='single'
              value={typedDate}
              onChange={date => patch({ date: date ? toIsoDay(date) : '' })}
              disabled={frozen}
              disabledDays={[{ after: fromIsoDay(today) }, ...(form.method === 'CASH' && chosenRegister ? [{ before: fromIsoDay(chosenRegister.openFrom) }] : [])]}
              aria-label={t('settlement.payment.date')}
            />
          </Field>
          <div ref={amountRef} data-testid={insufficient ? 'amount-error' : undefined}>
            <Field label={t('settlement.payment.amount')} required error={amountError}>
              <Input
                value={form.amount}
                onChange={e => patch({ amount: e.target.value })}
                disabled={frozen}
                inputMode='decimal'
                suffix='zł'
                aria-label={t('settlement.payment.amount')}
                className='text-right tabular-nums'
              />
            </Field>
          </div>
        </div>

        {form.method === 'BANK_TRANSFER' ? (
          <label className='flex items-center gap-2 type-body'>
            <Checkbox checked={form.splitPayment} onCheckedChange={checked => patch({ splitPayment: checked === true })} disabled={frozen} />
            {t('settlement.payment.splitPayment')}
          </label>
        ) : null}

        <Field id='payment-purpose' label={t('settlement.payment.purpose')}>
          <Select value={form.purpose} onValueChange={value => setPurpose(value as PaymentPurpose)} disabled={frozen}>
            <SelectTrigger id='payment-purpose' className='w-full'>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {PURPOSES[direction].map(purpose => (
                <SelectItem key={purpose} value={purpose}>
                  {t(`settlement.purpose.${purpose}`)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>

        {counterpartyPayment ? (
          <Field label={t('settlement.payment.counterparty')} required error={fieldError('counterpartyId')}>
            <CounterpartyPicker
              value={form.counterpartyId || null}
              onChange={c => patch({ counterpartyId: c?.id ?? '', rows: [] })}
              disabled={frozen}
              aria-label={t('settlement.payment.counterparty')}
            />
          </Field>
        ) : (
          <Field label={partyLabel}>
            <Input value={form.partyName} onChange={e => patch({ partyName: e.target.value })} disabled={frozen} maxLength={255} aria-label={partyLabel} />
          </Field>
        )}

        <Field label={t('settlement.payment.titleField')} required={errors.description !== undefined} error={fieldError('description')}>
          <Input value={form.description} onChange={e => patch({ description: e.target.value })} disabled={frozen} maxLength={500} aria-label={t('settlement.payment.titleField')} />
        </Field>

        {counterpartyPayment && form.counterpartyId ? (
          <section className='flex flex-col gap-3' aria-label={t('settlement.payment.alloc.title')} data-testid='allocation-block'>
            <div className='flex flex-wrap items-center justify-between gap-2'>
              <h3 className='type-body-strong'>{t('settlement.payment.alloc.title')}</h3>
              <button
                type='button'
                className='type-body text-primary hover:underline disabled:pointer-events-none disabled:opacity-50'
                disabled={frozen || normalizeMoney(form.amount) === null || items.length === 0}
                onClick={() => void autoAllocate()}
              >
                {t('settlement.payment.alloc.auto')}
              </button>
            </div>
            {fixedRows.length > 0 ? (
              <div className='overflow-hidden rounded-md border border-border' data-testid='fixed-rows'>
                {fixedRows.map(r => (
                  <div key={r.targetId} data-testid={`fixed-row-${r.targetId}`} className='flex items-center justify-between gap-3 px-3 py-2'>
                    <span>
                      <span className='type-caption block text-muted-foreground'>{t('settlement.payment.alloc.fixed')}</span>
                      <span className='type-mono'>{presetLabels.get(r.targetId)}</span>
                    </span>
                    <span className='tabular-nums'>{formatMoney(r.amount)}</span>
                  </div>
                ))}
                <p className='type-caption border-t border-border px-3 py-2 text-muted-foreground'>{t('settlement.payment.alloc.fixedHint')}</p>
              </div>
            ) : null}
            {items.length === 0 ? (
              <p className='type-body text-muted-foreground'>{openItems.isLoading ? t('settlement.payment.alloc.loading') : t('settlement.payment.alloc.none')}</p>
            ) : (
              <AllocationRowsEditor
                items={items}
                rows={editableRows}
                amount={(toGrosze(remaining(form.amount, fixedRows)) ?? 0n) > 0n ? remaining(form.amount, fixedRows) : '0'}
                disabled={frozen}
                onChange={rows => {
                  setNothingProposed(false);
                  patch({ rows: [...fixedRows, ...rows] });
                }}
              />
            )}
            {(openItems.data?.totalElements ?? 0) > (openItems.data?.content.length ?? 0) ? (
              <p className='type-caption text-muted-foreground' data-testid='open-items-capped'>
                {t('settlement.payment.alloc.capped', { count: openItems.data?.content.length ?? 0, total: openItems.data?.totalElements ?? 0 })}
              </p>
            ) : null}
            {nothingProposed ? (
              <p role='status' className='type-caption text-muted-foreground' data-testid='auto-nothing'>
                {t('settlement.allocate.autoNothing')}
              </p>
            ) : null}
            {fieldError('rows') ? (
              <p role='alert' className='type-caption text-destructive'>
                {fieldError('rows')}
              </p>
            ) : null}
            <p className={cn('type-body text-right tabular-nums', leftNegative && 'text-destructive')} data-testid='allocation-left'>
              {t('settlement.payment.alloc.left', { amount: formatMoney(left) })}
            </p>
          </section>
        ) : null}

        {needsAcknowledgement ? (
          <div ref={warningsRef}>
          <Notice tone='warning' layout='inline' title={t('settlement.payment.warnings.title')} data-testid='payment-warnings' role='alert'>
            <ul className='mb-3 list-disc pl-5'>
              {warnings.map(w => (
                <li key={w}>{t(`settlement.warning.${w}`)}</li>
              ))}
            </ul>
            <label className='flex items-center gap-2 type-body-strong'>
              <Checkbox checked={acknowledged} onCheckedChange={checked => setAcknowledged(checked === true)} disabled={frozen} aria-label={t('settlement.payment.warnings.acknowledge')} />
              {t('settlement.payment.warnings.acknowledge')}
            </label>
          </Notice>
          </div>
        ) : null}
      </div>
    </FormDialog>
  );
}
