import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useIdempotencyKey, useIssueDirectInvoice } from '@/api/billing/direct-invoices';
import type { DirectInvoiceView, IssueInput } from '@/api/billing/direct-invoices-types';
import { fromGrosze, moneyGreater, subMoney, toGrosze } from '@/api/billing/invoice-money';
import { useCashRegisters, usePaymentJournal, warningsOf } from '@/api/billing/settlements';
import type { PaymentMethodKind, PaymentSummary, PaymentWarning } from '@/api/billing/settlements-types';
import { isApiError } from '@/api/http';
import { Notice } from '@/components/feedback/Notice';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { ToggleGroup, ToggleGroupItem } from '@/components/ui/toggle-group';
import { useCan } from '@/lib/access';
import { formatDate, formatMoney, fromIsoDay, toIsoDay } from '@/lib/format';

import { warsawToday } from '../../settlements/payments/payment-dialog-model';
import { useSettlementError } from '../../settlements/settlement-errors';
import { PRICE_CURRENCY } from '../TradeAccess';

import { useInvoiceError } from './invoice-labels';
import { OutcomeUnknownNote } from './OutcomeUnknownNote';

export interface AdvanceFormErrors {
  amount?: 'amountRequired' | 'amountAbove' | 'amountAbovePayment';
}

/** `1 230,50` / `1230.5` → `1230.50`; `null` when it is not a positive amount with at most 2 decimals. */
export function normalizeAmount(raw: string): string | null {
  const value = raw.replace(/\s/g, '').replace(',', '.');
  if (!/^\d{1,13}(\.\d{1,2})?$/.test(value)) return null;
  const grosze = toGrosze(value);
  if (grosze === null || grosze <= 0n) return null;
  return `${grosze / 100n}.${String(grosze % 100n).padStart(2, '0')}`;
}

/**
 * The advance must be a positive amount of at most the order's gross less advances already taken (when the order's
 * gross is known) and, from a registered payment, of at most what is still unallocated on it. The server checks the
 * same and stays the authority.
 */
export function advanceErrors(input: { amount: string; remaining: string | null; paymentLeft: string | null }): AdvanceFormErrors {
  const errors: AdvanceFormErrors = {};
  const amount = normalizeAmount(input.amount);
  if (amount === null) errors.amount = 'amountRequired';
  else if (input.remaining !== null && moneyGreater(amount, input.remaining)) errors.amount = 'amountAbove';
  else if (input.paymentLeft !== null && moneyGreater(amount, input.paymentLeft)) errors.amount = 'amountAbovePayment';
  return errors;
}

/**
 * What a chosen payment fills in: the smaller of its unallocated part and what is left for advances on the order, in
 * grosze; `''` when either is not positive (nothing to invoice). A role without prices has no remainder: the payment's own.
 */
export function advanceDefaultAmount(paymentLeft: string, remaining: string | null): string {
  const left = toGrosze(paymentLeft) ?? 0n;
  const room = remaining === null ? left : (toGrosze(remaining) ?? 0n);
  const least = left < room ? left : room;
  return least > 0n ? fromGrosze(least) : '';
}

export type AdvanceSource = 'existing' | 'new';

export interface AdvancePaymentForm {
  method: PaymentMethodKind;
  /** `YYYY-MM-DD`. */
  date: string;
  registerId: string;
  bankReference: string;
}

export interface AdvancePaymentErrors {
  paymentId?: 'paymentRequired';
  date?: 'dateRequired' | 'dateFuture' | 'dateClosedPeriod' | 'periodClosedToday';
  registerId?: 'registerRequired';
}

/** Field errors (keys of `settlement.payment.errors.*` / `trade.invoices.advance.errors.*`) of the money part of the form. */
export function advancePaymentErrors(input: {
  source: AdvanceSource;
  paymentId: string;
  form: AdvancePaymentForm;
  today: string;
  /** First day of the chosen register's open period (cash only). */
  openFrom?: string;
}): AdvancePaymentErrors {
  const errors: AdvancePaymentErrors = {};
  if (input.source === 'existing') {
    if (!input.paymentId) errors.paymentId = 'paymentRequired';
    return errors;
  }
  const { form, today, openFrom } = input;
  if (!form.date) errors.date = 'dateRequired';
  else if (form.date > today) errors.date = 'dateFuture';
  else if (form.method === 'CASH' && openFrom && form.date < openFrom) errors.date = openFrom > today ? 'periodClosedToday' : 'dateClosedPeriod';
  if (form.method === 'CASH' && !form.registerId) errors.registerId = 'registerRequired';
  return errors;
}

