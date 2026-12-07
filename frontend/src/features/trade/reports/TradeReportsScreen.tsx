import { Download } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  reportRangeProblem,
  usePurchaseReportQuery,
  useReportCsvDownload,
  useSalesReportQuery,
  type PurchaseReportRow,
  type ReportGroupBy,
  type ReportKind,
  type ReportParams,
  type SalesReportRow,
} from '@/api/trade';
import type { ProductView } from '@/api/warehouse/products';
import { DataPagination } from '@/components/data/DataPagination';
import { SegmentedFilter } from '@/components/data/SegmentedFilter';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Skeleton } from '@/components/ui/skeleton';
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatNumber, fromIsoDay, toIsoDay } from '@/lib/format';

import { ProductPicker } from '../../warehouse/products/ProductPicker';
import { CounterpartyPicker } from '../counterparties/CounterpartyPicker';
import { orderMoney } from '../orders/order-ui';
import { WrapCell } from '../trade-cells';
import { useTradeError } from '../trade-errors';
import { formatNetPrice } from '../TradeAccess';

const PAGE_SIZE = 50;
type Preset = 'thisMonth' | 'lastMonth' | 'last3' | 'thisYear' | 'custom';
const PRESETS: Preset[] = ['thisMonth', 'lastMonth', 'last3', 'thisYear', 'custom'];

const pad = (n: number) => String(n).padStart(2, '0');
const iso = (y: number, m: number, d: number) => `${y}-${pad(m)}-${pad(d)}`;
const lastDay = (y: number, m: number) => new Date(y, m, 0).getDate();

/** The period of a preset, relative to `now` (calendar months; `last3` = the three months before this one, plus this one). */
export function presetRange(preset: Exclude<Preset, 'custom'>, now = new Date()): { from: string; to: string } {
  const y = now.getFullYear();
  const m = now.getMonth() + 1;
  if (preset === 'thisMonth') return { from: iso(y, m, 1), to: iso(y, m, now.getDate()) };
  if (preset === 'lastMonth') {
    const py = m === 1 ? y - 1 : y;
    const pm = m === 1 ? 12 : m - 1;
    return { from: iso(py, pm, 1), to: iso(py, pm, lastDay(py, pm)) };
  }
  if (preset === 'last3') {
    const start = new Date(y, m - 4, 1);
    return { from: iso(start.getFullYear(), start.getMonth() + 1, 1), to: iso(y, m, now.getDate()) };
  }
  return { from: iso(y, 1, 1), to: iso(y, m, now.getDate()) };
}

function useMonthLabel() {
  const { i18n } = useTranslation();
  return (label: string) => {
    if (!/^\d{4}-\d{2}$/.test(label)) return label;
    return new Intl.DateTimeFormat(i18n.language, { month: 'long', year: 'numeric' }).format(
      new Date(Number(label.slice(0, 4)), Number(label.slice(5, 7)) - 1, 1)
    );
  };
}

