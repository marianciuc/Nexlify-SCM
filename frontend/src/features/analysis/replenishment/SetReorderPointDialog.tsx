import { useQueryClient } from '@tanstack/react-query';
import { Info } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { forecastKeys, useReplenishmentDetail } from '@/api/analytics/forecast';
import type { LevelView, ReplenishmentDetail, ReplenishmentItem } from '@/api/analytics/forecast-types';
import { useTenantId } from '@/api/tenant';
import { useSaveStockLevelMutation } from '@/api/warehouse';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';

import { useWarehouseError } from '../../warehouse/shared/errors';
import { qty } from '../analysis-format';

const MAX_LEVEL = 2_147_483_647;

/** Whole non-negative number, `null` for blank, `undefined` when it is not one. */
const whole = (text: string): number | null | undefined => {
  const value = text.trim();
  if (value === '') return null;
  if (!/^\d+$/.test(value)) return undefined;
  const n = Number(value);
  return n > MAX_LEVEL ? undefined : n;
};

export interface SetReorderPointDialogProps {
  item: ReplenishmentItem;
  /** The product's detail when the caller has it (card A02); the list fetches it when the dialog opens. */
  detail?: ReplenishmentDetail;
  /** The run the recommendation comes from, stored with the change (`forecastRunId`). */
  runId: string;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** Warehouse to start with: the item's own, else the only one, else none (the user picks). */
export function defaultWarehouse(levels: LevelView[], preferred: string | null): string {
  if (preferred && levels.some((l) => l.warehouseId === preferred)) return preferred;
  return levels.length === 1 ? levels[0]!.warehouseId : '';
}

/**
 * "Ustaw punkt zamówienia" (plan decision 9): the company-wide recommendation is written into one warehouse with
 * `source: 'FORECAST'` and the run. `max` and `reorderQty` of the warehouse are kept; when `max` is set and below the
 * new point the server would refuse (max ≥ min), so `max` is prefilled with the order-up-to level S and marked.
 */
export function SetReorderPointDialog({ item, detail: given, runId, open, onOpenChange }: SetReorderPointDialogProps) {
  const { t } = useTranslation();
  const fetched = useReplenishmentDetail(item.productId, { enabled: open && !given });
  const detail = given ?? fetched.data;
  const levels = React.useMemo(() => detail?.levels ?? [], [detail]);
  const recommended = detail?.calculation?.reorderPoint ?? item.reorderPoint;
  const orderUpTo = detail?.calculation?.orderUpTo ?? null;
  const mutation = useSaveStockLevelMutation();
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  const toError = useWarehouseError();

  const [warehouseId, setWarehouseId] = React.useState('');
  const [min, setMin] = React.useState('');
  const [max, setMax] = React.useState('');
  const [reorderQty, setReorderQty] = React.useState('');
  const [raised, setRaised] = React.useState(false);
  const [submitted, setSubmitted] = React.useState(false);

  const level = levels.find((l) => l.warehouseId === warehouseId);

  const fill = React.useCallback(
    (target: LevelView | undefined, rop: number | null) => {
      setMin(rop === null ? '' : String(rop));
      const currentMax = target?.maxLevel ?? null;
      const mustRaise = currentMax !== null && rop !== null && currentMax < rop && orderUpTo !== null;
      setRaised(mustRaise);
      setMax(mustRaise ? String(orderUpTo) : currentMax === null ? '' : String(currentMax));
      setReorderQty(target?.reorderQty == null ? '' : String(target.reorderQty));
    },
    [orderUpTo],
  );

  // (Re)start when the dialog opens or the detail arrives.
  React.useEffect(() => {
    if (!open) return;
    const start = defaultWarehouse(levels, item.warehouseId);
    setWarehouseId(start);
    fill(levels.find((l) => l.warehouseId === start), recommended);
    setSubmitted(false);
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- restart only on open / data arrival
  }, [open, item.productId, levels, recommended]);

  const pickWarehouse = (id: string) => {
    setWarehouseId(id);
    fill(levels.find((l) => l.warehouseId === id), whole(min) ?? recommended);
  };

  const minValue = whole(min);
  const maxValue = whole(max);
  const qtyValue = whole(reorderQty);
  const errors = {
    warehouse: warehouseId ? undefined : t('analysis.reorderPoint.warehouseRequired'),
    min: minValue === null || minValue === undefined ? t('analysis.reorderPoint.minInvalid') : undefined,
    max:
      maxValue === undefined
        ? t('analysis.reorderPoint.numberInvalid')
        : maxValue !== null && typeof minValue === 'number' && maxValue < minValue
          ? t('analysis.reorderPoint.maxBelowMin', { min: minValue })
          : undefined,
    reorderQty: qtyValue === undefined || qtyValue === 0 ? t('analysis.reorderPoint.qtyInvalid') : undefined,
  };

  const submit = () => {
    setSubmitted(true);
    if (Object.values(errors).some(Boolean) || !level) return;
    mutation.mutate(
      {
        id: `${level.warehouseId}:${item.productId}`,
        min: minValue as number,
        max: maxValue ?? null,
        reorderQty: qtyValue ?? null,
        target: { warehouseId: level.warehouseId, warehouseCode: level.code, productId: item.productId, productName: item.name },
        source: 'FORECAST',
        forecastRunId: runId,
      },
      {
        onSuccess: () => {
          // the product card and the list read the levels and "current here" of the old values (5 min stale time);
          // the stock-level history is refreshed by the mutation itself
          void queryClient.invalidateQueries({ queryKey: forecastKeys.all(tenant) });
          toast.success(t('analysis.reorderPoint.saved', { warehouse: level.code }));
          onOpenChange(false);
        },
      },
    );
  };

  const shown = <K extends keyof typeof errors>(key: K) => (submitted ? errors[key] : undefined);

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='md'
      title={t('analysis.reorderPoint.title')}
      description={t('analysis.reorderPoint.description', { product: item.name, sku: item.sku })}
      submitLabel={t('analysis.reorderPoint.save')}
      onSubmit={submit}
      submitting={mutation.isPending}
      submitDisabled={levels.length === 0}
      error={toError(mutation.error)}
    >
      <InfoNote icon={Info} iconClassName='mt-0' className='items-center'>
        {t('analysis.reorderPoint.companyWide')}
      </InfoNote>
      {fetched.isLoading && !given ? <p className='type-caption text-muted-foreground'>{t('analysis.reorderPoint.loading')}</p> : null}
      {detail && levels.length === 0 ? <Notice tone='warning' title={t('analysis.reorderPoint.noLevels.title')} description={t('analysis.reorderPoint.noLevels.text')} /> : null}
      <Field label={t('analysis.reorderPoint.warehouse')} required error={shown('warehouse')}>
        <Select value={warehouseId} onValueChange={pickWarehouse} disabled={levels.length === 0}>
          <SelectTrigger aria-label={t('analysis.reorderPoint.warehouse')}>
            <SelectValue placeholder={t('analysis.reorderPoint.warehousePlaceholder')} />
          </SelectTrigger>
          <SelectContent>
            {levels.map((l) => (
              <SelectItem key={l.warehouseId} value={l.warehouseId}>
                {l.code}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <dl className='grid grid-cols-2 gap-x-4 gap-y-1 rounded-md bg-muted px-3 py-2 type-caption'>
        <dt className='text-muted-foreground'>{t('analysis.reorderPoint.recommended')}</dt>
        <dd className='text-right tabular-nums'>{qty(recommended)}</dd>
        <dt className='text-muted-foreground'>{t('analysis.reorderPoint.currentTotal')}</dt>
        <dd className='text-right tabular-nums'>{qty(item.currentRopTotal)}</dd>
        <dt className='text-muted-foreground'>{t('analysis.reorderPoint.currentHere')}</dt>
        <dd className='text-right tabular-nums' data-testid='current-here'>{qty(level?.reorderPoint ?? null)}</dd>
      </dl>
      <div className='grid gap-4 sm:grid-cols-3'>
        <Field label={t('analysis.reorderPoint.min')} hint={t('analysis.reorderPoint.minHint')} required error={shown('min')}>
          <Input inputMode='numeric' value={min} onChange={(e) => setMin(e.target.value)} suffix={item.unit} />
        </Field>
        <Field label={t('analysis.reorderPoint.max')} hint={t('analysis.reorderPoint.maxHint')} error={shown('max')}>
          <Input inputMode='numeric' value={max} onChange={(e) => { setMax(e.target.value); setRaised(false); }} suffix={item.unit} />
        </Field>
        <Field label={t('analysis.reorderPoint.qty')} hint={t('analysis.reorderPoint.qtyHint')} error={shown('reorderQty')}>
          <Input inputMode='numeric' value={reorderQty} onChange={(e) => setReorderQty(e.target.value)} suffix={item.unit} />
        </Field>
      </div>
      {raised ? (
        <p className='type-caption text-status-warning-fg' data-testid='max-raised'>
          {t('analysis.reorderPoint.maxRaised', { level: orderUpTo, previous: level?.maxLevel })}
        </p>
      ) : null}
    </FormDialog>
  );
}
