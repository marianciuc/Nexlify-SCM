import { Link } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Banknote, FileSearch } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCosts, usePurchasePrices } from '@/api/analytics/forecast';
import type { CostChannel, CostRow, PriceRow, SpendRow } from '@/api/analytics/forecast-types';
import { BarChartCard } from '@/components/charts/BarChartCard';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { FacetMenu } from '@/components/data/FacetMenu';
import { SegmentedFilter } from '@/components/data/SegmentedFilter';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { PageHeader } from '@/components/layout/PageHeader';
import { Input } from '@/components/ui/input';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { useCan } from '@/lib/access';
import { formatCompactAxis, formatDate, formatMonth, formatMonthShort } from '@/lib/format';
import { cn } from '@/lib/utils';

import { analysisErrorCopy } from '../analysis-errors';
import { money, pct, qty, signedPct, unitPrice } from '../analysis-format';
import { Undefined } from '../Undefined';

import { CHANNELS, PRICES_TABS, rangeProblem, type PricesSearch, type PricesTab } from './prices-search';

const Cap = ({ children, ...rest }: React.HTMLAttributes<HTMLSpanElement>) => (
  <span className='type-caption block whitespace-normal text-muted-foreground' {...rest}>
    {children}
  </span>
);

/** A price rise is bad news (red), a fall good news (green). */
const changeClass = (fraction: number | null) => (fraction === null || fraction === 0 ? '' : fraction > 0 ? 'text-status-danger-fg' : 'text-status-success-fg');

export interface PricesScreenProps {
  search: PricesSearch;
  onSearchChange: (next: PricesSearch) => void;
}

function PricesTable({ rows, empty }: { rows: PriceRow[]; empty: React.ReactNode }) {
  const { t } = useTranslation();
  const col = React.useMemo(() => createColumnHelper<PriceRow>(), []);
  const columns = React.useMemo<DataTableColumn<PriceRow>[]>(
    () => [
      col.accessor((r) => r.name, {
        id: 'product',
        header: t('analysis.prices.columns.product'),
        meta: { label: t('analysis.prices.columns.product'), width: '200px', mobile: 'title' },
        cell: ({ row }) => (
          <span className='flex min-w-0 flex-col items-start'>
            <Link to='/supplier/inventory/analysis/products/$productId' params={{ productId: row.original.productId }} className='line-clamp-2 text-primary hover:underline' title={row.original.name}>
              {row.original.name}
            </Link>
            <span className='type-mono text-muted-foreground'>{row.original.sku}</span>
          </span>
        ),
      }),
      col.accessor((r) => Number(r.lastPrice), {
        id: 'last',
        header: t('analysis.prices.columns.last'),
        meta: { type: 'number', label: t('analysis.prices.columns.last'), width: '150px' },
        cell: ({ row }) => (
          <span className='flex flex-col items-end text-right'>
            <span className='tabular-nums'>{unitPrice(row.original.lastPrice)}</span>
            <Cap>{row.original.lastSupplier?.name ?? '—'}</Cap>
          </span>
        ),
      }),
      col.accessor((r) => Number(r.avgPrice), {
        id: 'avg',
        header: t('analysis.prices.columns.avg'),
        meta: { type: 'number', label: t('analysis.prices.columns.avg'), width: '150px' },
        cell: ({ row }) => (
          <span className='flex flex-col items-end text-right'>
            <span className='tabular-nums'>{unitPrice(row.original.avgPrice)}</span>
            <Cap>{t('analysis.prices.prevAvg', { value: row.original.prevAvgPrice === null ? '—' : unitPrice(row.original.prevAvgPrice) })}</Cap>
          </span>
        ),
      }),
      col.accessor((r) => r.changePct ?? 0, {
        id: 'change',
        header: t('analysis.prices.columns.change'),
        meta: { type: 'number', label: t('analysis.prices.columns.change'), width: '110px' },
        cell: ({ row }) =>
          row.original.changePct === null ? (
            <Undefined reason='ONE_RECEIPT' />
          ) : (
            <span className='flex flex-col items-end text-right'>
              <span className={cn('tabular-nums font-medium', changeClass(row.original.changePct))} title={t('analysis.prices.changeFormula')}>
                {signedPct(row.original.changePct)}
              </span>
            </span>
          ),
      }),
      col.accessor((r) => Number(r.minPrice), {
        id: 'range',
        header: t('analysis.prices.columns.range'),
        meta: { type: 'number', label: t('analysis.prices.columns.range'), width: '160px' },
        cell: ({ row }) => (
          <span className='type-caption tabular-nums'>
            {unitPrice(row.original.minPrice)} – {unitPrice(row.original.maxPrice)}
          </span>
        ),
      }),
      col.accessor((r) => r.receipts, {
        id: 'receipts',
        header: t('analysis.prices.columns.receipts'),
        meta: { type: 'number', label: t('analysis.prices.columns.receipts'), width: '80px' },
        cell: ({ row }) => <span className='tabular-nums'>{qty(row.original.receipts)}</span>,
      }),
    ],
    [t, col],
  );
  return <DataTable<PriceRow> label={t('analysis.prices.tableLabel')} columns={columns} data={rows} getRowId={(r) => r.productId} empty={empty} />;
}

