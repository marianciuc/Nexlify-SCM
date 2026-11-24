import { Bell } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useSetReorderPointMutation, type StockLevel } from '@/api/warehouse';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';

import { useWarehouseError } from '../shared/errors';

const NOTIFY_ROLES: StockLevel['notify'] = ['WSV', 'SAL', 'OWN'];

export interface SetReorderPointDialogProps {
  stock: StockLevel | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-302 Punkt zamawiania (84 DLG-302.01 Zapisz → toast, .02 Anuluj). */
export function SetReorderPointDialog({ stock, open, onOpenChange }: SetReorderPointDialogProps) {
  const { t } = useTranslation();
  const mutation = useSetReorderPointMutation();
  const toError = useWarehouseError();
  const [threshold, setThreshold] = React.useState(0);
  const [notify, setNotify] = React.useState<StockLevel['notify']>([]);
  const [invalid, setInvalid] = React.useState(false);

  React.useEffect(() => {
    if (open && stock) {
      setThreshold(stock.reorderPoint);
      setNotify(stock.notify);
      setInvalid(false);
      mutation.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open, stock?.id]);

  if (!stock) return null;
  const available = stock.onHand - stock.reserved - stock.blocked;

  const submit = () => {
    if (!Number.isFinite(threshold) || threshold < 0 || notify.length === 0) {
      setInvalid(true);
      return;
    }
    mutation.mutate(
      { id: stock.id, reorderPoint: threshold, notify },
      {
        onSuccess: () => {
          toast.success(t('warehouse.reorder.saved'));
          onOpenChange(false);
        },
      }
    );
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.reorder.title')}
      description={t('warehouse.reorder.description', {
        product: stock.productName,
        warehouse: stock.warehouseCode,
      })}
      submitLabel={t('warehouse.reorder.save')}
      onSubmit={submit}
      submitting={mutation.isPending}
      error={toError(mutation.error)}
    >
      <Field label={t('warehouse.reorder.threshold')} hint={t('warehouse.common.pcs')} required>
        <NumberStepper
          value={threshold}
          onValueChange={setThreshold}
          min={0}
          unit={t('warehouse.common.pcs')}
          hint={null}
          aria-label={t('warehouse.reorder.threshold')}
        />
      </Field>
      <fieldset className='flex flex-col gap-2'>
        <legend className='type-body-strong mb-2 text-foreground'>
          {t('warehouse.reorder.notify')}
        </legend>
        {NOTIFY_ROLES.map(role => {
          const id = `reorder-notify-${role}`;
          return (
            <div key={role} className='flex items-center gap-2'>
              <Checkbox
                id={id}
                checked={notify.includes(role)}
                onCheckedChange={checked =>
                  setNotify(prev => (checked ? [...prev, role] : prev.filter(r => r !== role)))
                }
              />
              <Label htmlFor={id} className='type-body font-normal'>
                {t(`warehouse.reorder.roles.${role}`)}
              </Label>
            </div>
          );
        })}
        {invalid && notify.length === 0 ? (
          <p role='alert' className='type-caption text-destructive'>
            {t('warehouse.reorder.notifyRequired')}
          </p>
        ) : null}
      </fieldset>
      <p className='type-caption flex items-center gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
        <Bell aria-hidden className='size-4 shrink-0' />
        {t('warehouse.reorder.hint', { count: threshold, available })}
      </p>
    </FormDialog>
  );
}
