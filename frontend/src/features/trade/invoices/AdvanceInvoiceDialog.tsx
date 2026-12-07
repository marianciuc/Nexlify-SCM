import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useIdempotencyKey, useIssueDirectInvoice } from '@/api/billing/direct-invoices';
import type { DirectInvoiceView } from '@/api/billing/direct-invoices-types';
import { moneyGreater, subMoney, toGrosze } from '@/api/billing/invoice-money';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Input } from '@/components/ui/input';
import { formatMoney, fromIsoDay, toIsoDay } from '@/lib/format';

import { PRICE_CURRENCY } from '../TradeAccess';

import { useInvoiceError } from './invoice-labels';
import { OutcomeUnknownNote } from './OutcomeUnknownNote';

export interface AdvanceFormErrors {
  amount?: 'amountRequired' | 'amountAbove';
  paidAt?: 'paidAtRequired' | 'paidAtFuture';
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
 * gross is known), and paid today at the latest. The server checks the same and stays the authority.
 */
export function advanceErrors(
  input: { amount: string; paidAt: string; remaining: string | null; today: string }
): AdvanceFormErrors {
  const errors: AdvanceFormErrors = {};
  const amount = normalizeAmount(input.amount);
  if (amount === null) errors.amount = 'amountRequired';
  else if (input.remaining !== null && moneyGreater(amount, input.remaining)) errors.amount = 'amountAbove';
  if (!input.paidAt) errors.paidAt = 'paidAtRequired';
  else if (input.paidAt > input.today) errors.paidAt = 'paidAtFuture';
  return errors;
}

export interface AdvanceInvoiceDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  salesOrderId: string;
  /** The order's gross total; `null` when the role does not see prices (the server then checks alone). */
  orderGross: string | null;
  /** Advances already invoiced (gross). */
  advancesGross: string;
  onIssued?: (invoice: DirectInvoiceView) => void;
}

/** Advance invoice: the amount received (gross) and the day it was paid. */
export function AdvanceInvoiceDialog({ open, onOpenChange, salesOrderId, orderGross, advancesGross, onIssued }: AdvanceInvoiceDialogProps) {
  const { t } = useTranslation();
  const issue = useIssueDirectInvoice();
  const toError = useInvoiceError();
  const [amount, setAmount] = React.useState('');
  const [paidAt, setPaidAt] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);
  const keys = useIdempotencyKey();
  const today = toIsoDay(new Date());
  const remaining = orderGross === null ? null : subMoney(orderGross, advancesGross);

  React.useEffect(() => {
    if (!open) return;
    keys.reset();
    setAmount('');
    setPaidAt('');
    setSubmitted(false);
    issue.reset();
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps

  const locked = keys.locked;
  const frozen = locked || issue.isPending;
  const errors = advanceErrors({ amount, paidAt, remaining, today });
  const submit = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setSubmitted(true);
    const normalized = normalizeAmount(amount);
    if (errors.amount || errors.paidAt || normalized === null) return;
    // the key follows the shared policy (same while undecided and unchanged; new after a 4xx or an edited body)
    const input = { salesOrderId, kind: 'ADVANCE' as const, amountGross: normalized, paidAt };
    const sent = keys.send(input);
    issue.mutate(
      { idempotencyKey: sent.key, input: sent.body },
      {
        onError: error => keys.failed(error),
        onSuccess: invoice => {
          keys.settled();
          toast.success(t('trade.invoices.issue.issued', { number: invoice.number }));
          onOpenChange(false);
          onIssued?.(invoice);
        },
      }
    );
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('trade.invoices.advance.title')}
      description={t('trade.invoices.advance.description')}
      submitLabel={locked ? t('trade.invoices.outcomeUnknown.retry') : t('trade.invoices.advance.submit')}
      onSubmit={submit}
      submitting={issue.isPending}
      error={issue.error ? toError(issue.error) : null}
    >
      <div className='flex flex-col gap-4'>
        {locked ? <OutcomeUnknownNote /> : null}
        <Field
          label={t('trade.invoices.advance.amount')}
          required
          hint={remaining !== null ? t('trade.invoices.advance.amountHint', { remaining: formatMoney(remaining) }) : undefined}
          error={
            submitted && errors.amount
              ? t(`trade.invoices.advance.errors.${errors.amount}`, { remaining: remaining === null ? '' : formatMoney(remaining) })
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
        <Field
          label={t('trade.invoices.advance.paidAt')}
          required
          error={submitted && errors.paidAt ? t(`trade.invoices.advance.errors.${errors.paidAt}`) : undefined}
        >
          <DatePicker
            mode='single'
            value={paidAt ? fromIsoDay(paidAt) : undefined}
            onChange={date => setPaidAt(date ? toIsoDay(date) : '')}
            disabled={frozen}
            disabledDays={{ after: new Date() }}
            aria-label={t('trade.invoices.advance.paidAt')}
          />
        </Field>
      </div>
    </FormDialog>
  );
}
