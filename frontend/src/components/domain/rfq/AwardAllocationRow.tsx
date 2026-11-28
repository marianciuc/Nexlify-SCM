import { CircleAlert, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Combobox, type ComboboxOption } from '@/components/forms/Combobox';
import { Money } from '@/components/money/Money';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { formatQuantity } from '@/lib/format';
import { cn } from '@/lib/utils';

/**
 * Figma `AwardAllocationRow` (21:3497) `Type`: catalog item, free-text item mapped to a product (FreeText),
 * free-text item not mapped yet (Unmapped — blocks the award).
 */
export type AwardAllocationType = 'Catalog' | 'FreeText' | 'Unmapped';

export interface AwardAllocationRowProps extends Omit<React.ComponentProps<'div'>, 'children' | 'title'> {
  /** Item name; free-text items are quoted automatically (`„folia do palet…”`). */
  title: string;
  /** Catalog: SKU (`FS-23-500`). Ignored for free-text items. */
  sku?: string;
  /** `true` for a free-text RFQ item (requires mapping to a catalog product). */
  freeText?: boolean;
  supplierName: React.ReactNode;
  /** Awarded quantity (controlled). */
  quantity: number;
  onQuantityChange?: (quantity: number) => void;
  /** Requested quantity (caption; also the input max unless `maxQuantity` is set). */
  requestedQuantity: number;
  /** Input max (e.g. what the seller's bid offers); defaults to `requestedQuantity`. */
  maxQuantity?: number;
  /** Plain-text supplier name for the quantity label when a line is split between suppliers. */
  supplierLabel?: string;
  /** Inline I11 error of this allocation (above the offered quantity, below the offer MOQ), shown under the row. */
  error?: React.ReactNode;
  /** Removes this supplier's allocation (split award); `removeLabel` is the button's accessible name. */
  onRemove?: () => void;
  removeLabel?: string;
  unit?: string;
  /** Line value, net decimal string. */
  value: string;
  /** Free-text items: catalog products to map to ([A:SCR-120.01]). */
  productOptions?: ComboboxOption[];
  mappedProductId?: string;
  onMapProduct?: (productId: string | undefined) => void;
  onProductSearch?: (query: string) => void;
  productsLoading?: boolean;
  disabled?: boolean;
}

export function awardAllocationType(freeText: boolean | undefined, mappedProductId: string | undefined): AwardAllocationType {
  if (!freeText) return 'Catalog';
  return mappedProductId ? 'FreeText' : 'Unmapped';
}

/** Winner allocation for an RFQ item (SCR-120): item, catalog mapping, supplier, quantity, value. */
export function AwardAllocationRow({
  title,
  sku,
  freeText = false,
  supplierName,
  quantity,
  onQuantityChange,
  requestedQuantity,
  maxQuantity,
  supplierLabel,
  error,
  onRemove,
  removeLabel,
  unit = 'szt.',
  value,
  productOptions = [],
  mappedProductId,
  onMapProduct,
  onProductSearch,
  productsLoading,
  disabled,
  className,
  ...props
}: AwardAllocationRowProps) {
  const { t } = useTranslation();
  const type = awardAllocationType(freeText, mappedProductId);
  const errorId = React.useId();
  const unmapped = type === 'Unmapped';
  const qtyErrorId = React.useId();
  const qtyLabel = supplierLabel ? t('domain.award.quantityForSupplier', { item: title, supplier: supplierLabel }) : t('domain.award.quantityFor', { item: title });

  return (
    <div
      data-slot='award-allocation-row'
      data-type={type}
      className={cn('flex flex-col gap-2 rounded-md border px-4 py-3', unmapped || error ? 'border-status-danger-border bg-status-danger-bg' : 'border-border bg-card')}
      {...props}
    >
      <div className={cn('flex flex-wrap items-center gap-3 lg:flex-nowrap', className)}>
        <div className='flex min-w-0 flex-1 basis-56 flex-col gap-0.5'>
          <span className='type-body-strong text-foreground truncate' title={freeText ? `„${title}”` : title}>
            {freeText ? `„${title}”` : title}
          </span>
          <span className='type-caption text-muted-foreground truncate'>
            {freeText
              ? t('domain.award.freeTextCaption', { qty: formatQuantity(requestedQuantity, unit) })
              : t('domain.award.catalogCaption', { sku: sku ?? '—', qty: formatQuantity(requestedQuantity, unit) })}
          </span>
        </div>
        {freeText ? (
          <Combobox
            className='w-full sm:w-[260px]'
            options={productOptions}
            value={mappedProductId}
            onChange={id => onMapProduct?.(id)}
            onSearch={onProductSearch}
            loading={productsLoading}
            disabled={disabled}
            placeholder={t('domain.award.pickProduct')}
            aria-label={t('domain.award.mapLabel', { item: title })}
            aria-invalid={unmapped || undefined}
            aria-describedby={unmapped ? errorId : undefined}
          />
        ) : null}
        <span className='shrink-0 type-body text-foreground whitespace-nowrap'>{supplierName}</span>
        <Input
          type='number'
          inputMode='numeric'
          min={0}
          max={maxQuantity ?? requestedQuantity}
          value={quantity}
          onChange={e => onQuantityChange?.(Number(e.target.value))}
          readOnly={!onQuantityChange}
          disabled={disabled}
          suffix={unit}
          containerClassName='w-[110px] shrink-0'
          aria-label={qtyLabel}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? qtyErrorId : undefined}
        />
        <Money amount={value} showBasis={false} layout='inline' className='min-w-[96px] shrink-0 justify-end' />
        {onRemove ? (
          <Button variant='ghost' size='icon-sm' className='shrink-0' onClick={onRemove} disabled={disabled} aria-label={removeLabel ?? t('domain.award.remove', { item: title })}>
            <X aria-hidden />
          </Button>
        ) : null}
        {unmapped ? (
          <p id={errorId} className='flex items-center gap-1 type-caption-strong text-destructive whitespace-nowrap'>
            <CircleAlert aria-hidden='true' className='size-3.5 shrink-0' />
            {t('domain.award.unmapped')}
          </p>
        ) : null}
      </div>
      {error ? (
        <p id={qtyErrorId} role='alert' className='flex items-center gap-1 type-caption-strong text-destructive'>
          <CircleAlert aria-hidden='true' className='size-3.5 shrink-0' />
          {error}
        </p>
      ) : null}
    </div>
  );
}

AwardAllocationRow.displayName = 'AwardAllocationRow';