function PricesTabBody({ search, onSearchChange }: PricesScreenProps) {
  const { t } = useTranslation();
  const query = usePurchasePrices({ from: search.from, to: search.to, supplierId: search.supplierId });
  const data = query.data;
  // the supplier list is what the unfiltered answers have shown so far (a filtered answer holds only that supplier)
  const known = React.useRef(new Map<string, string>());
  for (const row of data?.items ?? []) if (row.lastSupplier) known.current.set(row.lastSupplier.id, row.lastSupplier.name);
  for (const row of data?.spendByMonth ?? []) known.current.set(row.supplierId, row.supplierName);
  const options = [...known.current].map(([value, label]) => ({ value, label })).sort((a, b) => a.label.localeCompare(b.label, 'pl'));
  const rises = (data?.topIncreases ?? []).filter((r) => (r.changePct ?? 0) > 0).slice(0, 5);
  const copy = query.isError ? analysisErrorCopy(t, query.error) : null;

  return (
    <div className='flex min-w-0 flex-col gap-4'>
      {copy ? <Notice tone='danger' title={copy.title} description={copy.description} /> : null}
      <div className='flex flex-wrap items-center gap-3'>
        <FacetMenu label={t('analysis.prices.supplier')} value={search.supplierId ?? ''} allLabel={t('analysis.prices.supplierAll')} options={options} onValueChange={(next) => onSearchChange({ ...search, supplierId: next || undefined })} />
      </div>
      {rises.length > 0 ? (
        <section className='flex flex-col gap-2 rounded-lg border border-border bg-card p-4' data-testid='top-increases' aria-labelledby='top-increases-title'>
          <h2 id='top-increases-title' className='type-heading-3'>
            {t('analysis.prices.topIncreases')}
          </h2>
          <ol className='flex flex-col divide-y divide-border'>
            {rises.map((r) => (
              <li key={r.productId} className='flex flex-wrap items-baseline justify-between gap-2 py-1.5'>
                <Link to='/supplier/inventory/analysis/products/$productId' params={{ productId: r.productId }} className='text-primary hover:underline'>
                  {r.name} <span className='type-mono text-muted-foreground'>{r.sku}</span>
                </Link>
                <span className='type-body tabular-nums'>
                  <span className={cn('font-medium', changeClass(r.changePct))}>{signedPct(r.changePct)}</span> · {unitPrice(r.lastPrice)}
                </span>
              </li>
            ))}
          </ol>
          <p className='type-caption text-muted-foreground'>{t('analysis.prices.changeFormulaNote')}</p>
        </section>
      ) : null}
      <PricesTable rows={data?.items ?? []} empty={<EmptyState size='inline' icon={FileSearch} title={t('analysis.prices.empty.title')} description={t('analysis.prices.empty.text')} />} />
      <p className='type-caption text-muted-foreground'>
        {t('analysis.prices.changeFormulaNote')} {t('analysis.prices.note')}
      </p>
    </div>
  );
}

