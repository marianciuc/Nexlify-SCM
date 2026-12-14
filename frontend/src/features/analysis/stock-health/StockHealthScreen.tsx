import { Link } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Boxes, PackageSearch } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useStockHealth } from '@/api/analytics/forecast';
import type { StockHealthItem, StockHealthStatus } from '@/api/analytics/forecast-types';
import { BarChartCard } from '@/components/charts/BarChartCard';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FilterBar, type ActiveFilter } from '@/components/data/FilterBar';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { useCan } from '@/lib/access';
import { formatCompactAxis, formatDate } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { analysisErrorCopy } from '../analysis-errors';
import { money, qty, signedPct, weeks } from '../analysis-format';
import { Undefined } from '../Undefined';

import { HEALTH_STATUSES, MAX_DEAD_DAYS, MIN_DEAD_DAYS, type StockHealthSearch } from './stock-health-search';

const TONE: Record<StockHealthStatus, StatusTone> = { DEAD: 'danger', SLOW: 'warning', NEW: 'info', ACTIVE: 'success' };

const Cap = ({ children, ...rest }: React.HTMLAttributes<HTMLSpanElement>) => (
  <span className='type-caption block whitespace-normal text-muted-foreground' {...rest}>
    {children}
  </span>
);

export interface StockHealthScreenProps {
  search: StockHealthSearch;
  onSearchChange: (next: StockHealthSearch) => void;
}

/**
 * SCR-A03 "Zapasy martwe i wiek zapasu": age buckets of the live stock (quantity and value), and per product the
 * velocity, trend, last sale and cover with their formulas. Every plan; the dead-stock threshold is a request parameter.
 */
