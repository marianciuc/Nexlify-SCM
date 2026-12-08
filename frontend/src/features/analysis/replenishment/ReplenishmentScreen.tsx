import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Calculator, Download, FileSearch, History, PackagePlus, RefreshCw, Settings2, Truck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { downloadReplenishmentCsv, useHasForecast, useReplenishment, useRunForecast } from '@/api/analytics/forecast';
import type { ReplenishmentItem, ReplenishmentList } from '@/api/analytics/forecast-types';
import { useSubscription } from '@/api/company';
import { isApiError } from '@/api/http';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar, type ActiveFilter } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { ErrorState } from '@/components/feedback/ErrorState';
import { LoadingState } from '@/components/feedback/LoadingState';
import { Notice } from '@/components/feedback/Notice';
import { PageHeader } from '@/components/layout/PageHeader';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { useCan } from '@/lib/access';
import { formatDate, formatTime, formatMoney } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { analysisErrorCopy } from '../analysis-errors';
import { pct, qty, weeks } from '../analysis-format';
import { ProLock } from '../ProLock';
import { Undefined } from '../Undefined';

import { CreateDraftOrdersDialog } from './CreateDraftOrdersDialog';
import { ForecastSettingsDialog } from './ForecastSettingsDialog';
import type { ReplenishmentSearch } from './replenishment-search';
import { runAuthor, RunHistoryPanel } from './RunHistoryPanel';
import { SetReorderPointDialog } from './SetReorderPointDialog';
import { ReplenishmentStatusChip, StatusTiles } from './StatusTiles';

export interface ReplenishmentScreenProps {
  search: ReplenishmentSearch;
  onSearchChange: (next: ReplenishmentSearch) => void;
}

const compact = (search: ReplenishmentSearch): ReplenishmentSearch =>
  Object.fromEntries(Object.entries(search).filter(([, v]) => v !== undefined && v !== '')) as ReplenishmentSearch;

/** Why a forecast number is undefined, from the status when the API gave no reason of its own. */
const reasonOf = (item: ReplenishmentItem): string | null => item.wapeReason ?? (item.status === 'NO_HISTORY' ? 'NO_HISTORY' : item.status === 'DEAD' ? 'NO_DEMAND' : null);

const dateTime = (iso: string) => `${formatDate(iso)} ${formatTime(iso)}`;

/** `57,14 + SS 30,17` under the reorder point; opens the substitution with the real numbers (keyboard and touch reachable). */
function RopExplanation({ item, dlt }: { item: ReplenishmentItem; dlt: number }) {
  const { t } = useTranslation();
  const ss = item.safetyStock ?? 0;
  return (
    <Popover>
      <PopoverTrigger asChild>
        <button type='button' aria-label={t('analysis.replenishment.ropExplainLabel')} className='type-caption max-w-40 whitespace-normal rounded-sm text-right text-muted-foreground underline decoration-dotted underline-offset-2 hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none' onClick={(e) => e.stopPropagation()}>
          {t('analysis.replenishment.ropFormula', { dlt: qty(dlt), ss: qty(ss) })}
        </button>
      </PopoverTrigger>
      <PopoverContent align='end' className='w-80 text-left' data-testid='rop-explanation'>
        <p className='type-body-strong'>{t('analysis.replenishment.ropExplain.title')}</p>
        <p className='type-body tabular-nums'>{t('analysis.replenishment.ropExplain.dlt', { d: qty(item.forecastWeekly), l: qty(item.leadTimeDays), dlt: qty(dlt) })}</p>
        <p className='type-body tabular-nums'>{t('analysis.replenishment.ropExplain.sum', { dlt: qty(dlt), ss: qty(ss), total: qty(dlt + ss), rop: qty(item.reorderPoint) })}</p>
        <p className='type-caption text-muted-foreground'>{t('analysis.replenishment.ropExplain.note')}</p>
      </PopoverContent>
    </Popover>
  );
}

/** A caption under a number: wraps inside its cell (the table cells never wrap by themselves), carries the formula. */
function Cap({ children, title }: { children: React.ReactNode; title?: string }) {
  return (
    <span className='type-caption max-w-40 whitespace-normal text-muted-foreground' title={title}>
      {children}
    </span>
  );
}