/** Spend by month, stacked by supplier (the five largest, the rest as "Inni"), and the same as a table. */
function SpendTab({ search }: { search: PricesSearch }) {
  const { t } = useTranslation();
  const query = usePurchasePrices({ from: search.from, to: search.to, supplierId: search.supplierId });
  const rows: SpendRow[] = query.data?.spendByMonth ?? [];
  const copy = query.isError ? analysisErrorCopy(t, query.error) : null;
  const totals = new Map<string, { name: string; sum: number }>();
  for (const r of rows) totals.set(r.supplierId, { name: r.supplierName, sum: (totals.get(r.supplierId)?.sum ?? 0) + Number(r.amountNet) });
  const top = [...totals].sort((a, b) => b[1].sum - a[1].sum).slice(0, 5);
  const topIds = new Set(top.map(([id]) => id));
  const others = t('analysis.prices.spend.others');
  const months = [...new Set(rows.map((r) => r.month))].sort();
  const series = [...top.map(([id, v]) => ({ key: id, label: v.name })), ...(totals.size > top.length ? [{ key: '__others', label: others }] : [])].map((s, i) => ({ ...s, color: ((i % 5) + 1) as 1 | 2 | 3 | 4 | 5 }));
  const data = months.map((m) => {
    const row: Record<string, string | number> = { month: formatMonthShort(m) };
    for (const r of rows.filter((x) => x.month === m)) {
      const key = topIds.has(r.supplierId) ? r.supplierId : '__others';
      row[key] = Number(row[key] ?? 0) + Number(r.amountNet);
    }
    return row;
  });
  const grand = rows.reduce((s, r) => s + Number(r.amountNet), 0);
  return (
    <div className='flex min-w-0 flex-col gap-4'>
      {copy ? <Notice tone='danger' title={copy.title} description={copy.description} /> : null}
      {rows.length === 0 ? (
        <EmptyState size='inline' icon={Banknote} title={t('analysis.prices.spend.empty')} />
      ) : (
        <>
          <BarChartCard title={t('analysis.prices.spend.title')} description={t('analysis.prices.spend.description')} data={data} categoryKey='month' series={series} stacked valueFormatter={(v) => money(v.toFixed(2))} axisFormatter={(v) => formatCompactAxis(v)} />
          <div className='overflow-x-auto rounded-lg border border-border bg-card'>
            <table className='w-full text-left' data-testid='spend-table'>
              <thead>
                <tr className='type-label border-b border-border text-muted-foreground'>
                  <th className='px-3 py-2'>{t('analysis.prices.spend.month')}</th>
                  <th className='px-3 py-2'>{t('analysis.prices.spend.supplier')}</th>
                  <th className='px-3 py-2 text-right'>{t('analysis.prices.spend.amount')}</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((r) => (
                  <tr key={`${r.month}-${r.supplierId}`} className='border-b border-border last:border-0'>
                    <td className='px-3 py-2'>{formatMonth(r.month, { capitalize: true })}</td>
                    <td className='px-3 py-2'>{r.supplierName}</td>
                    <td className='px-3 py-2 text-right tabular-nums'>{money(r.amountNet)}</td>
                  </tr>
                ))}
              </tbody>
              <tfoot>
                <tr className='type-body-strong'>
                  <td className='px-3 py-2' colSpan={2}>
                    {t('analysis.prices.spend.total')}
                  </td>
                  <td className='px-3 py-2 text-right tabular-nums'>{money(grand.toFixed(2))}</td>
                </tr>
              </tfoot>
            </table>
          </div>
        </>
      )}
    </div>
  );
}

