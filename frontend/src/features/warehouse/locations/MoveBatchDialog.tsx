import { MoveRight } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { Batch } from '@/api/warehouse/batches';
import { useLocationsQuery, useMoveBatchMutation } from '@/api/warehouse/locations';
import { useSellerWarehousesQuery } from '@/api/warehouse/warehouses';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';

import { useWarehouseError } from '../shared/errors';

export interface MoveBatchDialogProps {
  batch: Batch;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-323 Przenieś partię: another active location of the same warehouse; the move is written on the batch card. */
export function MoveBatchDialog({ batch, open, onOpenChange }: MoveBatchDialogProps) {
  const { t } = useTranslation();
  const warehouses = useSellerWarehousesQuery();
  const warehouse = warehouses.data?.find(w => w.code === batch.warehouseCode);
  const locations = useLocationsQuery(warehouse?.id);
  const mutation = useMoveBatchMutation();
  const toError = useWarehouseError();
  const [target, setTarget] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    setTarget('');
    setSubmitted(false);
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open, batch.id]);

  const options = (locations.data ?? []).filter(l => l.active && l.code !== batch.location);

  const submit = () => {
    setSubmitted(true);
    if (!target) return;
    mutation.mutate(
      { batchId: batch.id, locationId: target },
      {
        onSuccess: placement => {
          toast.success(t('warehouse.locations.move.done', { batch: batch.batchNo, location: placement.location }));
          onOpenChange(false);
        },
      }
    );
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.locations.move.title')}
      description={t('warehouse.locations.move.description', { batch: batch.batchNo, location: batch.location })}
      submitLabel={
        <>
          <MoveRight aria-hidden />
          {t('warehouse.locations.move.submit')}
        </>
      }
      onSubmit={submit}
      submitting={mutation.isPending}
      error={toError(mutation.error)}
    >
      <Field
        label={t('warehouse.locations.move.target')}
        required
        error={submitted && !target ? t('warehouse.locations.dialog.required') : undefined}
      >
        <Select value={target} onValueChange={setTarget}>
          <SelectTrigger className='w-full min-w-0' aria-label={t('warehouse.locations.move.target')}>
            <SelectValue placeholder={t('warehouse.locations.move.placeholder')} />
          </SelectTrigger>
          <SelectContent>
            {options.map(l => (
              <SelectItem key={l.id} value={l.id}>
                {l.zoneCode ? `${l.code} · ${l.zoneCode}` : l.code}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
    </FormDialog>
  );
}