/** SCR-T10 Raporty sprzedaży i zakupów: period, grouping, filters, totals and the CSV of the filtered set. */
export function TradeReportsScreen() {
  const { t } = useTranslation();
  const toError = useTradeError();
  const monthLabel = useMonthLabel();
  const csv = useReportCsvDownload();
  const [kind, setKind] = React.useState<ReportKind>('sales');
  const [groupBy, setGroupBy] = React.useState<ReportGroupBy>('counterparty');
  const [preset, setPreset] = React.useState<Preset>('thisMonth');
  const [range, setRange] = React.useState(() => presetRange('thisMonth'));
  const [counterpartyId, setCounterpartyId] = React.useState('');
  const [productId, setProductId] = React.useState<ProductView | null>(null);
  const [page, setPage] = React.useState(1);

  const problem = reportRangeProblem(range.from, range.to);
  const params: ReportParams = {
    from: range.from,
    to: range.to,
    groupBy,
    counterpartyId: counterpartyId || undefined,
    productId: productId?.id,
    page: page - 1,
    size: PAGE_SIZE,
  };
  const ready = !problem && Boolean(range.from) && Boolean(range.to);
  const sales = useSalesReportQuery(params, ready && kind === 'sales');
  const purchases = usePurchaseReportQuery(params, ready && kind === 'purchases');
  const active = kind === 'sales' ? sales : purchases;
  const data = ready ? active.data : undefined;
  const reset = () => setPage(1);

  const salesData = kind === 'sales' ? sales.data : undefined;
  const hasCost =
    kind === 'sales' &&
    Boolean(salesData) &&
    ('cogsNet' in salesData!.totals || salesData!.content.some(r => 'cogsNet' in r));

  const download = () =>
    csv.mutate(
      { kind, params },
      { onError: error => toast.error(toError(error).title, { description: toError(error).description }) }
    );

  const num = 'text-right tabular-nums';
  const pct = (value: number | null | undefined) => (value == null ? null : `${formatNumber(value)} %`);

  return (
    <div className='flex min-w-0 flex-col gap-5'>
      <PageHeader
        title={t('trade.reports.title')}
        subtitle={t('trade.reports.subtitle')}
        actions={
          <Button type='button' variant='outline' loading={csv.isPending} disabled={!ready} onClick={download}>
            <Download aria-hidden />
            {t('trade.reports.csv')}
          </Button>
        }
      />
      <Section>
        <div className='flex flex-col gap-4'>
          <div className='flex flex-wrap items-end gap-4'>
            <SegmentedFilter<ReportKind>
              label={t('trade.reports.kind')}
              value={kind}
              onValueChange={next => {
                setKind(next);
                reset();
              }}
              options={[
                { value: 'sales', label: t('trade.reports.sales') },
                { value: 'purchases', label: t('trade.reports.purchases') },
              ]}
            />
            <SegmentedFilter<ReportGroupBy>
              label={t('trade.reports.groupBy')}
              value={groupBy}
              onValueChange={next => {
                setGroupBy(next);
                reset();
              }}
              options={[
                { value: 'counterparty', label: t('trade.reports.group.counterparty') },
                { value: 'product', label: t('trade.reports.group.product') },
                { value: 'month', label: t('trade.reports.group.month') },
              ]}
            />
          </div>
          <div className='grid gap-4 sm:grid-cols-2 lg:grid-cols-4'>
            <Field label={t('trade.reports.period')}>
              <Select
                value={preset}
                onValueChange={next => {
                  const p = next as Preset;
                  setPreset(p);
                  if (p !== 'custom') setRange(presetRange(p));
                  reset();
                }}
              >
                <SelectTrigger className='w-full min-w-0' aria-label={t('trade.reports.period')}>
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  {PRESETS.map(p => (
                    <SelectItem key={p} value={p}>
                      {t(`trade.reports.presets.${p}`)}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </Field>
            <Field label={t('trade.reports.from')}>
              <DatePicker
                mode='single'
                value={range.from ? fromIsoDay(range.from) : undefined}
                onChange={date => {
                  setPreset('custom');
                  setRange(r => ({ ...r, from: date ? toIsoDay(date) : '' }));
                  reset();
                }}
                aria-label={t('trade.reports.from')}
              />
            </Field>
            <Field label={t('trade.reports.to')}>
              <DatePicker
                mode='single'
                value={range.to ? fromIsoDay(range.to) : undefined}
                onChange={date => {
                  setPreset('custom');
                  setRange(r => ({ ...r, to: date ? toIsoDay(date) : '' }));
                  reset();
                }}
                aria-label={t('trade.reports.to')}
              />
            </Field>
            <div className='hidden lg:block' />
            <Field label={kind === 'sales' ? t('trade.reports.customer') : t('trade.reports.supplier')}>
              <CounterpartyPicker
                value={counterpartyId || null}
                kind={kind === 'sales' ? 'CUSTOMER' : 'SUPPLIER'}
                placeholder={t('trade.reports.all')}
                aria-label={kind === 'sales' ? t('trade.reports.customer') : t('trade.reports.supplier')}
                onChange={c => {
                  setCounterpartyId(c?.id ?? '');
                  reset();
                }}
              />
            </Field>
            <Field label={t('trade.reports.product')}>
              <ProductPicker
                value={productId}
                clearable
                placeholder={t('trade.reports.all')}
                aria-label={t('trade.reports.product')}
                onChange={product => {
                  setProductId(product);
                  reset();
                }}
              />
            </Field>
          </div>
          {problem ? (
            <Notice tone='warning' layout='inline' title={t(`trade.reports.range.${problem}`)} role='alert' />
          ) : null}
        </div>
      </Section>

      {active.isError && ready ? (
        <Notice tone='danger' layout='banner' title={toError(active.error).title} role='alert'>
          {toError(active.error).description}
        </Notice>
      ) : null}

      <Section flush title={t(`trade.reports.tableTitle.${kind}`)}>
        {ready && active.isLoading ? (
          <div className='p-4'>
            <Skeleton className='h-24 w-full' />
          </div>
        ) : !data ? (
          active.isError ? (
            <EmptyState
              size='inline'
              title={t('trade.reports.failed')}
              actions={
                <Button type='button' variant='outline' onClick={() => void active.refetch()}>
                  {t('trade.reports.retry')}
                </Button>
              }
            />
          ) : (
            <EmptyState size='inline' title={t('trade.reports.pickPeriod')} />
          )
        ) : data.content.length === 0 ? (
          <EmptyState size='inline' title={t('trade.reports.empty')} />
        ) : (
          <Table aria-label={t(`trade.reports.tableTitle.${kind}`)} className='table-fixed'>
            <TableHeader>
              <TableRow>
                <TableHead>{t(`trade.reports.group.${groupBy}`)}</TableHead>
                <TableHead className='w-28 text-right'>{t('trade.reports.columns.quantity')}</TableHead>
                {kind === 'sales' ? (
                  <>
                    <TableHead className='w-36 text-right'>{t('trade.reports.columns.revenueNet')}</TableHead>
                    {hasCost ? (
                      <>
                        <TableHead className='w-36 text-right'>{t('trade.reports.columns.cogsNet')}</TableHead>
                        <TableHead className='w-36 text-right'>{t('trade.reports.columns.marginNet')}</TableHead>
                        <TableHead className='w-24 text-right'>{t('trade.reports.columns.marginPct')}</TableHead>
                      </>
                    ) : null}
                  </>
                ) : (
                  <>
                    <TableHead className='w-36 text-right'>{t('trade.reports.columns.amountNet')}</TableHead>
                    <TableHead className='w-36 text-right'>{t('trade.reports.columns.avgNetPrice')}</TableHead>
                  </>
                )}
              </TableRow>
            </TableHeader>
            <TableBody>
              {kind === 'sales'
                ? (data.content as SalesReportRow[]).map(row => (
                    <TableRow key={row.key}>
                      <TableCell>
                        <WrapCell>{groupBy === 'month' ? monthLabel(row.label) : row.label}</WrapCell>
                      </TableCell>
                      <TableCell className={num}>{formatNumber(row.quantity)}</TableCell>
                      <TableCell className={num}>{orderMoney(row.revenueNet)}</TableCell>
                      {hasCost ? (
                        <>
                          <TableCell className={num}>{orderMoney(row.cogsNet)}</TableCell>
                          <TableCell className={num}>{orderMoney(row.marginNet)}</TableCell>
                          <TableCell className={num}>{pct(row.marginPct)}</TableCell>
                        </>
                      ) : null}
                    </TableRow>
                  ))
                : (data.content as PurchaseReportRow[]).map(row => (
                    <TableRow key={row.key}>
                      <TableCell>
                        <WrapCell>{groupBy === 'month' ? monthLabel(row.label) : row.label}</WrapCell>
                      </TableCell>
                      <TableCell className={num}>{formatNumber(row.quantity)}</TableCell>
                      <TableCell className={num}>{orderMoney(row.amountNet)}</TableCell>
                      <TableCell className={num}>{formatNetPrice(row.avgNetPrice)}</TableCell>
                    </TableRow>
                  ))}
            </TableBody>
            <TableFooter>
              <TableRow>
                <TableCell className='type-body-strong'>{t('trade.reports.totals')}</TableCell>
                <TableCell className={`${num} type-body-strong`}>{formatNumber(data.totals.quantity)}</TableCell>
                {kind === 'sales' ? (
                  <>
                    <TableCell className={`${num} type-body-strong`}>
                      {orderMoney((data.totals as { revenueNet: number }).revenueNet)}
                    </TableCell>
                    {hasCost ? (
                      <>
                        <TableCell className={`${num} type-body-strong`}>
                          {orderMoney((data.totals as { cogsNet?: number | null }).cogsNet)}
                        </TableCell>
                        <TableCell className={`${num} type-body-strong`}>
                          {orderMoney((data.totals as { marginNet?: number | null }).marginNet)}
                        </TableCell>
                        <TableCell className={`${num} type-body-strong`}>
                          {pct((data.totals as { marginPct?: number | null }).marginPct)}
                        </TableCell>
                      </>
                    ) : null}
                  </>
                ) : (
                  <>
                    <TableCell className={`${num} type-body-strong`}>
                      {orderMoney((data.totals as { amountNet: number }).amountNet)}
                    </TableCell>
                    <TableCell className={`${num} type-body-strong`}>
                      {formatNetPrice((data.totals as { avgNetPrice: number | null }).avgNetPrice)}
                    </TableCell>
                  </>
                )}
              </TableRow>
            </TableFooter>
          </Table>
        )}
      </Section>
      {data && data.totalElements > PAGE_SIZE ? (
        <DataPagination page={page} pageSize={PAGE_SIZE} total={data.totalElements} onPageChange={setPage} type='simple' />
      ) : null}
    </div>
  );
}