const METHODS: PaymentMethodKind[] = ['BANK_TRANSFER', 'CASH', 'CARD', 'OTHER'];
/** Codes of the payment side of an advance: their copy lives with the settlement screens. */
const SETTLEMENT_CODE = /^(CASH_|PAYMENT_|ALLOCATION_|INVOICE_ADVANCE_PAYMENT)/;

export interface AdvanceInvoiceDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  salesOrderId: string;
  /** The order's counterparty: its unallocated payments are the ones an advance can be issued from. */
  counterpartyId: string | null;
  /** The order's gross total; `null` when the role does not see prices (the server then checks alone). */
  orderGross: string | null;
  /** Advances already invoiced (gross). */
  advancesGross: string;
  onIssued?: (invoice: DirectInvoiceView) => void;
}

/**
 * Advance invoice (WS-4 §5.8.1): issued from money that exists. Either a registered payment of the counterparty with
 * enough left ("Z zarejestrowanej wpłaty") or a payment registered together with the invoice ("Zarejestruj wpłatę teraz").
 * Exactly one of `paymentId` / `payment` is sent.
 */
export function AdvanceInvoiceDialog(props: AdvanceInvoiceDialogProps) {
  // mounted only while open: every opening starts from a clean form and a new Idempotency-Key, and a closed dialog asks for nothing
  return props.open ? <AdvanceInvoiceDialogBody {...props} /> : null;
}

