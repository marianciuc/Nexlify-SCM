import { Check } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useRegisterTransferMutation, type SellerInvoice } from '@/api/billing/seller-finance';
import { fromGrosze, toGrosze } from '@/api/catalog/offers-pricing';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { FormDialog, type OperationError } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Input } from '@/components/ui/input';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { formatMoney } from '@/lib/format';

import { sellerErrorCopy } from '../common/sales';

const parse = (v: string) => Number(v.replace(/\s|zł/g, '').replace(',', '.'));

/** DLG-214 Zarejestruj przelew: invoice, amount, booking date, statement reference; 422 PAYMENT_AMOUNT_EXCEEDS_BALANCE (X1). */
export function RegisterTransferDialog({
  open,
  onOpenChange,
  invoices,
  initialInvoiceId,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  invoices: SellerInvoice[];
  initialInvoiceId?: string | null;
}) {
  const { t } = useTranslation();
  const register = useRegisterTransferMutation();
  const payable = React.useMemo(() => invoices.filter((i) => i.kind === 'GOODS' && toGrosze(i.balance) > 0), [invoices]);
  const [invoiceId, setInvoiceId] = React.useState('');
  const [amount, setAmount] = React.useState('');
  const [bookedAt, setBookedAt] = React.useState<Date | undefined>(new Date());
  const [reference, setReference] = React.useState('');
  const [touched, setTouched] = React.useState(false);
  const [error, setError] = React.useState<OperationError | null>(null);

  React.useEffect(() => {
    if (!open) return;
    const first = payable.find((i) => i.id === initialInvoiceId) ?? payable[0];
    setInvoiceId(first?.id ?? '');
    setAmount(first ? first.balance.replace('.', ',') : '');
    setBookedAt(new Date());
    setReference('');
    setTouched(false);
    setError(null);
    // Reset only when the dialog opens.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  // Opened from the URL before the invoices loaded: pick the first payable invoice once they arrive.
  React.useEffect(() => {
    if (open && !invoiceId && payable[0]) {
      setInvoiceId(payable[0].id);
      setAmount(payable[0].balance.replace('.', ','));
    }
  }, [open, invoiceId, payable]);

  const invoice = payable.find((i) => i.id === invoiceId);
  const value = parse(amount);
  const rest = invoice && value > 0 ? toGrosze(invoice.balance) - Math.round(value * 100) : null;
  const tooMuch = rest !== null && rest < 0;
  const required = t('supplier.sales.contract.required');

  const onSubmit = async () => {
    setTouched(true);
    if (!invoice || !(value > 0) || !bookedAt || !reference.trim()) return;
    try {
      await register.mutateAsync({ invoiceId: invoice.id, amount: value.toFixed(2), bookedAt: bookedAt.toISOString(), reference: reference.trim() });
      onOpenChange(false);
      toast.success(t('supplier.sales.transfer.toast', { amount: formatMoney(value) }));
    } catch (e) {
      setError(sellerErrorCopy(t, e, { balance: formatMoney(invoice.balance) }));
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('supplier.sales.transfer.title')}
      description={t('supplier.sales.transfer.subtitle')}
      submitLabel={
        <>
          <Check aria-hidden />
          {t('supplier.sales.transfer.submit')}
        </>
      }
      submitting={register.isPending}
      error={error}
      onSubmit={() => void onSubmit()}
    >
      <Field id='dlg214-invoice' label={t('supplier.sales.transfer.invoice')} required error={touched && !invoice ? required : undefined}>
        <Select
          value={invoiceId}
          onValueChange={(id) => {
            setInvoiceId(id);
            const next = payable.find((i) => i.id === id);
            if (next) setAmount(next.balance.replace('.', ','));
          }}
        >
          <SelectTrigger id='dlg214-invoice' className='w-full sm:w-72'>
            <SelectValue placeholder={t('supplier.sales.transfer.invoicePlaceholder')} />
          </SelectTrigger>
          <SelectContent>
            {payable.map((i) => (
              <SelectItem key={i.id} value={i.id}>
                {`${i.number} · ${i.buyer}`}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <div className='grid gap-4 sm:grid-cols-2'>
        <Field
          label={t('supplier.sales.transfer.amount')}
          required
          error={
            touched && !(value > 0)
              ? t('supplier.sales.offer.price.invalid')
              : tooMuch && invoice
                ? t('supplier.sales.transfer.tooMuch', { balance: formatMoney(invoice.balance) })
                : undefined
          }
        >
          <Input value={amount} onChange={(e) => setAmount(e.target.value)} inputMode='decimal' suffix='zł' />
        </Field>
        <Field label={t('supplier.sales.transfer.bookedAt')} required error={touched && !bookedAt ? required : undefined}>
          <DatePicker mode='single' value={bookedAt} onChange={setBookedAt} disabledDays={{ after: new Date() }} />
        </Field>
      </div>
      <Field label={t('supplier.sales.transfer.reference')} required error={touched && !reference.trim() ? required : undefined}>
        <Input value={reference} onChange={(e) => setReference(e.target.value)} placeholder='MT940/2026/11/3318' />
      </Field>
      {invoice ? (
        <div className='rounded-lg bg-muted px-4 py-3'>
          <KeyValueList
            items={[
              { id: 'rest', label: t('supplier.sales.transfer.rest'), value: rest !== null && !tooMuch ? formatMoney(fromGrosze(rest)) : formatMoney(invoice.balance) },
              {
                id: 'status',
                label: t('supplier.sales.transfer.statusAfter'),
                value: rest === null || tooMuch ? '—' : t(`status.sellerInvoice.${rest === 0 ? 'PAID' : 'PARTIALLY_PAID'}`),
              },
            ]}
          />
        </div>
      ) : null}
    </FormDialog>
  );
}