export function StockHealthScreen({ search, onSearchChange }: StockHealthScreenProps) {
  const { t } = useTranslation();
  const query = useStockHealth(search.deadDays);
  const data = query.data;
  // purchasers get quantities only: the API sends no values for them (03 §5.1)
  const canViewCost = useCan('stock.viewCost');
  // the age column is one click away ("Kolumny"): with it the table does not fit 1280 px
  const [visibility, setVisibility] = React.useState<Record<string, boolean>>({ age: false });
  const [days, setDays] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);
  const effectiveDays = data?.deadStockDays;
  React.useEffect(() => {
    setDays(search.deadDays !== undefined ? String(search.deadDays) : effectiveDays !== undefined ? String(effectiveDays) : '');
  }, [search.deadDays, effectiveDays]);

  const all = React.useMemo(() => data?.items ?? [], [data]);
  const rows = React.useMemo(() => all.filter((i) => !search.status || i.status === search.status), [all, search.status]);
  const counts = React.useMemo(() => Object.fromEntries(HEALTH_STATUSES.map((s) => [s, all.filter((i) => i.status === s).length])), [all]);

  const parsed = /^\d+$/.test(days.trim()) ? Number(days.trim()) : null;
  const invalid = parsed === null || parsed < MIN_DEAD_DAYS || parsed > MAX_DEAD_DAYS;
  const apply = (event: React.FormEvent) => {
    event.preventDefault();
    setSubmitted(true);
    if (!invalid) onSearchChange({ ...search, deadDays: parsed });
  };
  const changeStatus = (status: StockHealthStatus | undefined) => onSearchChange({ ...search, status });

  const bucketLabel = (code: string) => t(`analysis.stockHealth.bucket.${code}`);
  const col = React.useMemo(() => createColumnHelper<StockHealthItem>(), []);
  const columns = React.useMemo<DataTableColumn<StockHealthItem>[]>(
    () => [
      col.accessor((r) => r.name, {
        id: 'product',
        header: t('analysis.stockHealth.columns.product'),
        meta: { label: t('analysis.stockHealth.columns.product'), width: '240px', mobile: 'title' },
        cell: ({ row }) => (
          <span className='flex min-w-0 flex-col items-start'>
            <Link to='/supplier/inventory/analysis/products/$productId' params={{ productId: row.original.productId }} className='line-clamp-2 text-primary hover:underline' title={row.original.name}>
              {row.original.name}
            </Link>
            <span className='type-caption flex items-center gap-2 text-muted-foreground'>
              <span className='type-mono'>{row.original.sku}</span>
              <Link to='/supplier/inventory/batches' className='text-primary hover:underline'>
                {t('analysis.stockHealth.batches')}
              </Link>
            </span>
          </span>
        ),
      }),
      col.accessor((r) => r.status, {
        id: 'status',
        header: t('analysis.stockHealth.columns.status'),
        meta: { label: t('analysis.stockHealth.columns.status'), width: '150px', mobile: 'subtitle' },
        cell: ({ row }) => (
          <span title={t(`analysis.stockHealth.statusRule.${row.original.status}`, { days: data?.deadStockDays })} className='inline-flex'>
            <StatusChip tone={TONE[row.original.status]} label={t(`analysis.stockHealth.status.${row.original.status}`)} />
          </span>
        ),
      }),
      col.accessor((r) => r.available, {
        id: 'available',
        header: t('analysis.stockHealth.columns.available'),
        meta: { type: 'number', label: t('analysis.stockHealth.columns.available'), width: '130px' },
        cell: ({ row }) => (
          <span className='flex flex-col items-end text-right'>
            <span className='tabular-nums'>{qty(row.original.available)}</span>
            {canViewCost ? <Cap>{money(row.original.valueNet)}</Cap> : null}
          </span>
        ),
      }),
      col.accessor((r) => r.velocity13w, {
        id: 'velocity',
        header: t('analysis.stockHealth.columns.velocity'),
        meta: { type: 'number', label: t('analysis.stockHealth.columns.velocity'), width: '150px' },
        cell: ({ row }) => (
          <span className='flex flex-col items-end text-right'>
            <span className='tabular-nums'>{qty(row.original.velocity13w)}</span>
            <Cap>{t('analysis.stockHealth.velocity', { v4: qty(row.original.velocity4w), v52: qty(row.original.velocity52w) })}</Cap>
            {row.original.trend === null ? (
              <Cap>
                {t('analysis.stockHealth.columns.trend')}: <Undefined reason='NO_DEMAND' />
              </Cap>
            ) : (
              <Cap title={t('analysis.stockHealth.trendFormula', { v4: qty(row.original.velocity4w), v13: qty(row.original.velocity13w) })}>
                {t('analysis.stockHealth.columns.trend')}: {signedPct(row.original.trend)} ({t('analysis.stockHealth.trendFormula', { v4: qty(row.original.velocity4w), v13: qty(row.original.velocity13w) })})
              </Cap>
            )}
          </span>
        ),
      }),
      col.accessor((r) => r.daysWithoutSale ?? Number.MAX_SAFE_INTEGER, {
        id: 'lastSale',
        header: t('analysis.stockHealth.columns.lastSale'),
        meta: { type: 'number', label: t('analysis.stockHealth.columns.lastSale'), width: '140px' },
        cell: ({ row }) =>
          row.original.lastSaleAt === null ? (
            <span className='type-caption text-muted-foreground'>{t('analysis.stockHealth.neverSold')}</span>
          ) : (
            <span className='flex flex-col items-end text-right'>
              <span className='tabular-nums'>{formatDate(row.original.lastSaleAt)}</span>
              <Cap>{t('analysis.stockHealth.daysWithout', { count: row.original.daysWithoutSale ?? 0, formatted: qty(row.original.daysWithoutSale) })}</Cap>
            </span>
          ),
      }),
      col.accessor((r) => r.coverWeeks ?? Number.MAX_SAFE_INTEGER, {
        id: 'cover',
        header: t('analysis.stockHealth.columns.cover'),
        meta: { type: 'number', label: t('analysis.stockHealth.columns.cover'), width: '110px' },
        cell: ({ row }) => (
          <span className='flex flex-col items-end text-right'>
            <span className='tabular-nums'>{weeks(row.original.coverWeeks)}</span>
            {row.original.velocity13w > 0 ? <Cap>{t('analysis.stockHealth.coverFormula', { available: qty(row.original.available), v13: qty(row.original.velocity13w) })}</Cap> : <Cap>{t('analysis.stockHealth.coverNone')}</Cap>}
          </span>
        ),
      }),
      col.display({
        id: 'age',
        header: t('analysis.stockHealth.columns.age'),
        meta: { label: t('analysis.stockHealth.columns.age'), width: '140px' },
        cell: ({ row }) => {
          const filled = row.original.ageing.filter((b) => b.qty > 0);
          const oldest = filled[filled.length - 1];
          return oldest ? (
            <span className='flex flex-col items-start' title={filled.map((b) => `${bucketLabel(b.bucket)}: ${qty(b.qty)}`).join('\n')}>
              <span className='tabular-nums'>{bucketLabel(oldest.bucket)}</span>
              <Cap>{t('analysis.stockHealth.oldest', { qty: qty(oldest.qty) })}</Cap>
            </span>
          ) : (
            <span className='text-muted-foreground'>—</span>
          );
        },
      }),
    ],
    // eslint-disable-next-line react-hooks/exhaustive-deps -- bucketLabel only depends on t
    [t, col, data?.deadStockDays, canViewCost],
  );

  const activeFilters: ActiveFilter[] = search.status ? [{ id: 'status', label: `${t('analysis.stockHealth.columns.status')}: ${t(`analysis.stockHealth.status.${search.status}`)}`, onRemove: () => changeStatus(undefined) }] : [];
  const copy = query.isError ? analysisErrorCopy(t, query.error) : null;

  const above = (
    <div className='flex min-w-0 flex-col gap-4'>
      {copy ? <Notice tone='danger' title={copy.title} description={copy.description} /> : null}
      {data ? (
        <>
          <KpiGrid columns={2}>
            <KpiCard label={t('analysis.stockHealth.kpi.stock')} value={qty(data.totals.available)} comparison={canViewCost ? money(data.totals.valueNet) : undefined} />
            <KpiCard label={t('analysis.stockHealth.kpi.dead')} value={qty(data.totals.deadCount)} comparison={canViewCost ? t('analysis.stockHealth.kpi.deadValue', { days: data.deadStockDays, value: money(data.totals.deadValueNet) }) : t('analysis.stockHealth.kpi.deadNoValue', { days: data.deadStockDays })} />
          </KpiGrid>
          <div className={canViewCost ? 'grid min-w-0 gap-4 lg:grid-cols-2' : 'grid min-w-0 gap-4'}>
            <BarChartCard
              title={t('analysis.stockHealth.ageing.qty')}
              description={t('analysis.stockHealth.ageing.rule')}
              data={data.ageing.map((b) => ({ bucket: bucketLabel(b.bucket), qty: b.qty }))}
              categoryKey='bucket'
              series={[{ key: 'qty', label: t('analysis.stockHealth.ageing.qty'), color: 1 }]}
              valueFormatter={(v) => qty(v)}
              axisFormatter={(v) => qty(v)}
              empty={data.totals.available === 0}
              emptyTitle={t('analysis.stockHealth.ageing.empty')}
            />
            {canViewCost ? (
            <BarChartCard
              title={t('analysis.stockHealth.ageing.value')}
              description={t('analysis.stockHealth.ageing.valueRule')}
              data={data.ageing.map((b) => ({ bucket: bucketLabel(b.bucket), value: Number(b.valueNet) }))}
              categoryKey='bucket'
              series={[{ key: 'value', label: t('analysis.stockHealth.ageing.value'), color: 2 }]}
              valueFormatter={(v) => money(v.toFixed(2))}
              axisFormatter={(v) => formatCompactAxis(v)}
              empty={data.totals.available === 0}
              emptyTitle={t('analysis.stockHealth.ageing.empty')}
            />
            ) : null}
          </div>
        </>
      ) : null}
    </div>
  );

  return (
    <ListPage<StockHealthItem>
      header={{ title: t('analysis.screens.stockHealth.title'), subtitle: t('analysis.screens.stockHealth.subtitle'), count: data ? String(all.length) : undefined }}
      above={above}
      table={{
        toolbar: (table) => (
          <FilterBar
            className='p-3'
            filters={
              <div className='flex flex-wrap items-end gap-3'>
                <div role='group' aria-label={t('analysis.stockHealth.filterLabel')} className='flex flex-wrap items-center gap-1.5'>
                  {HEALTH_STATUSES.map((s) => (
                    <Button key={s} size='sm' variant={search.status === s ? 'default' : 'outline'} aria-pressed={search.status === s} onClick={() => changeStatus(search.status === s ? undefined : s)}>
                      {t(`analysis.stockHealth.status.${s}`)} · {counts[s] ?? 0}
                    </Button>
                  ))}
                </div>
                <form onSubmit={apply} className='flex items-end gap-2' aria-label={t('analysis.stockHealth.deadDays.label')}>
                  <Field label={t('analysis.stockHealth.deadDays.label')} error={submitted && invalid ? t('analysis.stockHealth.deadDays.invalid', { min: MIN_DEAD_DAYS, max: MAX_DEAD_DAYS }) : undefined}>
                    <Input inputMode='numeric' value={days} onChange={(e) => setDays(e.target.value)} className='w-28' suffix={t('analysis.stockHealth.deadDays.unit')} />
                  </Field>
                  <Button type='submit' size='sm' variant='outline'>
                    {t('analysis.stockHealth.deadDays.apply')}
                  </Button>
                </form>
              </div>
            }
            trailing={<DataTableColumnsMenu table={table} />}
            activeFilters={activeFilters}
            onClearAll={() => changeStatus(undefined)}
            resultCount={search.status ? rows.length : undefined}
          />
        ),
        label: t('analysis.stockHealth.tableLabel'),
        columns,
        columnVisibility: visibility,
        onColumnVisibilityChange: setVisibility,
        data: rows,
        getRowId: (i) => i.productId,
        loading: query.isLoading,
        empty: search.status ? (
          <EmptyState size='inline' icon={PackageSearch} title={t('analysis.stockHealth.filteredEmpty')} actions={<Button variant='outline' onClick={() => changeStatus(undefined)}>{t('analysis.replenishment.clearFilters')}</Button>} />
        ) : (
          <EmptyState size='inline' icon={Boxes} title={t('analysis.stockHealth.empty.title')} description={t('analysis.stockHealth.empty.text')} />
        ),
      }}
    />
  );
}
