import { Trash2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useProductUnitsQuery } from '@/api/warehouse/products';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatNumber } from '@/lib/format';

import { ProductPicker } from '../../warehouse/products/ProductPicker';
import { orderMoney, PriceSourceBadge } from '../orders/order-ui';
import { WrapCell } from '../trade-cells';
import { PRICE_CURRENCY } from '../TradeAccess';

import {
  isShort,
  lineAmounts,
  lineErrors,
  lineMargin,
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
}

/** The unit fields of an order line (sales and purchase lines alike). */
export interface UnitLine {
  productId: string;
  name: string;
  unit: string;
  unitLabel: string;
  baseUnit: string | null;
  baseUnitLabel: string;
}

/** The line unit: a select when the product has additional units, else its label. */
export function UnitCell({
  line,
  editable,
  onUnit,
}: {
  line: UnitLine;
  editable: boolean;
  onUnit: (unit: string, label: string, factor: number) => void;
}) {
  const { t } = useTranslation();
  const units = useProductUnitsQuery(editable ? line.productId : undefined);
  const extra = units.data ?? [];
  if (!editable || extra.length === 0) return <span className='type-caption text-muted-foreground'>{line.unitLabel}</span>;
  const all = [
    ...(line.baseUnit ? [{ code: line.baseUnit, label: line.baseUnitLabel, factor: 1 }] : []),
    ...extra.map(u => ({ code: u.unitCode, label: u.label, factor: u.factor })),
  ];
  return (
    <Select
      value={line.unit}
      onValueChange={code => {
        const u = all.find(x => x.code === code);
        if (u) onUnit(u.code, u.label, u.factor);
      }}
    >
      <SelectTrigger size='sm' className='w-full min-w-0' aria-label={t('trade.orders.unitOf', { name: line.name })}>
        <SelectValue />
      </SelectTrigger>
      <SelectContent>
        {all.map(u => (
          <SelectItem key={u.code} value={u.code}>
            {u.label}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  );
}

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
        <Table aria-label={t('trade.sales.lines.tableLabel')} className='table-fixed'>
          <TableHeader>
            <TableRow>
              <TableHead className='w-9'>{t('trade.sales.lines.no')}</TableHead>
              <TableHead>{t('trade.sales.lines.product')}</TableHead>
              <TableHead className='w-32 text-right'>{t('trade.sales.lines.quantity')}</TableHead>
              {!editable ? <TableHead className='w-20 text-right'>{t('trade.sales.lines.issued')}</TableHead> : null}
              {showPrices ? (
                <>
                  <TableHead className='w-36 text-right'>{t('trade.sales.lines.price')}</TableHead>
                  <TableHead className='w-20 text-right'>{t('trade.sales.lines.discount')}</TableHead>
                  <TableHead className='w-28 text-right'>{t('trade.sales.lines.net')}</TableHead>
                </>
              ) : null}
              {showAvailability ? (
                <TableHead className='w-40 text-right'>{t('trade.sales.lines.availability')}</TableHead>
              ) : null}
              {hasCost ? <TableHead className='w-24 text-right'>{t('trade.sales.lines.margin')}</TableHead> : null}
              {editable ? <TableHead className='w-10'>
                <span className='sr-only'>{t('trade.sales.lines.remove')}</span>
              </TableHead> : null}
            </TableRow>
          </TableHeader>
          <TableBody>
            {lines.map((line, index) => {
              const errors = showErrors ? lineErrors(line) : {};
              const amounts = lineAmounts(line);
              const margin = hasCost ? lineMargin(line) : null;
              const priceKnown = line.price !== '';
              const includesDiscount =
                !line.manual &&
                (counterpartyDiscount ?? 0) > 0 &&
                (line.source === 'PRICE_LIST' || line.source === 'BASE');
              return (
                <TableRow key={line.key} className='align-top'>
                  <TableCell className='type-caption text-muted-foreground tabular-nums'>{index + 1}</TableCell>
                  <TableCell>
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
                        onUnit={(unit, unitLabel, factor) => patch(line.key, { unit, unitLabel, factor })}
                      />
                    </div>
                  </TableCell>
                  {!editable ? (
                    <TableCell className={num}>{formatNumber(line.issuedBase)}</TableCell>
                  ) : null}
                  {showPrices ? (
                    <>
                      <TableCell>
                        <div className='flex flex-col items-end gap-1'>
                          {editable ? (
                            <Input
                              value={line.price}
                              onChange={e => {
                                const price = e.target.value;
                                // typing a price makes it MANUAL; clearing the field hands the line back to the server
                                patch(line.key, price.trim() ? { price, manual: true } : { price: '', manual: false, source: null });
                              }}
                              inputMode='decimal'
                              suffix={PRICE_CURRENCY}
                              aria-label={t('trade.sales.lines.priceOf', { name: line.name })}
                              aria-invalid={Boolean(errors.price)}
                              className={num}
                            />
                          ) : (
                            <span className={num}>
                              {line.price !== '' ? `${line.price} ${PRICE_CURRENCY}` : null}
                            </span>
                          )}
                          {priceKnown ? (
                            <PriceSourceBadge source={line.manual ? 'MANUAL' : line.source} />
                          ) : (
                            <span className='type-caption text-muted-foreground'>
                              {pricing && editable ? t('trade.sales.lines.pricing') : t('trade.sales.lines.noPrice')}
                            </span>
                          )}
                          {includesDiscount ? (
                            <span className='type-caption text-right text-muted-foreground'>
                              {t('trade.sales.lines.discountIncluded', { pct: formatNumber(counterpartyDiscount ?? 0) })}
                            </span>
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
                          <span className={`${num} block`}>{line.discount ? `${line.discount} %` : null}</span>
                        )}
                      </TableCell>
                      <TableCell className={num}>{amounts ? orderMoney(amounts.net) : null}</TableCell>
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
                          {isShort(line) ? (
                            <StatusChip tone='warning' label={t('trade.sales.lines.shortage')} />
                          ) : null}
                        </div>
                      ) : null}
                    </TableCell>
                  ) : null}
                  {hasCost ? (
                    <TableCell>
                      {margin ? (
                        <div className='flex flex-col items-end gap-1'>
                          {margin.pct !== null ? (
                            <span className={num}>{`${formatNumber(margin.pct)} %`}</span>
                          ) : null}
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
