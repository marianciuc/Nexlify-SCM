import { Send } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useStockLevelsQuery } from '@/api/warehouse';
import { estimateTransferPrice, useCreateTransferMutation } from '@/api/warehouse/transfers';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatMoney } from '@/lib/format';

import { useWarehouseError } from '../shared/errors';

const CITY: Record<string, string> = { SZC1: 'Szczecin', WAW1: 'Warszawa' };
const WAREHOUSES = Object.keys(CITY);
const isoDate = (d: Date) =>
  `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
const inDays = (n: number) => {
  const d = new Date();
  d.setDate(d.getDate() + n);
  d.setHours(0, 0, 0, 0);
  return d;
};

export interface NewTransferDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-310 Nowe przesunięcie (84 DLG-310.01 → toast „Wysłano do planowania”, X1 422 TRANSFER_NOT_INSERTABLE). */
export function NewTransferDialog({ open, onOpenChange }: NewTransferDialogProps) {
  const { t } = useTranslation();
  const stock = useStockLevelsQuery();
  const mutation = useCreateTransferMutation();
  const toError = useWarehouseError();
  const [from, setFrom] = React.useState('SZC1');
  const [to, setTo] = React.useState('WAW1');
  const [product, setProduct] = React.useState('');
  const [quantity, setQuantity] = React.useState(240);
  const [neededBy, setNeededBy] = React.useState<Date | undefined>(() => inDays(3));
  const [submitted, setSubmitted] = React.useState(false);

  // Products with free stock in the source warehouse.
  const options = React.useMemo(
    () =>
      (stock.data ?? [])
        .filter(s => s.warehouseCode === from)
        .map(s => ({ name: s.productName, available: s.onHand - s.reserved - s.blocked }))
        .filter(o => o.available > 0),
    [stock.data, from]
  );
  const selected = options.find(o => o.name === product) ?? options[0];

  React.useEffect(() => {
    if (!open) return;
    setFrom('SZC1');
    setTo('WAW1');
    setProduct('');
    setQuantity(240);
    setNeededBy(inDays(3));
    setSubmitted(false);
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open]);

  const changeFrom = (code: string) => {
    setFrom(code);
    setProduct('');
    if (code === to) setTo(WAREHOUSES.find(w => w !== code)!);
  };
  const changeTo = (code: string) => {
    setTo(code);
    if (code === from) {
      setFrom(WAREHOUSES.find(w => w !== code)!);
      setProduct('');
    }
  };

  const max = selected?.available ?? 0;
  // The default 240 szt. must not exceed what the source warehouse can release.
  React.useEffect(() => {
    if (open && max > 0) setQuantity(q => Math.min(q, max));
  }, [open, max, selected?.name]);
  const quantityError =
    selected && quantity > max ? t('warehouse.transfers.newDialog.maxQuantity', { count: max }) : undefined;
  const dateError = submitted && !neededBy ? t('warehouse.transfers.newDialog.dateRequired') : undefined;
  const estimate = estimateTransferPrice(Math.max(quantity, 0));

  const submit = () => {
    setSubmitted(true);
    if (!selected || !neededBy || quantity < 1 || quantityError) return;
    mutation.mutate(
      { from, to, productName: selected.name, quantity, neededBy: isoDate(neededBy) },
      {
        onSuccess: () => {
          toast.success(t('warehouse.transfers.newDialog.sent'));
          onOpenChange(false);
        },
      }
    );
  };

  const warehouseSelect = (value: string, onChange: (code: string) => void) => (
    <Select value={value} onValueChange={onChange}>
      <SelectTrigger className='w-full'>
        <SelectValue />
      </SelectTrigger>
      <SelectContent>
        {WAREHOUSES.map(code => (
          <SelectItem key={code} value={code}>
            {`${code} · ${CITY[code]}`}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  );

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.transfers.newDialog.title')}
      description={t('warehouse.transfers.newDialog.description')}
      submitLabel={
        <>
          <Send aria-hidden />
          {t('warehouse.transfers.newDialog.submit')}
        </>
      }
      onSubmit={submit}
      submitting={mutation.isPending}
      submitDisabled={!selected}
      error={toError(mutation.error)}
    >
      <div className='grid gap-4 sm:grid-cols-2'>
        <Field label={t('warehouse.transfers.newDialog.from')} required>
          {warehouseSelect(from, changeFrom)}
        </Field>
        <Field label={t('warehouse.transfers.newDialog.to')} required>
          {warehouseSelect(to, changeTo)}
        </Field>
        <Field
          label={t('warehouse.transfers.newDialog.product')}
          required
          className='min-w-0'
          error={!stock.isLoading && !selected ? t('warehouse.transfers.newDialog.noStock') : undefined}
        >
          <Select value={selected?.name ?? ''} onValueChange={setProduct} disabled={!selected}>
            <SelectTrigger className='w-full min-w-0 [&>span]:min-w-0 [&>span]:truncate'>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {options.map(o => (
                <SelectItem key={o.name} value={o.name}>
                  {o.name}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        <Field label={t('warehouse.transfers.newDialog.quantity')}>
          <NumberStepper
            value={quantity}
            onValueChange={setQuantity}
            min={1}
            unit={t('warehouse.common.pcs')}
            hint={t('warehouse.common.pcs')}
            error={quantityError}
            aria-label={t('warehouse.transfers.newDialog.quantity')}
          />
        </Field>
      </div>
      <Field label={t('warehouse.transfers.newDialog.neededBy')} error={dateError}>
        <DatePicker mode='single' value={neededBy} onChange={setNeededBy} disabledDays={{ before: inDays(0) }} className='w-full' />
      </Field>
      <div className='flex items-baseline justify-between gap-4'>
        <span className='type-body text-muted-foreground'>{t('warehouse.transfers.newDialog.estimate')}</span>
        <span className='type-body-strong text-foreground tabular-nums'>
          {t(estimate.byDelta ? 'warehouse.transfers.newDialog.priceByDelta' : 'warehouse.transfers.newDialog.priceMin', {
            price: formatMoney(estimate.price),
          })}
        </span>
      </div>
    </FormDialog>
  );
}
