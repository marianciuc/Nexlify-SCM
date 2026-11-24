import { CircleAlert, Plus, Trash2 } from 'lucide-react';
import * as React from 'react';
import {
  Controller,
  type ArrayPath,
  type Control,
  type FieldArray,
  type FieldValues,
  type Path,
  useFieldArray,
  useWatch,
} from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { currentLanguage, formatMoney, formatQuantity } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma `TierPriceTable` (18:2672) `Mode`. `Error` is derived from validation in edit mode. */
export type TierPriceTableMode = 'Read' | 'Edit' | 'Error';

/** One quantity tier. `unitPrice` is a decimal string (`"23.40"`; `,` accepted while typing). */
export interface PriceTier {
  minQty: number;
  unitPrice: string;
}

export type TierIssueCode = 'qtyNotIncreasing' | 'priceNotDecreasing' | 'qtyInvalid' | 'priceInvalid';

export interface TierIssue {
  index: number;
  field: 'minQty' | 'unitPrice';
  code: TierIssueCode;
  /** Previous tier quantity (for the message). */
  prevQty?: number;
}

const toNumber = (price: string | number | undefined): number => {
  if (price === undefined || price === null || price === '') return Number.NaN;
  return Number(String(price).replace(/\s/g, '').replace(',', '.'));
};

/**
 * Tier rules (Figma description, DLG-201): quantities strictly increasing (first ≥ 1), prices > 0 and strictly
 * decreasing. Returns one issue per offending cell, in row order.
 */
export function validateTiers(tiers: ReadonlyArray<Partial<PriceTier>>): TierIssue[] {
  const issues: TierIssue[] = [];
  tiers.forEach((tier, index) => {
    const qty = Number(tier.minQty);
    const price = toNumber(tier.unitPrice);
    if (!Number.isInteger(qty) || qty < 1) issues.push({ index, field: 'minQty', code: 'qtyInvalid' });
    else if (index > 0) {
      const prevQty = Number(tiers[index - 1]?.minQty);
      if (Number.isFinite(prevQty) && qty <= prevQty) issues.push({ index, field: 'minQty', code: 'qtyNotIncreasing', prevQty });
    }
    if (!Number.isFinite(price) || price <= 0) issues.push({ index, field: 'unitPrice', code: 'priceInvalid' });
    else if (index > 0) {
      const prevPrice = toNumber(tiers[index - 1]?.unitPrice);
      if (Number.isFinite(prevPrice) && price >= prevPrice) {
        issues.push({ index, field: 'unitPrice', code: 'priceNotDecreasing', prevQty: Number(tiers[index - 1]?.minQty) });
      }
    }
  });
  return issues;
}

/** Zod schema with the same rules, for forms that validate through `zodResolver`. */
export const priceTiersSchema = z
  .array(z.object({ minQty: z.coerce.number(), unitPrice: z.string() }))
  .min(1)
  .superRefine((tiers, ctx) => {
    for (const issue of validateTiers(tiers)) {
      ctx.addIssue({ code: z.ZodIssueCode.custom, path: [issue.index, issue.field], message: issue.code });
    }
  });

function useIssueMessage() {
  const { t } = useTranslation();
  return (issue: TierIssue, tiers: ReadonlyArray<Partial<PriceTier>>, unit: string) =>
    t(`domain.tierPrice.errors.${issue.code}`, {
      qty: formatQuantity(tiers[issue.index]?.minQty ?? null, unit),
      prev: formatQuantity(issue.prevQty ?? null, unit),
    });
}

const HEADER = 'flex items-start gap-2 bg-muted px-3 py-2 type-caption-strong text-muted-foreground';

// ---------------------------------------------------------------------------------------------- read

export interface TierPriceTableProps extends Omit<React.ComponentProps<'div'>, 'children'> {
  tiers: ReadonlyArray<PriceTier>;
  unit?: string;
}

