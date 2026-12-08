import { Link, useNavigate } from '@tanstack/react-router';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { ReplenishmentItem } from '@/api/analytics/forecast-types';
import { useSavePurchaseOrder } from '@/api/trade/purchaseOrders';
import { useSellerWarehousesQuery } from '@/api/warehouse/warehouses';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatDate } from '@/lib/format';

import { analysisErrorCopy } from '../analysis-errors';
import { qty } from '../analysis-format';

import { groupDrafts, toPurchaseOrderInput, withWarehouse } from './draft-orders-model';
import { warsawDay } from './replenishment-search';

const ORDERS_LIST = '/supplier/inventory/trade/purchase-orders';
const NEW_ORDER = '/supplier/inventory/trade/purchase-orders/new';

export interface CreateDraftOrdersDialogProps {
  items: ReplenishmentItem[];
  /** The run the recommendation comes from (its finish time goes into the note). */
  runDate: string;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** The position the recommendation was made from: `quantity = S − (available + on order)`, shown with the numbers. */
export function quantityFormula(item: ReplenishmentItem): { level: number; position: number } {
  const position = (item.available ?? 0) + (item.onOrder ?? 0);
  return { level: (item.suggestedQty ?? 0) + position, position };
}

/**
 * "Zamów" / "Utwórz zamówienia": one draft (`DRAFT`) per supplier and warehouse through the existing purchase-order
 * API, `netPrice` left to the server, the note naming the run. Nothing is sent to a supplier. Products without a
 * supplier are listed with a link to an empty draft; those without a warehouse get one chosen here.
 */
export function CreateDraftOrdersDialog({ items, runDate, open, onOpenChange }: CreateDraftOrdersDialogProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const warehouses = useSellerWarehousesQuery();
  const save = useSavePurchaseOrder();
  const [warehouseId, setWarehouseId] = React.useState('');
  const [created, setCreated] = React.useState<string[]>([]);
  const [failure, setFailure] = React.useState<unknown>(null);
  const [busy, setBusy] = React.useState(false);
  const today = warsawDay();

  React.useEffect(() => {
    if (open) {
      setWarehouseId('');
      setCreated([]);
      setFailure(null);
    }
  }, [open]);

  const plan = React.useMemo(() => {
    const base = groupDrafts(items, today);
    if (!warehouseId || base.withoutWarehouse.length === 0) return base;
    const merged = groupDrafts([...items.filter((i) => !base.withoutWarehouse.includes(i)), ...withWarehouse(base.withoutWarehouse, warehouseId)], today);
    return merged;
  }, [items, today, warehouseId]);

  const toOrder = items.filter((i) => (i.suggestedQty ?? 0) > 0);
  const skipped = items.length - toOrder.length;
  const unresolved = warehouseId ? [] : plan.withoutWarehouse;
  const nameOf = (id: string) => (warehouses.data ?? []).find((w) => w.id === id)?.name ?? t('analysis.draft.warehouseLastReceipt');
  const byId = new Map(items.map((i) => [i.productId, i]));
  const units = Object.fromEntries(items.map((i) => [i.productId, i.unit]));

  const submit = async () => {
    setBusy(true);
    setFailure(null);
    const ids = [...created];
    try {
      for (let i = ids.length; i < plan.groups.length; i += 1) {
        const order = await save.mutateAsync(toPurchaseOrderInput(plan.groups[i]!, today, runDate, units));
        ids.push(order.id);
        setCreated([...ids]);
      }
    } catch (error) {
      setFailure(error);
      setBusy(false);
      return;
    }
    setBusy(false);
    onOpenChange(false);
    if (ids.length === 1) void navigate({ to: '/supplier/inventory/trade/purchase-orders/$id', params: { id: ids[0]! } });
    else void navigate({ to: ORDERS_LIST });
  };

  const error = failure ? analysisErrorCopy(t, failure) : null;

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={t('analysis.draft.title')}
      description={t('analysis.draft.description')}
      submitLabel={plan.groups.length === 0 ? t('analysis.draft.submitNone') : t('analysis.draft.submit', { count: plan.groups.length })}
      onSubmit={() => void submit()}
      submitting={busy}
      submitDisabled={plan.groups.length === 0 || unresolved.length > 0}
      error={error ? { title: t('analysis.draft.failed', { done: created.length, total: plan.groups.length }), description: error.description } : null}
    >
      {skipped > 0 ? <p className='type-caption text-muted-foreground'>{t('analysis.draft.skipped', { count: skipped })}</p> : null}

      {plan.withoutWarehouse.length > 0 ? (
        <Field label={t('analysis.draft.pickWarehouse', { count: plan.withoutWarehouse.length })} required hint={t('analysis.draft.pickWarehouseHint')}>
          <Select value={warehouseId} onValueChange={setWarehouseId}>
            <SelectTrigger aria-label={t('analysis.draft.warehouse')}>
              <SelectValue placeholder={t('analysis.draft.warehousePlaceholder')} />
            </SelectTrigger>
            <SelectContent>
              {(warehouses.data ?? []).map((w) => (
                <SelectItem key={w.id} value={w.id}>
                  {w.code} · {w.name}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
      ) : null}

      {plan.groups.map((group) => (
        <section key={`${group.supplierId}|${group.warehouseId}`} className='flex flex-col gap-2 rounded-md border border-border p-3' data-testid='draft-group' aria-label={group.supplierName}>
          <header className='flex flex-wrap items-baseline justify-between gap-2'>
            <span className='type-body-strong'>{group.supplierName}</span>
            <span className='type-caption text-muted-foreground'>
              {t('analysis.draft.groupMeta', { warehouse: nameOf(group.warehouseId) })}
              {group.expectedDate ? ` · ${t('analysis.draft.expected', { date: formatDate(group.expectedDate) })}` : ''}
            </span>
          </header>
          <ul className='flex flex-col gap-1'>
            {group.lines.map((line) => {
              const item = byId.get(line.productId);
              const f = item ? quantityFormula(item) : null;
              return (
                <li key={line.productId} className='flex flex-wrap items-baseline justify-between gap-2 type-body'>
                  <span>
                    {item?.name} <span className='type-mono text-muted-foreground'>{item?.sku}</span>
                  </span>
                  <span className='tabular-nums'>
                    {qty(line.quantity)} {item?.unit}
                    {f ? <span className='type-caption text-muted-foreground'> = {qty(f.level)} − {qty(f.position)}</span> : null}
                  </span>
                </li>
              );
            })}
          </ul>
        </section>
      ))}

      {plan.withoutSupplier.length > 0 ? (
        <Notice
          tone='warning'
          title={t('analysis.draft.noSupplier.title', { count: plan.withoutSupplier.length })}
          description={
            <span className='flex flex-col gap-1'>
              <span>{t('analysis.draft.noSupplier.text')}</span>
              <ul className='list-disc pl-5' data-testid='without-supplier'>
                {plan.withoutSupplier.map((i) => (
                  <li key={i.productId}>
                    {i.name} <span className='type-mono'>{i.sku}</span>
                  </li>
                ))}
              </ul>
              <Link to={NEW_ORDER} className='w-fit text-primary underline-offset-2 hover:underline' onClick={() => onOpenChange(false)}>
                {t('analysis.draft.noSupplier.link')}
              </Link>
            </span>
          }
        />
      ) : null}

      <InfoNote iconClassName='mt-0' className='items-center'>
        {t('analysis.draft.neverSent')}
      </InfoNote>
    </FormDialog>
  );
}
