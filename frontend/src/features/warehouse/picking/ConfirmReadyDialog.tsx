import { useTranslation } from 'react-i18next';

import { useMarkReadyMutation, type FulfillmentOrder } from '@/api/warehouse';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { formatNumber } from '@/lib/format';

import { useWarehouseError } from '../shared/errors';

import { orderTotals } from './picking-model';

export interface ConfirmReadyDialogProps {
  order: FulfillmentOrder;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-314 Potwierdź gotowość — ShipmentReady → READY_FOR_PLANNING (84 DLG-314.01 / .02). */
export function ConfirmReadyDialog({ order, open, onOpenChange }: ConfirmReadyDialogProps) {
  const { t } = useTranslation();
  const mutation = useMarkReadyMutation();
  const toError = useWarehouseError();
  const totals = orderTotals(order);

  return (
    <FormDialog
      open={open}
      onOpenChange={next => {
        if (!next) mutation.reset();
        onOpenChange(next);
      }}
      size='sm'
      title={t('warehouse.ready.title')}
      description={t('warehouse.ready.description')}
      submitLabel={t('warehouse.ready.confirm')}
      onSubmit={() =>
        mutation.mutate(
          { orderId: order.id },
          {
            onSuccess: () => {
              toast.success(t('warehouse.ready.done'));
              onOpenChange(false);
            },
          }
        )
      }
      submitting={mutation.isPending}
      error={toError(mutation.error, { status: t(`status.order.${order.status}`) })}
    >
      <KeyValueList
        items={[
          {
            label: t('warehouse.picking.summary.units'),
            value: t('warehouse.common.eurPallets', { count: order.units.length }),
          },
          {
            label: t('warehouse.picking.summary.weight'),
            value: t('warehouse.common.kg', { value: formatNumber(totals.weightKg) }),
          },
          {
            label: t('warehouse.picking.summary.palletPlaces'),
            value: formatNumber(totals.palletPlaces),
          },
          { label: t('warehouse.ready.document'), value: order.wzNumber, mono: true },
        ]}
      />
    </FormDialog>
  );
}
