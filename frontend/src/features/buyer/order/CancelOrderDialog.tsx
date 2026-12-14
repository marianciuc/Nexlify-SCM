import { zodResolver } from '@hookform/resolvers/zod';
import { Gavel } from 'lucide-react';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { useCancelOrderMutation } from '@/api/orders/purchase-queries';
import type { CancelReason, PurchaseOrder } from '@/api/orders/purchase-types';
import { FormFieldSelect } from '@/components/forms/common/FormFieldSelect';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Form } from '@/components/ui/form';
import { formatMoney } from '@/lib/format';

import { apiErrorCopy, errorCodeLabel, type ApiErrorCopy } from '../shared/api-error';

const REASONS: CancelReason[] = ['demandChanged', 'wrongItems', 'betterOffer', 'deliveryTooLate', 'other'];
const schema = z.object({ reason: z.enum(['demandChanged', 'wrongItems', 'betterOffer', 'deliveryTooLate', 'other']) });
type Values = z.infer<typeof schema>;

export interface CancelOrderDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  order: PurchaseOrder;
  /** X: after pick-up the safe path is a dispute after delivery. */
  onDisputeInstead: () => void;
}

/** DLG-104 Anuluj zamówienie: consequences by status, required reason (X: 409 ORDER_INVALID_TRANSITION). */
export function CancelOrderDialog({ open, onOpenChange, order, onDisputeInstead }: CancelOrderDialogProps) {
  const { t } = useTranslation();
  const cancel = useCancelOrderMutation();
  const [error, setError] = React.useState<ApiErrorCopy | null>(null);
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { reason: 'demandChanged' } });

  React.useEffect(() => {
    if (open) {
      setError(null);
      form.reset({ reason: 'demandChanged' });
    }
  }, [open, form]);

  const blocked = error?.code === 'ORDER_INVALID_TRANSITION';

  const onValid = async ({ reason }: Values) => {
    try {
      await cancel.mutateAsync({ orderId: order.id, reason });
      onOpenChange(false);
      toast.success(t('buyer.cancelDialog.toast'), { description: order.number });
    } catch (e) {
      setError(apiErrorCopy(t, e));
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('buyer.cancelDialog.title')}
      description={`${order.number} · ${order.seller.name} · ${formatMoney(order.totalGross)}`}
      destructive={!blocked}
      submitLabel={
        blocked ? (
          <>
            <Gavel aria-hidden />
            {t('buyer.cancelDialog.disputeInstead')}
          </>
        ) : (
          t('buyer.cancelDialog.confirm')
        )
      }
      cancelLabel={t('buyer.cancelDialog.keep')}
      submitting={cancel.isPending}
      error={
        error
          ? {
              title: blocked ? t('buyer.cancelDialog.pickedUp') : error.title,
              description: <span className='type-mono'>{errorCodeLabel(error)}</span>,
            }
          : null
      }
      onSubmit={
        blocked
          ? () => {
              onOpenChange(false);
              onDisputeInstead();
            }
          : form.handleSubmit(onValid)
      }
    >
      <KeyValueList
        items={[
          { id: 'before', label: t('buyer.cancelDialog.beforePayment'), value: t('buyer.cancelDialog.beforePaymentValue') },
          { id: 'paid', label: t('buyer.cancelDialog.afterPayment'), value: t('buyer.cancelDialog.afterPaymentValue') },
          { id: 'picked', label: t('buyer.cancelDialog.afterPickup'), value: t('buyer.cancelDialog.afterPickupValue') },
        ]}
      />
      <Form {...form}>
        <FormFieldSelect
          control={form.control}
          name='reason'
          label={t('buyer.cancelDialog.reason')}
          required
          className='max-w-[240px]'
          options={REASONS.map((r) => ({ value: r, label: t(`buyer.cancelDialog.reasons.${r}`) }))}
        />
      </Form>
    </FormDialog>
  );
}