function CostsTab({ search, onSearchChange }: PricesScreenProps) {
  const { t } = useTranslation();
  const query = useCosts({ from: search.from, to: search.to });
  const channel: CostChannel = search.channel ?? 'ALL';
  const rows = (query.data?.items ?? []).filter((r) => r.channel === channel);
  const copy = query.isError ? analysisErrorCopy(t, query.error) : null;
  const col = React.useMemo(() => createColumnHelper<CostRow>(), []);
  const columns = React.useMemo<DataTableColumn<CostRow>[]>(
    () => [
      col.accessor((r) => r.name, {
        id: 'product',
        header: t('analysis.prices.columns.product'),
        meta: { label: t('analysis.prices.columns.product'), width: '210px', mobile: 'title' },
        cell: ({ row }) => (
          <span className='flex min-w-0 flex-col items-start'>
            <Link to='/supplier/inventory/analysis/products/$productId' params={{ productId: row.original.productId }} className='line-clamp-2 text-primary hover:underline' title={row.original.name}>
              {row.original.name}
            </Link>
            <span className='type-mono text-muted-foreground'>{row.original.sku}</span>
            {row.original.linesWithoutCost > 0 ? <span className='type-caption text-status-warning-fg'>{t('analysis.prices.costs.linesWithoutCost', { count: row.original.linesWithoutCost })}</span> : null}
          </span>
        ),
      }),
      col.accessor((r) => r.soldQty, { id: 'qty', header: t('analysis.prices.costs.sold'), meta: { type: 'number', label: t('analysis.prices.costs.sold'), width: '90px' }, cell: ({ row }) => <span className='tabular-nums'>{qty(row.original.soldQty)}</span> }),
      col.accessor((r) => Number(r.revenueNet), {
        id: 'revenue',
        header: t('analysis.prices.costs.revenue'),
        meta: { type: 'number', label: t('analysis.prices.costs.revenue'), width: '140px' },
        cell: ({ row }) => (
          <span className='flex flex-col items-end text-right'>
            <span className='tabular-nums'>{money(row.original.revenueNet)}</span>
            {row.original.costedRevenueNet !== row.original.revenueNet ? <Cap>{t('analysis.prices.costs.costedRevenue', { value: money(row.original.costedRevenueNet) })}</Cap> : null}
          </span>
        ),
      }),
      col.accessor((r) => Number(r.costNet), { id: 'cost', header: t('analysis.prices.costs.cost'), meta: { type: 'number', label: t('analysis.prices.costs.cost'), width: '120px' }, cell: ({ row }) => <span className='tabular-nums'>{money(row.original.costNet)}</span> }),
      col.accessor((r) => Number(r.marginNet), { id: 'margin', header: t('analysis.prices.costs.margin'), meta: { type: 'number', label: t('analysis.prices.costs.margin'), width: '120px' }, cell: ({ row }) => <span className='tabular-nums'>{money(row.original.marginNet)}</span> }),
      col.accessor((r) => r.marginPct ?? Number.NEGATIVE_INFINITY, {
        id: 'marginPct',
        header: t('analysis.prices.costs.marginPct'),
        meta: { type: 'number', label: t('analysis.prices.costs.marginPct'), width: '170px' },
        cell: ({ row }) =>
          row.original.marginPct === null ? (
            <span className='block text-right'>
              <Undefined reason='NO_COSTED_REVENUE' />
            </span>
          ) : (
            <span className='flex flex-col items-end text-right'>
              <span className='tabular-nums font-medium'>{pct(row.original.marginPct)}</span>
              <Cap>{t('analysis.prices.costs.marginFormula', { margin: money(row.original.marginNet), base: money(row.original.costedRevenueNet) })}</Cap>
            </span>
          ),
      }),
    ],
    [t, col],
  );
  return (
    <div className='flex min-w-0 flex-col gap-4'>
      {copy ? <Notice tone='danger' title={copy.title} description={copy.description} /> : null}
      <SegmentedFilter<CostChannel> label={t('analysis.prices.costs.channel')} value={channel} onValueChange={(next) => onSearchChange({ ...search, channel: next === 'ALL' ? undefined : next })} options={CHANNELS.map((c) => ({ value: c, label: t(`analysis.prices.costs.channels.${c}`) }))} />
      <DataTable<CostRow> label={t('analysis.prices.costs.tableLabel')} columns={columns} data={rows} getRowId={(r) => `${r.productId}:${r.channel}`} loading={query.isLoading} empty={<EmptyState size='inline' icon={Banknote} title={t('analysis.prices.costs.empty')} />} />
      <p className='type-caption text-muted-foreground'>{t('analysis.prices.costs.note')}</p>
    </div>
  );
}

