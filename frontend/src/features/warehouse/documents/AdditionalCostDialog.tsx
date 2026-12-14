import { Plus, Truck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  ADDITIONAL_COST_KINDS,
  allocationRows,
  type AdditionalCostKind,
  type CostAllocationKey,
  type StockDocCost,
  type StockDocLineInput,
} from '@/api/warehouse/documents';
import { CostAllocationTable } from '@/components/domain/warehouse/CostAllocationTable';
import { Field } from '@/components/forms/FormField';
import { RadioCard, RadioCardGroup } from '@/components/forms/RadioCard';
import { FormDialog } from '@/components/overlays/FormDialog';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';

import { parseDecimal } from './form-model';

export interface AdditionalCostDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Cost being edited; `null` = new cost. */
  cost: StockDocCost | null;
  lines: StockDocLineInput[];
  onSubmit: (cost: StockDocCost) => void;
}

const DEFAULT_KEY: Record<AdditionalCostKind, CostAllocationKey> = {
  TRANSPORT: 'weight',
  CUSTOMS: 'value',
  INSURANCE: 'value',
  OTHER: 'value',
};

/** DLG-306 Koszt dodatkowy (84 DLG-306.01 Dodaj koszt, .02 Anuluj) with the allocation preview. */
export function AdditionalCostDialog({ open, onOpenChange, cost, lines, onSubmit }: AdditionalCostDialogProps) {
  const { t } = useTranslation();
  const [kind, setKind] = React.useState<AdditionalCostKind>('TRANSPORT');
  const [amount, setAmount] = React.useState('');
  const [key, setKey] = React.useState<CostAllocationKey>('weight');
  const [touched, setTouched] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    setKind(cost?.kind ?? 'TRANSPORT');
    setAmount(cost ? cost.amount.replace('.', ',') : '');
    setKey(cost?.key ?? 'weight');
    setTouched(false);
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open, cost?.id]);

  const value = parseDecimal(amount);
  const invalid = value === null || value < 0;
  const total = invalid ? '0.00' : value.toFixed(2);

  const submit = () => {
    setTouched(true);
    if (invalid) return;
    onSubmit({ id: cost?.id ?? `c-${Date.now().toString(36)}`, kind, note: cost?.kind === kind ? cost.note : undefined, amount: total, key });
    onOpenChange(false);
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={t('warehouse.stockDocs.cost.title')}
      description={t('warehouse.stockDocs.cost.description')}
      submitLabel={
        cost ? (
          t('warehouse.stockDocs.cost.save')
        ) : (
          <>
            <Plus aria-hidden />
            {t('warehouse.stockDocs.cost.add')}
          </>
        )
      }
      onSubmit={submit}
    >
      <div className='grid gap-4 sm:grid-cols-2'>
        <Field label={t('warehouse.stockDocs.cost.kind')} required>
          <Select
            value={kind}
            onValueChange={next => {
              setKind(next as AdditionalCostKind);
              setKey(DEFAULT_KEY[next as AdditionalCostKind]);
            }}
          >
            <SelectTrigger className='w-full min-w-0'>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {ADDITIONAL_COST_KINDS.map(k => (
                <SelectItem key={k} value={k}>
                  {t(`warehouse.stockDocs.cost.kinds.${k}`)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        <Field
          label={t('warehouse.stockDocs.cost.amount')}
          required
          error={touched && invalid ? t('warehouse.stockDocs.cost.amountInvalid') : undefined}
        >
          <Input
            inputMode='decimal'
            value={amount}
            onChange={e => setAmount(e.target.value)}
            suffix='zł'
            aria-invalid={touched && invalid}
          />
        </Field>
      </div>
      <fieldset className='grid gap-2'>
        <legend className='type-body-strong mb-2 text-foreground'>{t('warehouse.stockDocs.cost.key')}</legend>
        <RadioCardGroup
          value={key}
          onValueChange={next => setKey(next as CostAllocationKey)}
          className='sm:grid-cols-2'
          aria-label={t('warehouse.stockDocs.cost.key')}
        >
          <RadioCard
            value='weight'
            icon={Truck}
            title={t('warehouse.stockDocs.cost.keys.weight.title')}
            description={t('warehouse.stockDocs.cost.keys.weight.description')}
          />
          <RadioCard
            value='value'
            icon={Truck}
            title={t('warehouse.stockDocs.cost.keys.value.title')}
            description={t('warehouse.stockDocs.cost.keys.value.description')}
          />
        </RadioCardGroup>
      </fieldset>
      {lines.length > 0 ? (
        <CostAllocationTable
          rows={allocationRows(lines, total, key)}
          totalCost={total}
          costLabel={t(`warehouse.stockDocs.cost.kinds.${kind}`).toLowerCase()}
          allocationKey={key}
        />
      ) : (
        <p className='type-caption rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
          {t('warehouse.stockDocs.cost.noLines')}
        </p>
      )}
    </FormDialog>
  );
}
