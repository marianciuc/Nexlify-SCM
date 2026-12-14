import { zodResolver } from '@hookform/resolvers/zod';
import { Ban } from 'lucide-react';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { useSellerCancelOrderMutation } from '@/api/orders/sales-queries';
import type { SalesOrder, SellerCancelReason } from '@/api/orders/sales-types';
import { Notice } from '@/components/feedback/Notice';
import { FormFieldSelect } from '@/components/forms/common/FormFieldSelect';
import { FormFieldTextarea } from '@/components/forms/common/FormFieldTextarea';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Form } from '@/components/ui/form';
import { formatMoney } from '@/lib/format';

import { sellerErrorCopy, type SellerErrorCopy } from '../common/sales';

const REASONS: SellerCancelReason[] = ['outOfStock', 'priceError', 'cannotDeliver', 'buyerRequest', 'other'];

/** DLG-208 Anuluj zamówienie (sprzedawca): reason + message to the buyer; warns about the S_s penalty. */
export function SellerCancelDialog({ open, onOpenChange, order }: { open: boolean; onOpenChange: (open: boolean) => void; order: SalesOrder }) {
  const { t } = useTranslation();
  const cancel = useSellerCancelOrderMutation();
  const [error, setError] = React.useState<SellerErrorCopy | null>(null);
  const schema = React.useMemo(
    () =>
      z.object({
        reason: z.enum(['outOfStock', 'priceError', 'cannotDeliver', 'buyerRequest', 'other'], { message: t('supplier.sales.cancel.required') }),
        message: z.string().trim().min(10, t('supplier.sales.cancel.messageMin')).max(500),
      }),
    [t],
  );
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { reason: 'outOfStock', message: '' } });

  React.useEffect(() => {
    if (open) {
      setError(null);
      form.reset({ reason: 'outOfStock', message: '' });
    }
  }, [open, form]);

  const onValid = async (values: Values) => {
    try {
      await cancel.mutateAsync({ orderId: order.id, ...values });
      onOpenChange(false);
      toast.success(t('supplier.sales.cancel.toast'));
    } catch (e) {
      setError(sellerErrorCopy(t, e));
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('supplier.sales.cancel.title')}
      description={t('supplier.sales.cancel.subtitle', { order: order.number, buyer: order.buyer.name, net: formatMoney(order.goodsNet) })}
      cancelLabel={t('supplier.sales.cancel.keep')}
      submitLabel={
        <>
          <Ban aria-hidden />
          {t('supplier.sales.cancel.submit')}
        </>
      }
      destructive
      submitting={cancel.isPending}
      error={error ? { title: error.title, description: error.description } : null}
      onSubmit={form.handleSubmit(onValid)}
    >
      <Form {...form}>
        <FormFieldSelect
          control={form.control}
          name='reason'
          required
          label={t('supplier.sales.cancel.reason')}
          className='sm:w-60'
          options={REASONS.map((r) => ({ value: r, label: t(`supplier.sales.cancel.reasons.${r}`) }))}
        />
        <FormFieldTextarea control={form.control} name='message' required label={t('supplier.sales.cancel.message')} maxLength={500} showCount rows={3} />
        <Notice tone='warning' title={t('supplier.sales.cancel.warningTitle')}>
          {t('supplier.sales.cancel.warningText')}
        </Notice>
      </Form>
    </FormDialog>
  );
}
