import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { keepsIdempotencyKey, useIssueDirectInvoice } from '@/api/billing/direct-invoices';
import type { DirectInvoiceView, PaymentMethod } from '@/api/billing/direct-invoices-types';
import { newIdempotencyKey } from '@/api/http';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Checkbox } from '@/components/ui/checkbox';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';

import { paymentMethodLabel, useInvoiceError } from './invoice-labels';

const DEFAULT = 'DEFAULT';
const METHODS: PaymentMethod[] = ['PRZELEW', 'GOTOWKA', 'KARTA'];

export interface IssueInvoiceDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  salesOrderId: string;
  /** A pro forma or an invoice for what has been issued and not yet invoiced. */
  kind: 'PROFORMA' | 'DIRECT';
  onIssued?: (invoice: DirectInvoiceView) => void;
}

/**
 * Issues a pro forma or an invoice. One `Idempotency-Key` per opened dialog: a click repeated after a timeout (or a
 * retry after a 503) cannot issue a second document.
 */
export function IssueInvoiceDialog({ open, onOpenChange, salesOrderId, kind, onIssued }: IssueInvoiceDialogProps) {
  const { t } = useTranslation();
  const issue = useIssueDirectInvoice();
  const toError = useInvoiceError();
  const [method, setMethod] = React.useState<string>(DEFAULT);
  const [split, setSplit] = React.useState(false);
  const key = React.useRef(newIdempotencyKey());

  React.useEffect(() => {
    if (!open) return;
    key.current = newIdempotencyKey();
    setMethod(DEFAULT);
    setSplit(false);
    issue.reset();
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps

  const submit = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    // the server stores and replays a 4xx under its key (and refuses the key with another body): after one, the next
    // submit gets a new key; after a network error, 5xx, 408 or 429 the request may be sent again as it was
    if (issue.error && !keepsIdempotencyKey(issue.error)) key.current = newIdempotencyKey();
    issue.mutate(
      {
        idempotencyKey: key.current,
        input: {
          salesOrderId,
          kind,
          ...(method !== DEFAULT ? { paymentMethod: method as PaymentMethod } : {}),
          ...(kind === 'DIRECT' && split ? { splitPayment: true } : {}),
        },
      },
      {
        onSuccess: invoice => {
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
      title={t(`trade.invoices.issue.title.${kind}`)}
      description={t(`trade.invoices.issue.description.${kind}`)}
      submitLabel={t(`trade.invoices.issue.submit.${kind}`)}
      onSubmit={submit}
      submitting={issue.isPending}
      error={issue.error ? toError(issue.error) : null}
    >
      <div className='flex flex-col gap-4'>
        <Field label={t('trade.invoices.issue.paymentMethod')}>
          <Select value={method} onValueChange={setMethod}>
            <SelectTrigger className='w-full' aria-label={t('trade.invoices.issue.paymentMethod')}>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value={DEFAULT}>{t('trade.invoices.issue.paymentMethodDefault')}</SelectItem>
              {METHODS.map(m => (
                <SelectItem key={m} value={m}>
                  {paymentMethodLabel(t, m)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        {kind === 'DIRECT' ? (
          <label className='flex items-center gap-2 type-body'>
            <Checkbox checked={split} onCheckedChange={v => setSplit(v === true)} aria-label={t('trade.invoices.issue.splitPayment')} />
            {t('trade.invoices.issue.splitPayment')}
          </label>
        ) : null}
      </div>
    </FormDialog>
  );
}
