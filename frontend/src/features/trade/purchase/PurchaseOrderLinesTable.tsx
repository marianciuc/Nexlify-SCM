import { Trash2 } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatNumber } from '@/lib/format';

import { ProductPicker } from '../../warehouse/products/ProductPicker';
import { orderMoney } from '../orders/order-ui';
import { UnitCell } from '../sales/SalesOrderLinesTable';
import { WrapCell } from '../trade-cells';
import { PRICE_CURRENCY } from '../TradeAccess';

import { lineAmounts, newPurchaseLine, priceOf, quantityOf, type PurchaseLineDraft } from './order-model';

export interface PurchaseOrderLinesTableProps {
  lines: PurchaseLineDraft[];
  /** Absent = a read-only order. */
  onChange?: (lines: PurchaseLineDraft[]) => void;
  showPrices: boolean;
  /** Received / over-received columns (an order that was sent). */
  showReceived: boolean;
  showErrors?: boolean;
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
        <Table aria-label={t('trade.purchase.lines.tableLabel')} className='table-fixed'>
          <TableHeader>
            <TableRow>
              <TableHead className='w-9'>{t('trade.purchase.lines.no')}</TableHead>
              <TableHead>{t('trade.purchase.lines.product')}</TableHead>
              <TableHead className='w-32 text-right'>{t('trade.purchase.lines.quantity')}</TableHead>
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
              const amounts = lineAmounts(line);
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
                        onUnit={(unit, unitLabel, factor) => patch(line.key, { unit, unitLabel, factor })}
                      />
                    </div>
                  </TableCell>
                  {showReceived ? (
                    <TableCell>
                      <div className='flex flex-col items-end gap-1'>
                        <span className={num}>{formatNumber(line.receivedBase)}</span>
                        {line.overReceivedBase > 0 ? (
                          <StatusChip
                            tone='warning'
                            label={t('trade.purchase.lines.overReceived', { value: formatNumber(line.overReceivedBase) })}
                          />
                        ) : null}
                      </div>
                    </TableCell>
                  ) : null}
                  {showPrices ? (
                    <>
                      <TableCell>
                        <div className='flex flex-col items-end gap-1'>
                          {editable ? (
                            <Input
                              value={line.price}
                              onChange={e => patch(line.key, { price: e.target.value })}
                              inputMode='decimal'
                              suffix={PRICE_CURRENCY}
                              placeholder={t('trade.purchase.lines.pricePlaceholder')}
                              aria-label={t('trade.purchase.lines.priceOf', { name: line.name })}
                              aria-invalid={Boolean(showErrors && priceOf(line) === null)}
                              className={num}
                            />
                          ) : (
                            <span className={num}>{line.price !== '' ? `${line.price} ${PRICE_CURRENCY}` : null}</span>
                          )}
                          {line.price === '' && !editable ? (
                            <span className='type-caption text-muted-foreground'>{t('trade.purchase.lines.noPrice')}</span>
                          ) : null}
                        </div>
                      </TableCell>
                      <TableCell className={num}>{amounts ? orderMoney(amounts.net) : null}</TableCell>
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