/**
 * SCR-A04 "Ceny zakupu i koszty": purchase prices from the PZ of supplier orders, spending by month and supplier,
 * costs and margins per product and channel. Every plan. Tab, period, supplier and channel live in the URL.
 */
export function PricesScreen({ search, onSearchChange }: PricesScreenProps) {
  const { t } = useTranslation();
  // costs and margins are 💰 (03 §5.1): a purchaser has no such tab, and a link to it falls back to the prices
  const canViewCost = useCan('stock.viewCost');
  const tabs = PRICES_TABS.filter((id) => id !== 'costs' || canViewCost);
  const tab: PricesTab = search.tab && tabs.includes(search.tab) ? search.tab : 'prices';
  const period = usePurchasePrices({ from: search.from, to: search.to, supplierId: search.supplierId });
  const [from, setFrom] = React.useState('');
  const [to, setTo] = React.useState('');
  React.useEffect(() => {
    setFrom(search.from ?? period.data?.from ?? '');
    setTo(search.to ?? period.data?.to ?? '');
  }, [search.from, search.to, period.data?.from, period.data?.to]);
  const problem = rangeProblem(from, to);

  const commit = (nextFrom: string, nextTo: string) => {
    setFrom(nextFrom);
    setTo(nextTo);
    if (nextFrom && nextTo && !rangeProblem(nextFrom, nextTo)) onSearchChange({ ...search, from: nextFrom, to: nextTo });
  };

  return (
    <div className='flex min-w-0 flex-col gap-5'>
      <PageHeader type='list' title={t('analysis.screens.prices.title')} subtitle={t('analysis.screens.prices.subtitle')} />
      <div className='flex flex-wrap items-end gap-3' role='group' aria-label={t('analysis.prices.period.label')}>
        <Field label={t('analysis.prices.period.from')}>
          <Input type='date' value={from} onChange={(e) => commit(e.target.value, to)} className='w-40' />
        </Field>
        <Field label={t('analysis.prices.period.to')}>
          <Input type='date' value={to} onChange={(e) => commit(from, e.target.value)} className='w-40' />
        </Field>
        {problem ? (
          <p role='alert' className='type-caption pb-2 text-status-danger-fg'>
            {t(`analysis.prices.period.${problem}`)}
          </p>
        ) : period.data ? (
          <p className='type-caption pb-2 text-muted-foreground'>{t('analysis.prices.period.shown', { from: formatDate(period.data.from), to: formatDate(period.data.to) })}</p>
        ) : null}
      </div>
      <Tabs value={tab} onValueChange={(next) => onSearchChange({ ...search, tab: next === 'prices' ? undefined : (next as PricesTab) })} className='flex min-w-0 flex-col gap-4'>
        <TabsList>
          {tabs.map((id) => (
            <TabsTrigger key={id} value={id}>
              {t(`analysis.prices.tabs.${id}`)}
            </TabsTrigger>
          ))}
        </TabsList>
        <TabsContent value='prices'>
          <PricesTabBody search={search} onSearchChange={onSearchChange} />
        </TabsContent>
        <TabsContent value='spend'>
          <SpendTab search={search} />
        </TabsContent>
        {canViewCost ? (
          <TabsContent value='costs'>
            <CostsTab search={search} onSearchChange={onSearchChange} />
          </TabsContent>
        ) : null}
      </Tabs>
    </div>
  );
}