/** Read mode (product card, SCR-103): `od 50 szt. · 23,40 zł`. */
export function TierPriceTable({ tiers, unit = 'szt.', className, ...props }: TierPriceTableProps) {
  const { t } = useTranslation();
  return (
    <div
      data-slot='tier-price-table'
      data-mode='Read'
      className={cn('w-full max-w-[360px] overflow-hidden rounded-lg border border-border bg-card', className)}
      {...props}
    >
      <table className='w-full'>
        <thead>
          <tr className={HEADER}>
            <th scope='col' className='flex-1 text-left font-medium'>
              {t('domain.tierPrice.fromQty')}
            </th>
            <th scope='col' className='text-right font-medium'>
              {t('domain.tierPrice.unitPrice', { unit })}
            </th>
          </tr>
        </thead>
        <tbody>
          {tiers.map((tier, i) => (
            <tr key={tier.minQty} className={cn('flex items-center gap-2 px-3 py-2.5 type-body text-foreground', i < tiers.length - 1 && 'border-b border-border')}>
              <td className='flex-1'>{t('domain.tierPrice.from', { qty: formatQuantity(tier.minQty, unit) })}</td>
              <td className='type-body-strong tabular-nums text-right'>{formatMoney(tier.unitPrice)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

TierPriceTable.displayName = 'TierPriceTable';

// ---------------------------------------------------------------------------------------------- edit

export interface TierPriceTableFieldProps<T extends FieldValues, N extends ArrayPath<T>> {
  control: Control<T>;
  /** Path of the `PriceTier[]` field array. */
  name: N;
  unit?: string;
  /** Maximum number of tiers (default 5). */
  maxTiers?: number;
  disabled?: boolean;
  className?: string;
}

/**
 * Edit mode (offer form, DLG-201): react-hook-form field array of quantity + net price inputs, "Dodaj próg",
 * row removal (the first tier stays). Invalid cells get the Figma Error look and the message under the table.
 * The array registers a `validate` rule, so `handleSubmit` is blocked while any rule fails.
 */
export function TierPriceTableField<T extends FieldValues, N extends ArrayPath<T>>({
  control,
  name,
  unit = 'szt.',
  maxTiers = 5,
  disabled = false,
  className,
}: TierPriceTableFieldProps<T, N>) {
  const { t } = useTranslation();
  const message = useIssueMessage();
  const messageId = React.useId();
  const { fields, append, remove } = useFieldArray({
    control,
    name,
    rules: {
      validate: value => {
        const tiers = value as unknown as PriceTier[];
        return validateTiers(tiers).length === 0 || 'tiers';
      },
    },
  });
  const watched = (useWatch({ control, name: name as unknown as Path<T> }) ?? []) as PriceTier[];
  const issues = validateTiers(watched);
  const invalid = (index: number, field: TierIssue['field']) => issues.some(i => i.index === index && i.field === field);
  const mode: TierPriceTableMode = issues.length ? 'Error' : 'Edit';
  // API decimals use a dot; Polish / Russian users read and type a comma (validateTiers accepts both).
  const decimalComma = currentLanguage() !== 'en';

  const addTier = () => {
    const last = watched[watched.length - 1];
    append({ minQty: last ? Number(last.minQty) * 2 || 1 : 1, unitPrice: '' } as FieldArray<T, N>);
  };

  return (
    <div data-slot='tier-price-table' data-mode={mode} className={cn('flex w-full max-w-[360px] flex-col items-start gap-2', className)}>
      <div className='w-full overflow-hidden rounded-lg border border-border bg-card' role='group' aria-label={t('domain.tierPrice.label')}>
        <div className={HEADER} aria-hidden='true'>
          <span className='flex-1'>{t('domain.tierPrice.fromQty')}</span>
          <span>{t('domain.tierPrice.unitPrice', { unit })}</span>
        </div>
        {fields.map((field, index) => {
          const qtyInvalid = invalid(index, 'minQty');
          const priceInvalid = invalid(index, 'unitPrice');
          return (
            <div key={field.id} className={cn('flex items-center gap-2 px-3 py-1.5', index < fields.length - 1 && 'border-b border-border')}>
              <Controller
                control={control}
                name={`${name}.${index}.minQty` as Path<T>}
                render={({ field: f }) => (
                  <Input
                    {...f}
                    value={f.value ?? ''}
                    onChange={e => f.onChange(e.target.value === '' ? '' : Number(e.target.value))}
                    type='number'
                    inputMode='numeric'
                    min={1}
                    disabled={disabled}
                    suffix={unit}
                    containerClassName='w-[120px]'
                    aria-label={t('domain.tierPrice.qtyLabel', { n: index + 1 })}
                    aria-invalid={qtyInvalid || undefined}
                    aria-describedby={qtyInvalid ? messageId : undefined}
                  />
                )}
              />
              <span className='flex-1' />
              <Controller
                control={control}
                name={`${name}.${index}.unitPrice` as Path<T>}
                render={({ field: f }) => (
                  <Input
                    {...f}
                    value={decimalComma ? String(f.value ?? '').replace('.', ',') : (f.value ?? '')}
                    inputMode='decimal'
                    disabled={disabled}
                    suffix='zł'
                    errorIcon
                    containerClassName='w-[140px]'
                    aria-label={t('domain.tierPrice.priceLabel', { n: index + 1 })}
                    aria-invalid={priceInvalid || undefined}
                    aria-describedby={priceInvalid ? messageId : undefined}
                  />
                )}
              />
              {index === 0 ? (
                <span className='size-8 shrink-0' aria-hidden='true' />
              ) : (
                <Button
                  type='button'
                  variant='ghost'
                  size='icon-sm'
                  disabled={disabled}
                  onClick={() => remove(index)}
                  aria-label={t('domain.tierPrice.remove', { n: index + 1 })}
                  title={t('domain.tierPrice.remove', { n: index + 1 })}
                >
                  <Trash2 aria-hidden='true' className='size-4' />
                </Button>
              )}
            </div>
          );
        })}
      </div>
      <Button type='button' variant='ghost' size='sm' className='type-body-strong' disabled={disabled || fields.length >= maxTiers} onClick={addTier}>
        <Plus aria-hidden='true' />
        {t('domain.tierPrice.add')}
      </Button>
      {issues[0] ? (
        <p id={messageId} role='alert' className='flex items-center gap-1.5 type-caption text-destructive'>
          <CircleAlert aria-hidden='true' className='size-3.5 shrink-0' />
          {message(issues[0], watched, unit)}
        </p>
      ) : null}
    </div>
  );
}

TierPriceTableField.displayName = 'TierPriceTableField';