function AdvanceInvoiceDialogBody({ onOpenChange, salesOrderId, counterpartyId, orderGross, advancesGross, onIssued }: AdvanceInvoiceDialogProps) {
  const { t } = useTranslation();
  const issue = useIssueDirectInvoice();
  const toInvoiceError = useInvoiceError();
  const toSettlementError = useSettlementError();
  const canReadPayments = useCan('finance.read');
  const keys = useIdempotencyKey();
  const today = warsawToday();
  const remaining = orderGross === null ? null : subMoney(orderGross, advancesGross);

  const [source, setSource] = React.useState<AdvanceSource | null>(null);
  const [paymentId, setPaymentId] = React.useState('');
  const [amount, setAmount] = React.useState('');
  const [form, setForm] = React.useState<AdvancePaymentForm>({ method: 'BANK_TRANSFER', date: today, registerId: '', bankReference: '' });
  const [submitted, setSubmitted] = React.useState(false);
  const [warnings, setWarnings] = React.useState<PaymentWarning[]>([]);
  const [acknowledged, setAcknowledged] = React.useState(false);
  const patch = (next: Partial<AdvancePaymentForm>) => setForm(current => ({ ...current, ...next }));

  const journal = usePaymentJournal({ counterpartyId: counterpartyId ?? undefined, direction: 'IN', unallocatedOnly: true, size: 100 }, canReadPayments && counterpartyId !== null);
  const payments = React.useMemo(
    () => (Array.isArray(journal.data?.content) ? journal.data.content : []).filter(p => p.status === 'POSTED' && p.direction === 'IN' && (toGrosze(p.unallocated) ?? 0n) > 0n),
    [journal.data]
  );
  const canUseExisting = canReadPayments && counterpartyId !== null;
  const loadingPayments = canUseExisting && journal.isLoading;
  // the fallback is decided once the list is known; a choice of the user (or a sent request) is never overruled
  const effective: AdvanceSource = source ?? (!canUseExisting || journal.isError || (!loadingPayments && payments.length === 0) ? 'new' : 'existing');
  const chosen: PaymentSummary | undefined = effective === 'existing' ? payments.find(p => p.id === paymentId) : undefined;

  const registers = useCashRegisters('ACTIVE');
  const activeRegisters = React.useMemo(() => (Array.isArray(registers.data) ? registers.data : []), [registers.data]);
  React.useEffect(() => {
    if (form.method === 'CASH' && !form.registerId && activeRegisters.length === 1) patch({ registerId: activeRegisters[0]!.id });
  }, [form.method, form.registerId, activeRegisters]);
  const register = activeRegisters.find(r => r.id === form.registerId);

  const locked = keys.locked;
  const frozen = locked || issue.isPending;
  const amountErrors = advanceErrors({ amount, remaining, paymentLeft: chosen ? chosen.unallocated : null });
  const moneyErrors = advancePaymentErrors({ source: effective, paymentId: chosen ? paymentId : '', form, today, openFrom: form.method === 'CASH' ? register?.openFrom : undefined });
  const dateClosed = moneyErrors.date === 'dateClosedPeriod' || moneyErrors.date === 'periodClosedToday';
  const needsAcknowledgement = warnings.length > 0;

  const warningsRef = React.useRef<HTMLDivElement>(null);
  // the save button turns disabled and the block appears below the fold: bring it into view and focus it
  React.useEffect(() => {
    if (!warnings.length) return;
    warningsRef.current?.scrollIntoView?.({ block: 'nearest' });
    warningsRef.current?.querySelector<HTMLElement>('[role=checkbox]')?.focus();
  }, [warnings]);

  const choosePayment = (id: string) => {
    setPaymentId(id);
    const picked = payments.find(p => p.id === id);
    if (picked) setAmount(advanceDefaultAmount(picked.unallocated, remaining));
  };

  const submit = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSubmitted(true);
    const normalized = normalizeAmount(amount);
    if (amountErrors.amount || Object.keys(moneyErrors).length > 0 || normalized === null) return;
    if (needsAcknowledgement && !acknowledged) return;
    setSource(effective);
    // exactly one of the two: the invoice's payment method follows the payment, so none is sent
    const input: IssueInput =
      effective === 'existing'
        ? { salesOrderId, kind: 'ADVANCE', amountGross: normalized, paymentId }
        : {
            salesOrderId,
            kind: 'ADVANCE',
            amountGross: normalized,
            payment: {
              method: form.method,
              date: form.date,
              ...(form.method === 'CASH' ? { registerId: form.registerId } : {}),
              ...(form.method === 'BANK_TRANSFER' && form.bankReference.trim() ? { bankReference: form.bankReference.trim() } : {}),
              ...(needsAcknowledgement && acknowledged ? { acknowledgedWarnings: warnings } : {}),
            },
          };
    // the key follows the shared policy (same while undecided and unchanged; new after a 4xx or an edited body)
    const sent = keys.send(input);
    issue.mutate(
      { idempotencyKey: sent.key, input: sent.body },
      {
        onError: error => {
          keys.failed(error);
          const pending = warningsOf(error);
          if (pending.length > 0) {
            setWarnings(pending);
            setAcknowledged(false);
          }
        },
        onSuccess: invoice => {
          keys.settled();
          toast.success(t('trade.invoices.issue.issued', { number: invoice.number }));
          onOpenChange(false);
          onIssued?.(invoice);
        },
      }
    );
  };

  const error = issue.error;
  const operationError =
    error && warningsOf(error).length === 0 ? (isApiError(error) && SETTLEMENT_CODE.test(error.code) ? toSettlementError(error) : toInvoiceError(error)) : null;
  const dateError = (submitted || dateClosed) && moneyErrors.date ? t(`settlement.payment.errors.${moneyErrors.date}`, { openFrom: register ? formatDate(register.openFrom) : '' }) : undefined;
  const typedDate = form.date ? fromIsoDay(form.date) : undefined;

  return (
    <FormDialog
      open
      onOpenChange={onOpenChange}
      size='lg'
      title={t('trade.invoices.advance.title')}
      description={t('trade.invoices.advance.description')}
      submitLabel={locked ? t('trade.invoices.outcomeUnknown.retry') : t('trade.invoices.advance.submit')}
      submitDisabled={needsAcknowledgement && !acknowledged && !locked}
      onSubmit={submit}
      submitting={issue.isPending}
      error={operationError}
    >
      <div className='flex flex-col gap-4'>
        {locked ? <OutcomeUnknownNote /> : null}

        <Field label={t('trade.invoices.advance.source')}>
          <RadioGroup value={effective} onValueChange={next => setSource(next as AdvanceSource)} disabled={frozen} aria-label={t('trade.invoices.advance.source')} className='gap-2'>
            <label className='flex items-center gap-2 type-body'>
              <RadioGroupItem value='existing' disabled={frozen || !canUseExisting} />
              {t('trade.invoices.advance.fromPayment')}
            </label>
            <label className='flex items-center gap-2 type-body'>
              <RadioGroupItem value='new' disabled={frozen} />
              {t('trade.invoices.advance.registerNow')}
            </label>
          </RadioGroup>
        </Field>

        {journal.isError && canUseExisting ? (
          <p role='status' className='type-caption text-muted-foreground' data-testid='payments-error'>
            {t('trade.invoices.advance.paymentsError')}
          </p>
        ) : null}

        {effective === 'existing' ? (
          <Field label={t('trade.invoices.advance.paymentsLabel')} required error={submitted && moneyErrors.paymentId ? t(`trade.invoices.advance.errors.${moneyErrors.paymentId}`) : undefined}>
            <div>
            {loadingPayments ? (
              <p className='type-body text-muted-foreground'>{t('trade.invoices.advance.paymentsLoading')}</p>
            ) : payments.length === 0 ? (
              <p className='type-body text-muted-foreground'>{t('trade.invoices.advance.noPayments')}</p>
            ) : (
              <RadioGroup value={paymentId} onValueChange={choosePayment} disabled={frozen} aria-label={t('trade.invoices.advance.paymentsLabel')} className='gap-1.5'>
                {payments.map(p => (
                  <label key={p.id} className='flex items-center gap-3 rounded-md border border-border px-3 py-2 type-body has-[[data-state=checked]]:border-primary'>
                    <RadioGroupItem value={p.id} disabled={frozen} />
                    <span className='type-mono'>{p.number}</span>
                    <span className='text-muted-foreground'>{formatDate(p.date)}</span>
                    <span className='ml-auto tabular-nums'>{t('trade.invoices.advance.paymentLeft', { left: formatMoney(p.unallocated) })}</span>
                  </label>
                ))}
              </RadioGroup>
            )}
            {(journal.data?.totalElements ?? 0) > (journal.data?.content.length ?? 0) && payments.length > 0 ? (
              <p className='type-caption mt-1 text-muted-foreground' data-testid='payments-capped'>
                {t('trade.invoices.advance.paymentsCapped', { count: journal.data?.content.length ?? 0, total: journal.data?.totalElements ?? 0 })}
              </p>
            ) : null}
            </div>
          </Field>
        ) : null}

        <Field
          label={t('trade.invoices.advance.amount')}
          required
          hint={remaining !== null ? t('trade.invoices.advance.amountHint', { remaining: formatMoney(remaining) }) : undefined}
          error={
            submitted && amountErrors.amount
              ? t(`trade.invoices.advance.errors.${amountErrors.amount}`, {
                  remaining: remaining === null ? '' : formatMoney(remaining),
                  left: chosen ? formatMoney(chosen.unallocated) : '',
                })
              : undefined
          }
        >
          <Input
            value={amount}
            onChange={e => setAmount(e.target.value)}
            disabled={frozen}
            inputMode='decimal'
            suffix={PRICE_CURRENCY}
            aria-label={t('trade.invoices.advance.amount')}
            className='text-right tabular-nums'
          />
        </Field>

        {effective === 'new' ? (
          <>
            <Field label={t('settlement.payment.method')}>
              <ToggleGroup
                type='single'
                variant='outline'
                value={form.method}
                onValueChange={next => next && patch({ method: next as PaymentMethodKind })}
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
                  id='advance-register'
                  label={t('settlement.payment.register')}
                  required
                  error={submitted && moneyErrors.registerId ? t('settlement.payment.errors.registerRequired') : undefined}
                  hint={register ? t('settlement.payment.registerHint', { date: formatDate(register.openFrom) }) : undefined}
                >
                  <Select value={form.registerId} onValueChange={value => patch({ registerId: value })} disabled={frozen}>
                    <SelectTrigger id='advance-register' className='w-full'>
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
              <Field label={t('settlement.payment.date')} required error={dateError}>
                <DatePicker
                  mode='single'
                  value={typedDate}
                  onChange={date => patch({ date: date ? toIsoDay(date) : '' })}
                  disabled={frozen}
                  disabledDays={[{ after: fromIsoDay(today) }, ...(form.method === 'CASH' && register ? [{ before: fromIsoDay(register.openFrom) }] : [])]}
                  aria-label={t('settlement.payment.date')}
                />
              </Field>
            </div>
          </>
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
