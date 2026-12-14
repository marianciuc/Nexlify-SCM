import { Trash2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatNumber } from '@/lib/format';

import { ProductPicker } from '../../warehouse/products/ProductPicker';
import { BaseQuantity, UnitCell } from '../orders/line-units';
import { orderMoney, PriceSourceBadge } from '../orders/order-ui';
import { PriceInput } from '../price-text';
import { WrapCell } from '../trade-cells';
import { formatNetPrice, PRICE_CURRENCY } from '../TradeAccess';

import {
  isShort,
  lineErrors,
  lineMargin,
  lineValue,
  priceOf,
  newLine,
  type SalesLineDraft,
} from './order-model';

export interface SalesOrderLinesTableProps {
  lines: SalesLineDraft[];
  /** Absent = a read-only order. */
  onChange?: (lines: SalesLineDraft[]) => void;
  /** Price, discount, value columns (a role with `trade.price.view`). */
  showPrices: boolean;
  /** Availability columns (not on an issued / closed / cancelled order). */
  showAvailability: boolean;
  /** Fixed discount of the counterparty (%), for the hint under a price that already includes it. */
  counterpartyDiscount?: number | null;
  /** Show the errors of the fields (after a save attempt). */
  showErrors?: boolean;
  /** A line price is being resolved. */
  pricing?: boolean;
  /** The last price resolution failed: lines without a price offer a retry. */
  pricingFailed?: boolean;
  onRetryPricing?: () => void;
}

export { UnitCell };

/**
 * Order lines: editable (draft) or read-only. Prices, discount, value and margin only with `showPrices` / cost
 * fields; availability is information only (no stock is reserved).
 */