/** SCR-A01 Dozamawianie: what to order now, from the forecast; reorder points and draft orders by hand. */
export function ReplenishmentScreen({ search, onSearchChange }: ReplenishmentScreenProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  // Forecast, cover, error and lead time are on the product card; hidden by default so the actions stay reachable at 1280 px ("Kolumny" brings them back).
  const [visibility, setVisibility] = React.useState<Record<string, boolean>>({ forecast: false, cover: false, error: false, lead: false });
  // The plan is read first: `useHasForecast` is `true` while the subscription loads, which would fire one Pro request a
  // company without Magazyn Pro answers with 402. A failed subscription read lets the server decide (402 → upgrade dialog).
  const subscription = useSubscription();
  const planKnown = !subscription.isPending;
  const hasForecast = useHasForecast();
  const canRun = useCan('analysis.manage');
  const canPurchase = useCan('purchase.manage');
  const canSetRop = useCan('product.manage');
  const canViewCost = useCan('stock.viewCost');
  const query = useReplenishment({}, { enabled: planKnown && hasForecast });
  const runNow = useRunForecast();
  const [selection, setSelection] = React.useState<Record<string, boolean>>({});
  const [historyOpen, setHistoryOpen] = React.useState(false);
  const [settingsOpen, setSettingsOpen] = React.useState(false);
  const [draftItems, setDraftItems] = React.useState<ReplenishmentItem[] | null>(null);
  const [ropItem, setRopItem] = React.useState<ReplenishmentItem | null>(null);
  const [csvBusy, setCsvBusy] = React.useState(false);

  const data: ReplenishmentList | undefined = query.data;
  const all = React.useMemo(() => data?.items ?? [], [data]);
  const suppliers = React.useMemo(() => {
    const seen = new Map<string, string>();
    for (const i of all) if (i.supplier) seen.set(i.supplier.id, i.supplier.name);
    return [...seen].map(([value, label]) => ({ value, label })).sort((a, b) => a.label.localeCompare(b.label, 'pl'));
  }, [all]);
  const needle = search.q?.trim().toLowerCase();
  const rows = React.useMemo(
    () =>
      all.filter(
        (i) =>
          (!search.status || i.status === search.status) &&
          (!search.supplierId || i.supplier?.id === search.supplierId) &&
          (!needle || i.sku.toLowerCase().includes(needle) || i.name.toLowerCase().includes(needle)),
      ),
    [all, search.status, search.supplierId, needle],
  );
  const filtered = Boolean(search.status || search.q || search.supplierId);
  const selected = rows.filter((i) => selection[i.productId]);
  // a selection never outlives the filter it was made under (hidden rows would still be ordered)
  const change = (patch: Partial<ReplenishmentSearch>) => {
    setSelection({});
    onSearchChange(compact({ ...search, ...patch }));
  };
  const clearFilters = () => {
    setSelection({});
    onSearchChange({});
  };
  const runError = runNow.error ? analysisErrorCopy(t, runNow.error) : null;

  const doRun = () =>
    runNow.mutate(undefined, { onSuccess: () => toast.success(t('analysis.replenishment.run.done')) });

  const downloadCsv = async () => {
    setCsvBusy(true);
    try {
      await downloadReplenishmentCsv({ status: search.status, q: search.q, supplierId: search.supplierId });
    } catch (error) {
      toast.error(analysisErrorCopy(t, error).title);
    } finally {
      setCsvBusy(false);
    }
  };

  const col = React.useMemo(() => createColumnHelper<ReplenishmentItem>(), []);
  const openCard = React.useCallback((productId: string) => void navigate({ to: '/supplier/inventory/analysis/products/$productId', params: { productId } }), [navigate]);
  const columns = React.useMemo<DataTableColumn<ReplenishmentItem>[]>(
    () => [
      col.accessor((r) => r.name, {
        id: 'product',
        header: t('analysis.replenishment.columns.product'),
        meta: { label: t('analysis.replenishment.columns.product'), width: '180px', mobile: 'title' },
        cell: ({ row }) => {
          const i = row.original;
          return (
            <span className='flex min-w-0 flex-col items-start'>
              <Link to='/supplier/inventory/analysis/products/$productId' params={{ productId: i.productId }} className='line-clamp-2 text-primary hover:underline' title={i.name} onClick={(e) => e.stopPropagation()}>
                {i.name}
              </Link>
              <span className='type-mono text-muted-foreground'>{i.sku}</span>
              {i.demandClass ? (
                <Cap>
                  {t(`analysis.replenishment.demand.${i.demandClass}`)}
                  {i.method ? ` · ${t(`analysis.replenishment.method.${i.method}`)}` : ''}
                </Cap>
              ) : null}
            </span>
          );
        },
      }),
      col.accessor((r) => r.status, {
        id: 'status',
        header: t('analysis.replenishment.columns.status'),
        meta: { label: t('analysis.replenishment.columns.status'), width: '150px', mobile: 'subtitle' },
        cell: ({ row }) => {
          const i = row.original;
          const threshold = i.excessQty !== null && i.available !== null ? i.available - i.excessQty : null;
          return (
            <span className='flex min-w-0 max-w-44 flex-col items-start gap-0.5'>
              <ReplenishmentStatusChip status={i.status} />
              {i.purchaseVerdict && i.purchaseVerdict !== 'BALANCED' ? (
                <Cap>
                  {t(`analysis.replenishment.verdict.${i.purchaseVerdict}`)}: {t('analysis.replenishment.verdict.formula', { bought: qty(i.purchased26w), sold: qty(i.sold26w) })}
                </Cap>
              ) : null}
              {i.excessQty !== null && i.excessQty > 0 && (i.status === 'OVERSTOCK' || i.status === 'DEAD') ? (
                <Cap>
                  {canViewCost
                    ? t('analysis.replenishment.excess', { available: qty(i.available), threshold: qty(threshold), excess: qty(i.excessQty), value: formatMoney(i.excessValue) })
                    : t('analysis.replenishment.excessNoValue', { available: qty(i.available), threshold: qty(threshold), excess: qty(i.excessQty) })}
                </Cap>
              ) : null}
            </span>
          );
        },
      }),
      col.accessor((r) => r.available ?? 0, {
        id: 'stock',
        header: t('analysis.replenishment.columns.stock'),
        meta: { type: 'number', label: t('analysis.replenishment.columns.stock'), width: '90px' },
        cell: ({ row }) => (
          <span className='flex flex-col items-end text-right'>
            <span className='tabular-nums'>{qty(row.original.available)}</span>
            <span className='type-caption whitespace-nowrap text-muted-foreground'>{t('analysis.replenishment.onOrder', { qty: qty(row.original.onOrder) })}</span>
          </span>
        ),
      }),
      col.accessor((r) => r.reorderPoint ?? 0, {
        id: 'rop',
        header: t('analysis.replenishment.columns.rop'),
        meta: { type: 'number', label: t('analysis.replenishment.columns.rop'), width: '150px' },
        cell: ({ row }) => {
          const i = row.original;
          if (i.reorderPoint === null) return <Undefined reason={reasonOf(i)} />;
          // d × L/7 is the demand over the lead time of a flat forecast; a seasonal forecast has no such shortcut (see the card)
          const dlt = i.forecastWeekly !== null && i.leadTimeDays !== null && i.safetyStock !== null && i.method !== 'SES_SEASONAL' ? (i.forecastWeekly * i.leadTimeDays) / 7 : null;
          return (
            <span className='flex flex-col items-end text-right'>
              <span className='tabular-nums'>{qty(i.reorderPoint)}</span>
              <Cap>{t('analysis.replenishment.ropCurrent', { current: qty(i.currentRopTotal) })}</Cap>
              {dlt !== null ? (
                <RopExplanation item={i} dlt={dlt} />
              ) : i.safetyStock !== null ? (
                <Cap>{t('analysis.replenishment.ssOnly', { ss: qty(i.safetyStock) })}</Cap>
              ) : null}
            </span>
          );
        },
      }),
      col.accessor((r) => r.suggestedQty ?? 0, {
        id: 'suggested',
        header: t('analysis.replenishment.columns.suggested'),
        meta: { type: 'number', label: t('analysis.replenishment.columns.suggested'), width: '120px', mobile: 'trailing' },
        cell: ({ row }) => {
          const i = row.original;
          if (i.suggestedQty === null) return <Undefined reason={reasonOf(i)} />;
          const position = (i.available ?? 0) + (i.onOrder ?? 0);
          return (
            <span className='flex flex-col items-end text-right'>
              <span className='tabular-nums font-medium'>{qty(i.suggestedQty)}</span>
              {i.suggestedQty > 0 ? (
                <Cap title={t('analysis.replenishment.suggestedFormulaHint')}>{t('analysis.replenishment.suggestedFormula', { level: qty(i.suggestedQty + position), position: qty(position) })}</Cap>
              ) : i.reorderPoint !== null ? (
                <Cap>{t('analysis.replenishment.positionVsRop', { position: qty(position), rop: qty(i.reorderPoint), op: position <= i.reorderPoint ? '≤' : '>' })}</Cap>
              ) : null}
            </span>
          );
        },
      }),
      col.accessor((r) => r.coverWeeks ?? Number.MAX_SAFE_INTEGER, {
        id: 'cover',
        header: t('analysis.replenishment.columns.cover'),
        meta: { type: 'number', label: t('analysis.replenishment.columns.cover'), width: '120px' },
        cell: ({ row }) => {
          const i = row.original;
          const d = i.forecastWeekly;
          // no history / excluded: the cover is not "infinite", it is not computed at all
          if (i.status === 'NO_HISTORY' || i.status === 'EXCLUDED') return <Undefined reason={reasonOf(i)} />;
          return (
            <span className='flex flex-col items-end text-right'>
              <span className='tabular-nums'>{weeks(i.coverWeeks)}</span>
              {d !== null && d > 0 && i.available !== null ? <Cap title={t('analysis.replenishment.coverFormulaHint')}>{t('analysis.replenishment.coverFormula', { available: qty(i.available), d: qty(d) })}</Cap> : null}
            </span>
          );
        },
      }),
      col.accessor((r) => r.forecastWeekly ?? 0, {
        id: 'forecast',
        header: t('analysis.replenishment.columns.forecast'),
        meta: { type: 'number', label: t('analysis.replenishment.columns.forecast'), width: '110px' },
        cell: ({ row }) => {
          const i = row.original;
          if (i.forecastWeekly === null) return <Undefined reason={reasonOf(i)} />;
          return (
            <span className='flex flex-col items-end text-right'>
              <span className='tabular-nums'>{qty(i.forecastWeekly)}</span>
              {i.velocity4w !== null || i.velocity13w !== null ? <Cap>{t('analysis.replenishment.velocity', { v4: qty(i.velocity4w), v13: qty(i.velocity13w) })}</Cap> : null}
            </span>
          );
        },
      }),
      col.accessor((r) => r.wape ?? -1, {
        id: 'error',
        header: t('analysis.replenishment.columns.error'),
        meta: { type: 'number', label: t('analysis.replenishment.columns.error'), width: '90px' },
        cell: ({ row }) =>
          row.original.wape === null ? (
            <Undefined reason={reasonOf(row.original)} />
          ) : (
            <span className='flex flex-col items-end text-right'>
              <span className='tabular-nums'>{pct(row.original.wape)}</span>
              {row.original.wapeQuality ? <Cap>{t(`analysis.replenishment.quality.${row.original.wapeQuality}`)}</Cap> : null}
            </span>
          ),
      }),
      col.accessor((r) => r.leadTimeDays ?? 0, {
        id: 'lead',
        header: t('analysis.replenishment.columns.lead'),
        meta: { type: 'number', label: t('analysis.replenishment.columns.lead'), width: '120px' },
        cell: ({ row }) =>
          row.original.leadTimeDays === null ? (
            <Undefined />
          ) : (
            <span className='flex flex-col items-end text-right'>
              <span className='tabular-nums'>{t('analysis.replenishment.days', { count: row.original.leadTimeDays, formatted: qty(row.original.leadTimeDays) })}</span>
              {row.original.leadTimeSource ? <Cap>{t(`analysis.replenishment.leadSource.${row.original.leadTimeSource}`)}</Cap> : null}
            </span>
          ),
      }),
      col.display({
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '110px', mobile: 'hidden' },
        enableHiding: false,
        cell: ({ row }) => {
          const i = row.original;
          return (
            <span className='flex items-center justify-end gap-1'>
              {canPurchase && (i.suggestedQty ?? 0) > 0 ? (
                <Button size='sm' variant='outline' onClick={() => setDraftItems([i])}>
                  {t('analysis.replenishment.actions.order')}
                </Button>
              ) : null}
              <ActionsCell
                label={t('analysis.replenishment.actions.more')}
                actions={[
                  ...(canSetRop && i.reorderPoint !== null ? [{ label: t('analysis.replenishment.actions.setRop'), icon: Calculator, onSelect: () => setRopItem(i) }] : []),
                  { label: t('analysis.replenishment.actions.openCard'), icon: FileSearch, onSelect: () => openCard(i.productId) },
                ]}
              />
            </span>
          );
        },
      }),
    ],
    [t, col, canPurchase, canSetRop, openCard],
  );

  const activeFilters: ActiveFilter[] = [
    ...(search.status ? [{ id: 'status', label: `${t('analysis.replenishment.filters.status')}: ${t(`analysis.replenishment.status.${search.status}`)}`, onRemove: () => change({ status: undefined }) }] : []),
    ...(search.supplierId ? [{ id: 'supplier', label: `${t('analysis.replenishment.filters.supplier')}: ${suppliers.find((s) => s.value === search.supplierId)?.label ?? ''}`, onRemove: () => change({ supplierId: undefined }) }] : []),
  ];

  const header = { title: t('analysis.screens.replenishment.title'), subtitle: t('analysis.screens.replenishment.subtitle') };

  if (!planKnown) {
    return (
      <div className='flex min-w-0 flex-col gap-5'>
        <PageHeader type='list' {...header} />
        <LoadingState preset='card' count={2} />
      </div>
    );
  }

  if (!hasForecast) {
    return (
      <div className='flex min-w-0 flex-col gap-5'>
        <PageHeader type='list' {...header} />
        <ProLock />
      </div>
    );
  }

  const run = data?.run ?? null;
  const runLine = run ? (
    <div className='flex flex-wrap items-center gap-x-3 gap-y-1 rounded-md border border-border bg-card px-3 py-2' data-testid='run-line'>
      <span className='type-body'>
        {t('analysis.replenishment.run.line', { at: dateTime(run.finishedAt ?? run.startedAt), who: runAuthor(t, run) })}
      </span>
      {canRun ? (
        <Button size='sm' variant='outline' onClick={doRun} disabled={runNow.isPending}>
          <RefreshCw aria-hidden className={runNow.isPending ? 'animate-spin' : undefined} />
          {t('analysis.replenishment.run.now')}
        </Button>
      ) : null}
      <Button size='sm' variant='ghost' onClick={() => setHistoryOpen(true)}>
        <History aria-hidden />
        {t('analysis.replenishment.runs.open')}
      </Button>
    </div>
  ) : null;

  const errorNotice = runError ? <Notice tone='warning' title={runError.title} description={runError.description} data-testid='run-error' /> : null;

  const dialogs = (
    <>
      <RunHistoryPanel open={historyOpen} onOpenChange={setHistoryOpen} />
      <ForecastSettingsDialog open={settingsOpen} onOpenChange={setSettingsOpen} />
      {draftItems ? <CreateDraftOrdersDialog items={draftItems} runDate={run?.finishedAt ?? run?.startedAt ?? new Date().toISOString()} open onOpenChange={(open) => !open && setDraftItems(null)} /> : null}
      {ropItem && run ? <SetReorderPointDialog item={ropItem} runId={run.id} open onOpenChange={(open) => !open && setRopItem(null)} /> : null}
    </>
  );

  if (query.isError && isApiError(query.error) && query.error.status === 402) {
    // the server's plan table is the authority: the card replaces the table, the global dialog already explains
    return (
      <div className='flex min-w-0 flex-col gap-5'>
        <PageHeader type='list' {...header} />
        <ProLock />
      </div>
    );
  }

  if (query.isError) {
    const copy = analysisErrorCopy(t, query.error);
    return (
      <div className='flex min-w-0 flex-col gap-5'>
        <PageHeader type='list' {...header} />
        <ErrorState title={copy.title} description={copy.description} onRetry={() => void query.refetch()} />
      </div>
    );
  }

  if (data && run === null) {
    return (
      <div className='flex min-w-0 flex-col gap-5'>
        <PageHeader type='list' {...header} />
        {errorNotice}
        <EmptyState
          size='page'
          icon={PackagePlus}
          title={t('analysis.replenishment.noRun.title')}
          description={t('analysis.replenishment.noRun.text')}
          actions={
            canRun ? (
              <Button onClick={doRun} disabled={runNow.isPending}>
                <RefreshCw aria-hidden className={runNow.isPending ? 'animate-spin' : undefined} />
                {t('analysis.replenishment.run.now')}
              </Button>
            ) : undefined
          }
        />
        {canRun ? (
          <Button variant='outline' className='mx-auto' onClick={() => setSettingsOpen(true)}>
            <Settings2 aria-hidden />
            {t('analysis.replenishment.settings')}
          </Button>
        ) : null}
        {dialogs}
      </div>
    );
  }

  return (
    <>
      <ListPage<ReplenishmentItem>
        header={{
          ...header,
          count: data ? String(all.length) : undefined,
          actions: (
            <>
              <Button variant='outline' onClick={() => void downloadCsv()} disabled={csvBusy || !data}>
                <Download aria-hidden />
                {t('analysis.replenishment.csv')}
              </Button>
              {canRun ? (
                <Button variant='outline' onClick={() => setSettingsOpen(true)}>
                  <Settings2 aria-hidden />
                  {t('analysis.replenishment.settings')}
                </Button>
              ) : null}
              {canPurchase ? (
                <Button disabled={selected.length === 0} onClick={() => setDraftItems(selected)}>
                  <Truck aria-hidden />
                  {selected.length > 0 ? t('analysis.replenishment.createOrdersCount', { count: selected.length }) : t('analysis.replenishment.createOrders')}
                </Button>
              ) : null}
            </>
          ),
        }}
        above={
          <div className='flex min-w-0 flex-col gap-3'>
            {runLine}
            {errorNotice}
            {data ? <StatusTiles counts={data.counts} value={search.status} onChange={(status) => change({ status })} /> : null}
          </div>
        }
        table={{
          toolbar: (table) => (
            <FilterBar
              className='p-3'
              search={{ value: search.q ?? '', onChange: (value) => change({ q: value.trim() || undefined }), placeholder: t('analysis.replenishment.filters.search') }}
              filters={
                <FacetMenu
                  label={t('analysis.replenishment.filters.supplier')}
                  value={search.supplierId ?? ''}
                  allLabel={t('analysis.replenishment.filters.supplierAll')}
                  options={suppliers}
                  onValueChange={(next) => change({ supplierId: next || undefined })}
                />
              }
              trailing={<DataTableColumnsMenu table={table} />}
              activeFilters={activeFilters}
              onClearAll={() => clearFilters()}
              resultCount={filtered ? rows.length : undefined}
            />
          ),
          label: t('analysis.replenishment.tableLabel'),
          columns,
          columnVisibility: visibility,
          onColumnVisibilityChange: setVisibility,
          data: rows,
          getRowId: (i) => i.productId,
          selectable: canPurchase,
          rowSelection: selection,
          onRowSelectionChange: setSelection,
          loading: query.isLoading,
          empty: filtered ? (
            <EmptyState
              size='inline'
              icon={FileSearch}
              title={t('analysis.replenishment.filteredEmpty')}
              actions={
                <Button variant='outline' onClick={() => clearFilters()}>
                  {t('analysis.replenishment.clearFilters')}
                </Button>
              }
            />
          ) : (
            <EmptyState size='inline' icon={PackagePlus} title={t('analysis.replenishment.empty.title')} description={t('analysis.replenishment.empty.text')} />
          ),
        }}
      />
      {dialogs}
    </>
  );
}
