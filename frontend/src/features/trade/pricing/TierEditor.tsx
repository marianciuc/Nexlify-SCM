import { Plus, Trash2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { DatePicker } from '@/components/forms/DatePicker';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { fromIsoDay, toIsoDay } from '@/lib/format';
import { cn } from '@/lib/utils';

import { ProductPicker } from '../../warehouse/products/ProductPicker';
import { PriceInput } from '../price-text';
import { WrapCell } from '../trade-cells';
import { PRICE_CURRENCY } from '../TradeAccess';

import { emptyTier, groupByProduct, type TierErrors, type TierRow } from './price-model';

export interface TierEditorProps {
  rows: TierRow[];
  onChange: (rows: TierRow[]) => void;
  /** Individual counterparty prices carry a validity period per tier; a price list has one period of its own. */
  withPeriod?: boolean;
  /** Errors by `TierRow.key`, shown once the form was submitted. */
  errors?: Record<string, TierErrors>;
  disabled?: boolean;
}

/**
 * Tiers edited per product: each product has its own steps "from N pieces, X zł net" (`minQty`, 4-decimal net
 * price per base unit). A product is added through the picker, a step with "Dodaj próg".
 */
export function TierEditor({ rows, onChange, withPeriod = false, errors = {}, disabled }: TierEditorProps) {
  const { t } = useTranslation();
  const groups = groupByProduct(rows);
  const patch = (key: string, change: Partial<TierRow>) =>
    onChange(rows.map(r => (r.key === key ? { ...r, ...change } : r)));
  const addTier = (productId: string) => {
    const last = rows.filter(r => r.productId === productId).at(-1);
    if (!last) return;
    const maxQty = Math.max(0, ...rows.filter(r => r.productId === productId).map(r => Number(r.minQty) || 0));
    onChange([...rows, emptyTier({ id: last.productId, sku: last.sku, name: last.name, baseUnitLabel: last.unitLabel }, String(maxQty + 1))]);
  };
  const columns = withPeriod
    ? 'sm:grid-cols-[7rem_9rem_minmax(0,1fr)_minmax(0,1fr)_2.5rem]'
    : 'sm:grid-cols-[7rem_9rem_2.5rem]';

  return (
    <div className='flex min-w-0 flex-col gap-4'>
      {groups.length === 0 ? (
        <p className='type-body text-muted-foreground'>{t('trade.pricing.editor.empty')}</p>
      ) : null}
      {groups.map(group => (
        <div
          key={group.productId}
          role='group'
          aria-label={group.name}
          className='flex min-w-0 flex-col gap-2 rounded-md border border-border p-3'
        >
          <div className='flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1'>
            <WrapCell secondary={group.sku} className='type-body-strong'>
              {group.name}
            </WrapCell>
            <Button
              type='button'
              variant='ghost'
              size='sm'
              disabled={disabled}
              onClick={() => onChange(rows.filter(r => r.productId !== group.productId))}
            >
              <Trash2 aria-hidden />
              {t('trade.pricing.editor.removeProduct')}
            </Button>
          </div>
          <div className={cn('hidden gap-3 sm:grid', columns)} aria-hidden>
            <span className='type-caption text-muted-foreground'>{t('trade.pricing.editor.minQty')}</span>
            <span className='type-caption text-muted-foreground'>{t('trade.pricing.editor.netPrice')}</span>
            {withPeriod ? (
              <>
                <span className='type-caption text-muted-foreground'>{t('trade.pricing.editor.validFrom')}</span>
                <span className='type-caption text-muted-foreground'>{t('trade.pricing.editor.validTo')}</span>
              </>
            ) : null}
            <span />
          </div>
          {group.tiers.map((tier, index) => {
            const e = errors[tier.key] ?? {};
            const label = `${group.name} #${index + 1}`;
            return (
              <div key={tier.key} className='flex flex-col gap-1'>
                <div className={cn('grid items-start gap-3', columns)}>
                  <Input
                    value={tier.minQty}
                    onChange={ev => patch(tier.key, { minQty: ev.target.value })}
                    inputMode='numeric'
                    // the base unit of the product when known (a picked product); a loaded tier has none
                    suffix={tier.unitLabel}
                    aria-label={t('trade.pricing.editor.minQtyOf', { name: label })}
                    aria-invalid={Boolean(e.minQty)}
                    className='text-right tabular-nums'
                    disabled={disabled}
                  />
                  <PriceInput
                    value={tier.netPrice}
                    onValueChange={netPrice => patch(tier.key, { netPrice })}
                    inputMode='decimal'
                    suffix={PRICE_CURRENCY}
                    aria-label={t('trade.pricing.editor.netPriceOf', { name: label })}
                    aria-invalid={Boolean(e.netPrice)}
                    className='text-right tabular-nums'
                    disabled={disabled}
                  />
                  {withPeriod ? (
                    <>
                      <DatePicker
                        mode='single'
                        value={tier.validFrom ? fromIsoDay(tier.validFrom) : undefined}
                        onChange={date => patch(tier.key, { validFrom: date ? toIsoDay(date) : '' })}
                        aria-label={t('trade.pricing.editor.validFromOf', { name: label })}
                        placeholder={t('trade.pricing.editor.openDate')}
                      />
                      <DatePicker
                        mode='single'
                        value={tier.validTo ? fromIsoDay(tier.validTo) : undefined}
                        onChange={date => patch(tier.key, { validTo: date ? toIsoDay(date) : '' })}
                        aria-label={t('trade.pricing.editor.validToOf', { name: label })}
                        aria-invalid={Boolean(e.validTo)}
                        placeholder={t('trade.pricing.editor.openDate')}
                      />
                    </>
                  ) : null}
                  <Button
                    type='button'
                    variant='ghost'
                    size='icon'
                    aria-label={t('trade.pricing.editor.removeTier', { name: label })}
                    disabled={disabled}
                    onClick={() => onChange(rows.filter(r => r.key !== tier.key))}
                  >
                    <Trash2 aria-hidden />
                  </Button>
                </div>
                {e.minQty || e.netPrice || e.validTo ? (
                  <p role='alert' className='type-caption text-destructive'>
                    {[
                      e.minQty ? t(`trade.pricing.editor.errors.minQty.${e.minQty}`) : null,
                      e.netPrice ? t('trade.pricing.editor.errors.netPrice') : null,
                      e.validTo ? t('trade.pricing.editor.errors.validTo') : null,
                    ]
                      .filter(Boolean)
                      .join(' ')}
                  </p>
                ) : null}
              </div>
            );
          })}
          <div>
            <Button type='button' variant='outline' size='sm' disabled={disabled} onClick={() => addTier(group.productId)}>
              <Plus aria-hidden />
              {t('trade.pricing.editor.addTier')}
            </Button>
          </div>
        </div>
      ))}
      <div className='max-w-md'>
        <ProductPicker
          value={null}
          disabled={disabled}
          aria-label={t('trade.pricing.editor.addProduct')}
          placeholder={t('trade.pricing.editor.addProduct')}
          onChange={product => {
            if (!product) return;
            // a product already in the editor gets another tier instead of a second group
            if (rows.some(r => r.productId === product.id)) addTier(product.id);
            else onChange([...rows, emptyTier(product)]);
          }}
        />
      </div>
    </div>
  );
}