export function SalesOrderLinesTable({
  lines,
  onChange,
  showPrices,
  showAvailability,
  counterpartyDiscount,
  showErrors,
  pricing,
  pricingFailed,
  onRetryPricing,
}: SalesOrderLinesTableProps) {
  const { t } = useTranslation();
  const editable = Boolean(onChange);
  const hasCost = showPrices && lines.some(l => l.hasCost);
  const patch = (key: string, change: Partial<SalesLineDraft>) =>
    onChange?.(lines.map(l => (l.key === key ? { ...l, ...change } : l)));
  const num = 'text-right tabular-nums';

  return (
    <div className='flex min-w-0 flex-col gap-3'>
      {editable ? (
        <div className='max-w-md'>
          <ProductPicker
            value={null}
            aria-label={t('trade.sales.lines.addProduct')}
            placeholder={t('trade.sales.lines.addProduct')}
            onChange={product => {
              if (product) onChange?.([...lines, newLine(product)]);
            }}
          />
        </div>
      ) : null}
      {lines.length === 0 ? (
        <p className='type-body text-muted-foreground'>{t('trade.sales.lines.empty')}</p>
      ) : (
        <Table aria-label={t('trade.sales.lines.tableLabel')} className='min-w-[48rem]'>
          <TableHeader>
            <TableRow>
              <TableHead className='w-8'>{t('trade.sales.lines.no')}</TableHead>
              <TableHead className='min-w-40'>{t('trade.sales.lines.product')}</TableHead>
              <TableHead className='w-20 text-right'>{t('trade.sales.lines.quantity')}</TableHead>
              {!editable ? <TableHead className='w-20 text-right'>{t('trade.sales.lines.issued')}</TableHead> : null}
              {showPrices ? (
                <>
                  <TableHead className='w-32 text-right'>{t('trade.sales.lines.price')}</TableHead>
                  <TableHead className='w-[4.5rem] text-right'>{t('trade.sales.lines.discount')}</TableHead>
                  <TableHead className='w-28 text-right'>{t('trade.sales.lines.net')}</TableHead>
                </>
              ) : null}
              {showAvailability ? <TableHead className='w-32 text-right'>{t('trade.sales.lines.availability')}</TableHead> : null}
              {hasCost ? <TableHead className='w-20 text-right'>{t('trade.sales.lines.margin')}</TableHead> : null}
              {editable ? (
                <TableHead className='w-10'>
                  <span className='sr-only'>{t('trade.sales.lines.remove')}</span>
                </TableHead>
              ) : null}
            </TableRow>
          </TableHeader>
          <TableBody>
            {lines.map((line, index) => {
              const errors = showErrors ? lineErrors(line) : {};
              const value = lineValue(line);
              const margin = hasCost ? lineMargin(line) : null;
              const priceKnown = line.price !== '';
              const includesDiscount =
                !line.manual &&
                (counterpartyDiscount ?? 0) > 0 &&
                (line.source === 'PRICE_LIST' || line.source === 'BASE');
              return (
                <TableRow key={line.key} className='align-top'>
                  <TableCell className='type-caption text-muted-foreground tabular-nums'>{index + 1}</TableCell>
                  <TableCell className='min-w-40'>
                    <WrapCell secondary={line.sku}>{line.name}</WrapCell>
                  </TableCell>
                  <TableCell>
                    <div className='flex flex-col items-end gap-1'>
                      {editable ? (
                        <Input
                          value={line.quantity}
                          onChange={e => patch(line.key, { quantity: e.target.value })}
                          inputMode='numeric'
                          aria-label={t('trade.sales.lines.quantityOf', { name: line.name })}
                          aria-invalid={Boolean(errors.quantity)}
                          className={num}
                        />
                      ) : (
                        <span className={num}>{formatNumber(Number(line.quantity))}</span>
                      )}
                      <UnitCell
                        line={line}
                        editable={editable}
                        onUnit={(unit, unitLabel, factor) =>
                          patch(
                            line.key,
                            // a hand-typed price was per the old unit: hand the line back to the server and say so
                            line.manual
                              ? { unit, unitLabel, factor, price: '', manual: false, source: null, priceCleared: true }
                              : { unit, unitLabel, factor }
                          )
                        }
                      />
                    </div>
                  </TableCell>
                  {!editable ? (
                    <TableCell className='text-right'>
                      <BaseQuantity line={line} value={line.issuedBase} className={num} />
                    </TableCell>
                  ) : null}
                  {showPrices ? (
                    <>
                      <TableCell>
                        <div className='flex flex-col items-end gap-1'>
                          {editable ? (
                            <PriceInput
                              value={line.price}
                              onValueChange={price =>
                                // typing a price makes it MANUAL; clearing the field hands the line back to the server
                                patch(
                                  line.key,
                                  price.trim()
                                    ? { price, manual: true, priceCleared: false }
                                    : { price: '', manual: false, source: null }
                                )
                              }
                              inputMode='decimal'
                              suffix={PRICE_CURRENCY}
                              aria-label={t('trade.sales.lines.priceOf', { name: line.name })}
                              aria-invalid={Boolean(errors.price)}
                              className={num}
                            />
                          ) : (
                            <span className={`${num} whitespace-nowrap`}>{formatNetPrice(priceOf(line))}</span>
                          )}
                          {priceKnown ? (
                            <PriceSourceBadge source={line.manual ? 'MANUAL' : line.source} />
                          ) : (
                            <span className='type-caption text-muted-foreground'>
                              {pricing && editable ? t('trade.sales.lines.pricing') : t('trade.sales.lines.noPrice')}
                            </span>
                          )}
                          {pricingFailed && editable && !line.manual ? (
                            <span role='status' className='type-caption flex flex-col items-end gap-1 text-right text-destructive'>
                              {t('trade.sales.lines.pricingFailed')}
                              <Button type='button' variant='outline' size='sm' onClick={onRetryPricing}>
                                {t('trade.sales.lines.pricingRetry')}
                              </Button>
                            </span>
                          ) : null}
                          {includesDiscount ? (
                            <span className='type-caption text-right text-muted-foreground'>
                              {t('trade.sales.lines.discountIncluded', { pct: formatNumber(counterpartyDiscount ?? 0) })}
                            </span>
                          ) : null}
                          {line.priceCleared && !line.manual ? (
                            <span className='type-caption text-right text-muted-foreground'>{t('trade.orders.priceClearedByUnit')}</span>
                          ) : null}
                        </div>
                      </TableCell>
                      <TableCell>
                        {editable ? (
                          <Input
                            value={line.discount}
                            onChange={e => patch(line.key, { discount: e.target.value })}
                            inputMode='decimal'
                            suffix='%'
                            aria-label={t('trade.sales.lines.discountOf', { name: line.name })}
                            aria-invalid={Boolean(errors.discount)}
                            className={num}
                          />
                        ) : (
                          <span className={`${num} block whitespace-nowrap`}>{line.discount ? `${line.discount} %` : null}</span>
                        )}
                      </TableCell>
                      <TableCell className={`${num} whitespace-nowrap`}>
                        {value ? (
                          <div className='flex flex-col items-end gap-0.5'>
                            <span>{orderMoney(value.net)}</span>
                            {value.estimate ? (
                              <span className='type-caption text-muted-foreground'>{t('trade.orders.estimate')}</span>
                            ) : null}
                          </div>
                        ) : null}
                      </TableCell>
                    </>
                  ) : null}
                  {showAvailability ? (
                    <TableCell>
                      {line.availableNow !== null ? (
                        <div className='flex flex-col items-end gap-1'>
                          <span className={`${num} type-caption`}>
                            {t('trade.sales.lines.availableNow', { value: formatNumber(line.availableNow) })}
                          </span>
                          <span className={`${num} type-caption text-muted-foreground`}>
                            {t('trade.sales.lines.availableAfter', { value: formatNumber(line.availableAfterOthers ?? 0) })}
                          </span>
                          {isShort(line) ? <StatusChip tone='warning' label={t('trade.sales.lines.shortage')} /> : null}
                        </div>
                      ) : null}
                    </TableCell>
                  ) : null}
                  {hasCost ? (
                    <TableCell>
                      {margin ? (
                        <div className='flex flex-col items-end gap-1'>
                          {margin.pct !== null ? <span className={num}>{`${formatNumber(margin.pct)} %`}</span> : null}
                          {margin.belowCost ? <StatusChip tone='danger' label={t('trade.sales.lines.belowCost')} /> : null}
                        </div>
                      ) : null}
                    </TableCell>
                  ) : null}
                  {editable ? (
                    <TableCell>
                      <Button
                        type='button'
                        variant='ghost'
                        size='icon'
                        aria-label={t('trade.sales.lines.removeLine', { name: line.name })}
                        onClick={() => onChange?.(lines.filter(l => l.key !== line.key))}
                      >
                        <Trash2 aria-hidden />
                      </Button>
                    </TableCell>
                  ) : null}
                </TableRow>
              );
            })}
          </TableBody>
        </Table>
      )}
      {showAvailability && lines.length > 0 ? (
        <p className='type-caption text-muted-foreground'>{t('trade.sales.lines.availabilityHint')}</p>
      ) : null}
    </div>
  );
}
