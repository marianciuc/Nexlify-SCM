import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useProductPurchasePrices } from '@/api/analytics/forecast';
import { ErrorState } from '@/components/feedback/ErrorState';
import { LoadingState } from '@/components/feedback/LoadingState';
import { Button } from '@/components/ui/button';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatDate, formatNumber } from '@/lib/format';

import { analysisErrorCopy } from '../analysis-errors';
import { money, qty, signedPct, unitPrice } from '../analysis-format';

import { Block, Caption } from './Block';
import { PriceLine } from './charts';

const RECEIPT_LIMIT = 12;
const four = (n: number) => formatNumber(n, { minimumFractionDigits: 4, maximumFractionDigits: 4 });

/** "Ceny zakupu" on the product card: unit price per PZ of a supplier order, suppliers compared. Every plan. */
export function PurchasePricesBlock({ productId }: { productId: string }) {
  const { t } = useTranslation();
  const query = useProductPurchasePrices(productId);
  const [all, setAll] = React.useState(false);
  const data = query.data;
  const copy = query.isError ? analysisErrorCopy(t, query.error) : null;
  const receipts = [...(data?.receipts ?? [])].sort((a, b) => a.postedAt.localeCompare(b.postedAt));
  const totalQty = receipts.reduce((s, r) => s + r.quantity, 0);
  const totalAmount = receipts.reduce((s, r) => s + Number(r.amountNet), 0);
  const last = receipts[receipts.length - 1];
  const previous = receipts[receipts.length - 2];
  const change = last && previous && Number(previous.unitPrice) > 0 ? Number(last.unitPrice) / Number(previous.unitPrice) - 1 : null;
  const weighted = totalQty > 0 ? totalAmount / totalQty : null;

  return (
    <Block id='prices' title={t('analysis.product.prices.title')} description={t('analysis.product.prices.description')}>
      {query.isLoading ? <LoadingState preset='chart' /> : null}
      {copy ? <ErrorState title={copy.title} description={copy.description} onRetry={() => void query.refetch()} /> : null}
      {data && receipts.length === 0 ? <Caption data-testid='prices-empty'>{t('analysis.product.prices.empty')}</Caption> : null}
      {data && receipts.length > 0 ? (
        <>
          <PriceLine points={receipts.map((r) => ({ date: r.postedAt, price: Number(r.unitPrice) }))} label={t('analysis.product.prices.chart')} valueFormatter={(v) => `${four(v)} zł`} />
          <div className='flex flex-col gap-0.5' data-testid='prices-formulas'>
            {weighted !== null ? <p className='type-body tabular-nums'>{t('analysis.product.prices.weighted', { amount: money(totalAmount.toFixed(2)), qty: qty(totalQty), avg: unitPrice(weighted.toFixed(4)) })}</p> : null}
            {change !== null && last && previous ? <p className='type-body tabular-nums'>{t('analysis.product.prices.change', { last: unitPrice(last.unitPrice), previous: unitPrice(previous.unitPrice), change: signedPct(change) })}</p> : null}
            <Caption>{t('analysis.product.prices.note')}</Caption>
          </div>
          <div className='overflow-x-auto'>
            <Table data-testid='receipts'>
              <TableHeader>
                <TableRow>
                  <TableHead>{t('analysis.product.prices.columns.date')}</TableHead>
                  <TableHead>{t('analysis.product.prices.columns.document')}</TableHead>
                  <TableHead>{t('analysis.product.prices.columns.supplier')}</TableHead>
                  <TableHead className='text-right'>{t('analysis.product.prices.columns.qty')}</TableHead>
                  <TableHead className='text-right'>{t('analysis.product.prices.columns.price')}</TableHead>
                  <TableHead className='text-right'>{t('analysis.product.prices.columns.amount')}</TableHead>
                  <TableHead className='text-right'>{t('analysis.product.prices.columns.lead')}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {[...receipts].reverse().slice(0, all ? undefined : RECEIPT_LIMIT).map((r) => (
                  <TableRow key={r.documentNumber}>
                    <TableCell className='tabular-nums'>{formatDate(r.postedAt)}</TableCell>
                    <TableCell>
                      <span className='type-mono'>{r.documentNumber}</span>
                      {r.purchaseOrderNumber ? <span className='type-mono block text-muted-foreground'>{r.purchaseOrderNumber}</span> : null}
                    </TableCell>
                    <TableCell>{r.supplierName ?? '—'}</TableCell>
                    <TableCell className='text-right tabular-nums'>{qty(r.quantity)}</TableCell>
                    <TableCell className='text-right tabular-nums'>{unitPrice(r.unitPrice)}</TableCell>
                    <TableCell className='text-right tabular-nums'>{money(r.amountNet)}</TableCell>
                    <TableCell className='text-right tabular-nums'>{r.leadTimeDays === null ? '—' : t('analysis.product.prices.days', { count: r.leadTimeDays, formatted: qty(r.leadTimeDays) })}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
          {receipts.length > RECEIPT_LIMIT ? (
            <Button variant='ghost' size='sm' className='self-start' onClick={() => setAll(!all)}>
              {all ? t('analysis.product.prices.showLess', { count: RECEIPT_LIMIT }) : t('analysis.product.prices.showAll', { count: receipts.length })}
            </Button>
          ) : null}
          {data.suppliers.length > 0 ? (
            <div className='overflow-x-auto'>
              <Table data-testid='suppliers'>
                <TableHeader>
                  <TableRow>
                    <TableHead>{t('analysis.product.prices.columns.supplier')}</TableHead>
                    <TableHead className='text-right'>{t('analysis.product.prices.columns.avg')}</TableHead>
                    <TableHead className='text-right'>{t('analysis.product.prices.columns.last')}</TableHead>
                    <TableHead className='text-right'>{t('analysis.product.prices.columns.receipts')}</TableHead>
                    <TableHead className='text-right'>{t('analysis.product.prices.columns.avgLead')}</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {data.suppliers.map((s) => (
                    <TableRow key={s.supplierId}>
                      <TableCell>
                        {s.name}
                        {s.supplierId === data.cheapestSupplierId ? <span className='type-caption ml-2 text-status-success-fg'>{t('analysis.product.prices.cheapest')}</span> : null}
                      </TableCell>
                      <TableCell className='text-right tabular-nums'>{unitPrice(s.avgPrice)}</TableCell>
                      <TableCell className='text-right tabular-nums'>{unitPrice(s.lastPrice)}</TableCell>
                      <TableCell className='text-right tabular-nums'>{qty(s.receipts)}</TableCell>
                      <TableCell className='text-right tabular-nums'>{s.avgLeadTimeDays === null ? '—' : t('analysis.product.prices.days', { count: s.avgLeadTimeDays, formatted: qty(s.avgLeadTimeDays) })}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </div>
          ) : null}
        </>
      ) : null}
    </Block>
  );
}
