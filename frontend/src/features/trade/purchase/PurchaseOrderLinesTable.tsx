import { Trash2 } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatNumber } from '@/lib/format';

import { ProductPicker } from '../../warehouse/products/ProductPicker';
import { BaseQuantity, UnitCell, useBaseUnit } from '../orders/line-units';
import { orderMoney } from '../orders/order-ui';
import { PriceInput } from '../price-text';
import { WrapCell } from '../trade-cells';
import { formatNetPrice, PRICE_CURRENCY } from '../TradeAccess';

import { lineValue, newPurchaseLine, priceOf, quantityOf, type PurchaseLineDraft } from './order-model';

export interface PurchaseOrderLinesTableProps {
  lines: PurchaseLineDraft[];
  /** Absent = a read-only order. */
  onChange?: (lines: PurchaseLineDraft[]) => void;
  showPrices: boolean;
  /** Received / over-received columns (an order that was sent). */
  showReceived: boolean;
  showErrors?: boolean;
}

/** Over-receipt warning; the quantity is in base units, so the unit label follows it. */
function OverReceivedChip({ line }: { line: PurchaseLineDraft }) {
  const { t } = useTranslation();
  const base = useBaseUnit(line);
  const value = `${formatNumber(line.overReceivedBase)}${base ? ` ${base.label}` : ''}`;
  return <StatusChip tone='warning' label={t('trade.purchase.lines.overReceived', { value })} />;
}

/** Purchase order lines: editable while DRAFT; received and over-received quantities once the order was sent. */
export function PurchaseOrderLinesTable({ lines, onChange, showPrices, showReceived, showErrors }: PurchaseOrderLinesTableProps) {
  const { t } = useTranslation();
  const editable = Boolean(onChange);
  const patch = (key: string, change: Partial<PurchaseLineDraft>) =>
    onChange?.(lines.map(l => (l.key === key ? { ...l, ...change } : l)));
  const num = 'text-right tabular-nums';

  return (
    <div className='flex min-w-0 flex-col gap-3'>
      {editable ? (
        <div className='max-w-md'>
          <ProductPicker
            value={null}
            aria-label={t('trade.purchase.lines.addProduct')}
            placeholder={t('trade.purchase.lines.addProduct')}
            onChange={product => {
              if (product) onChange?.([...lines, newPurchaseLine(product)]);
            }}
          />
        </div>
      ) : null}
      {lines.length === 0 ? (
        <p className='type-body text-muted-foreground'>{t('trade.purchase.lines.empty')}</p>
      ) : (
        <Table aria-label={t('trade.purchase.lines.tableLabel')} className='min-w-[44rem]'>
          <TableHeader>
            <TableRow>
              <TableHead className='w-8'>{t('trade.purchase.lines.no')}</TableHead>
              <TableHead className='min-w-40'>{t('trade.purchase.lines.product')}</TableHead>
              <TableHead className='w-24 text-right'>{t('trade.purchase.lines.quantity')}</TableHead>
              {showReceived ? <TableHead className='w-36 text-right'>{t('trade.purchase.lines.received')}</TableHead> : null}
              {showPrices ? (
                <>
                  <TableHead className='w-36 text-right'>{t('trade.purchase.lines.price')}</TableHead>
                  <TableHead className='w-28 text-right'>{t('trade.purchase.lines.net')}</TableHead>
                </>
              ) : null}
              {editable ? (
                <TableHead className='w-10'>
                  <span className='sr-only'>{t('trade.purchase.lines.remove')}</span>
                </TableHead>
              ) : null}
            </TableRow>
          </TableHeader>
          <TableBody>
            {lines.map((line, index) => {
              const value = lineValue(line);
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
                          aria-label={t('trade.purchase.lines.quantityOf', { name: line.name })}
                          aria-invalid={Boolean(showErrors && quantityOf(line) === null)}
                          className={num}
                        />
                      ) : (
                        <span className={num}>{formatNumber(Number(line.quantity))}</span>
                      )}
                      <UnitCell
                        line={line}
                        editable={editable}
                        onUnit={(unit, unitLabel, factor) =>
                          // the price was per the old unit: drop it (the server proposes one) and say so
                          patch(line.key, line.price ? { unit, unitLabel, factor, price: '', priceCleared: true } : { unit, unitLabel, factor })
                        }
                      />
                    </div>
                  </TableCell>
                  {showReceived ? (
                    <TableCell>
                      <div className='flex flex-col items-end gap-1'>
                        <BaseQuantity line={line} value={line.receivedBase} className={num} />
                        {line.overReceivedBase > 0 ? (
                          <OverReceivedChip line={line} />
                        ) : null}
                      </div>
                    </TableCell>
                  ) : null}
                  {showPrices ? (
                    <>
                      <TableCell>
                        <div className='flex flex-col items-end gap-1'>
                          {editable ? (
                            <PriceInput
                              value={line.price}
                              onValueChange={price => patch(line.key, { price, priceCleared: false })}
                              inputMode='decimal'
                              suffix={PRICE_CURRENCY}
                              placeholder={t('trade.purchase.lines.pricePlaceholder')}
                              aria-label={t('trade.purchase.lines.priceOf', { name: line.name })}
                              aria-invalid={Boolean(showErrors && priceOf(line) === null)}
                              className={num}
                            />
                          ) : (
                            <span className={`${num} whitespace-nowrap`}>{formatNetPrice(priceOf(line) ?? null)}</span>
                          )}
                          {line.price === '' && !editable ? (
                            <span className='type-caption text-muted-foreground'>{t('trade.purchase.lines.noPrice')}</span>
                          ) : null}
                          {line.priceCleared && line.price === '' ? (
                            <span className='type-caption text-right text-muted-foreground'>{t('trade.orders.priceClearedByUnit')}</span>
                          ) : null}
                        </div>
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
                  {editable ? (
                    <TableCell>
                      <Button
                        type='button'
                        variant='ghost'
                        size='icon'
                        aria-label={t('trade.purchase.lines.removeLine', { name: line.name })}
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
      {editable && showPrices && lines.length > 0 ? (
        <p className='type-caption text-muted-foreground'>{t('trade.purchase.lines.priceHint')}</p>
      ) : null}
    </div>
  );
}
