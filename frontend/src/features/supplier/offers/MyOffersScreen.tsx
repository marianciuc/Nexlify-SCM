import { Link, useRouter } from '@tanstack/react-router';
import {
  Eye,
  FileStack,
  Hourglass,
  Pause,
  PackageX,
  Pencil,
  Percent,
  Play,
  Plus,
  Tag,
  TrendingDown,
  TrendingUp,
  TriangleAlert,
  Upload,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useChangeOfferStatusMutation, useSellerOfferSummaryQuery, useSellerOffersQuery, type SellerOffer } from '@/api/catalog';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, type RowAction } from '@/components/data/DataTableCells';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { EmptyState } from '@/components/feedback/EmptyState';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { formatMoney, formatNumber, formatQuantity } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { daysUntil, FacetFilter, Notice } from '../common';

import { PauseOfferDialog } from './PauseOfferDialog';

const PAGE_SIZE = 20;
const SOURCE_ICON = { PRICE_LIST: Tag, MARKUP_RULE: Percent, MANUAL: Pencil } as const;

function MarginChip({ value }: { value: number }) {
  const label = `${formatNumber(value, { minimumFractionDigits: 1, maximumFractionDigits: 1 })} %`;
  if (value >= 10) return <StatusChip tone='success' icon={TrendingUp} label={label} />;
  if (value >= 5) return <StatusChip tone='warning' icon={TrendingDown} label={label} />;
  return <StatusChip tone='danger' icon={TriangleAlert} label={label} />;
}

/** SCR-202 Moje oferty (PF-03 step 1). 84: .01 Dodaj produkt → SCR-206, .02 row → SCR-203, .03 → DLG-203, .04 → SCR-806, .05 filtr. */
export function MyOffersScreen() {
  const { t } = useTranslation();
  const router = useRouter();
  const offersQuery = useSellerOffersQuery();
  const summary = useSellerOfferSummaryQuery();
  const resume = useChangeOfferStatusMutation();
  const pauseDialog = useUrlDialog('DLG-203');
  const [pauseId, setPauseId] = React.useState<string | null>(null);
  const [search, setSearch] = React.useState('');
  const [statuses, setStatuses] = React.useState<string[]>([]);
  const [categories, setCategories] = React.useState<string[]>([]);
  const [margins, setMargins] = React.useState<string[]>([]);
  const [sources, setSources] = React.useState<string[]>([]);
  const [page, setPage] = React.useState(1);

  const offers = React.useMemo(
    () => (offersQuery.data ?? []).filter((o) => o.status !== 'ARCHIVED').sort((a, b) => b.updatedAt.localeCompare(a.updatedAt)),
    [offersQuery.data],
  );
  const categoryOptions = React.useMemo(() => [...new Set(offers.map((o) => o.category))].sort(), [offers]);
  const rows = React.useMemo(() => {
    const q = search.trim().toLowerCase();
    return offers.filter(
      (o) =>
        (!q || `${o.productName} ${o.gtin} ${o.sku}`.toLowerCase().includes(q)) &&
        (!statuses.length || statuses.includes(o.masterStatus === 'PROVISIONAL' ? 'PROVISIONAL' : o.status)) &&
        (!categories.length || categories.includes(o.category)) &&
        (!margins.length || margins.includes(o.marginPct < 10 ? 'low' : 'ok')) &&
        (!sources.length || sources.includes(o.priceSource)),
    );
  }, [offers, search, statuses, categories, margins, sources]);

  const provisional = offers.filter((o) => o.masterStatus === 'PROVISIONAL' && o.provisionalUntil);
  const soonest = [...provisional].sort((a, b) => a.provisionalUntil!.localeCompare(b.provisionalUntil!))[0];

  const openOffer = React.useCallback(
    // SCR-203 belongs to another batch; navigate by href so this screen does not depend on its route file.
    (offer: SellerOffer) => void router.navigate({ href: `/supplier/offers/${encodeURIComponent(offer.id)}` }),
    [router],
  );

  const columns = React.useMemo<DataTableColumn<SellerOffer>[]>(
    () => [
      {
        id: 'product',
        header: t('supplier.sales.offers.table.product'),
        meta: { label: t('supplier.sales.offers.table.product'), mobile: 'title' },
        cell: ({ row }) => {
          const o = row.original;
          return (
            <div className='flex min-w-0 flex-col'>
              <span className='type-body truncate text-foreground'>{o.productName}</span>
              <span className='type-caption truncate text-muted-foreground'>
                {t('supplier.sales.offers.table.gtin', { gtin: o.gtin })}
                {o.masterStatus === 'PROVISIONAL' && o.provisionalUntil
                  ? ` · ${t('supplier.sales.offers.table.expires', { days: t('supplier.sales.common.days', { count: daysUntil(o.provisionalUntil) }) })}`
                  : ''}
              </span>
            </div>
          );
        },
      },
      {
        id: 'sku',
        header: t('supplier.sales.offers.table.sku'),
        meta: { label: t('supplier.sales.offers.table.sku'), type: 'mono', width: '120px' },
        cell: ({ row }) => row.original.sku,
      },
      {
        id: 'price',
        header: t('supplier.sales.offers.table.price'),
        meta: { label: t('supplier.sales.offers.table.price'), type: 'number', width: '110px' },
        cell: ({ row }) => <span className='type-body-strong'>{formatMoney(row.original.netPrice)}</span>,
      },
      {
        id: 'margin',
        header: t('supplier.sales.offers.table.margin'),
        meta: { label: t('supplier.sales.offers.table.margin'), width: '110px', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) => <MarginChip value={row.original.marginPct} />,
      },
      {
        id: 'available',
        header: t('supplier.sales.offers.table.available'),
        meta: { label: t('supplier.sales.offers.table.available'), type: 'number', width: '110px' },
        cell: ({ row }) => formatQuantity(row.original.available, row.original.unit),
      },
      {
        id: 'status',
        header: t('supplier.sales.offers.table.status'),
        meta: { label: t('supplier.sales.offers.table.status'), width: '150px', mobile: 'trailing', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) =>
          row.original.masterStatus === 'PROVISIONAL' && row.original.status === 'ACTIVE' ? (
            <StatusChip tone='warning' icon={Hourglass} label={t('supplier.sales.offers.table.provisional')} />
          ) : (
            <StatusChip machine='offer' status={row.original.status} />
          ),
      },
      {
        id: 'source',
        header: t('supplier.sales.offers.table.source'),
        meta: { label: t('supplier.sales.offers.table.source'), width: '160px' },
        cell: ({ row }) => (
          <StatusChip tone='neutral' icon={SOURCE_ICON[row.original.priceSource]} label={t(`supplier.sales.offers.source.${row.original.priceSource}`)} />
        ),
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => {
          const o = row.original;
          const actions: RowAction[] = [{ label: t('supplier.sales.offers.table.open'), icon: Eye, onSelect: () => openOffer(o) }];
          if (o.status === 'PAUSED') {
            actions.push({
              label: t('supplier.sales.offers.table.resume'),
              icon: Play,
              onSelect: () => resume.mutate({ offerId: o.id, action: 'resume' }, { onSuccess: () => toast.success(t('supplier.sales.offers.resumed')) }),
            });
          } else {
            actions.push({
              label: t('supplier.sales.offers.table.pause'),
              icon: Pause,
              onSelect: () => {
                setPauseId(o.id);
                pauseDialog.openDialog();
              },
            });
          }
          return <ActionsCell label={t('supplier.sales.common.more')} actions={actions} />;
        },
      },
    ],
    [t, openOffer, resume, pauseDialog],
  );

  const filtered = Boolean(search || statuses.length || categories.length || margins.length || sources.length);
  const loading = offersQuery.isLoading || summary.isLoading;
  const empty = !offersQuery.isLoading && !offersQuery.isError && offers.length === 0;

  return (
    <>
      <ListPage
        header={{
          title: t('supplier.sales.offers.title'),
          subtitle: t('supplier.sales.offers.subtitle'),
          actions: (
            <>
              <Link to='/supplier/catalog/proposals' className={buttonVariants({ variant: 'ghost' })}>
                <FileStack aria-hidden />
                {t('supplier.sales.offers.proposals')}
              </Link>
              <Button variant='outline' onClick={() => void router.navigate({ href: '/company/integrations' })}>
                <Upload aria-hidden />
                {t('supplier.sales.offers.import')}
              </Button>
              <Link to='/supplier/catalog/new' search={{ step: 'find' }} className={buttonVariants()}>
                <Plus aria-hidden />
                {t('supplier.sales.offers.add')}
              </Link>
            </>
          ),
        }}
        above={
          empty ? null : (
            <>
              {soonest ? (
                <Notice
                  tone='warning'
                  layout='banner'
                  title={t('supplier.sales.offers.provisionalTitle', { days: t('supplier.sales.common.days', { count: daysUntil(soonest.provisionalUntil) }) })}
                >
                  {t('supplier.sales.offers.provisionalText')}
                </Notice>
              ) : null}
              <KpiGrid label={t('supplier.sales.offers.kpi.label')}>
                <KpiCard
                  label={t('supplier.sales.offers.kpi.active')}
                  icon={Tag}
                  loading={loading}
                  error={summary.isError}
                  onRetry={() => void summary.refetch()}
                  value={summary.data?.activeTotal}
                  delta={{ value: '', direction: 'up' }}
                  comparison={t('supplier.sales.offers.kpi.activeHint', { count: summary.data?.categories ?? 0 })}
                />
                <KpiCard
                  label={t('supplier.sales.offers.kpi.provisional')}
                  icon={Hourglass}
                  loading={loading}
                  value={provisional.length}
                  delta={{ value: '', direction: 'up' }}
                  comparison={t('supplier.sales.offers.kpi.provisionalHint')}
                />
                <KpiCard
                  label={t('supplier.sales.offers.kpi.lowMargin')}
                  icon={TriangleAlert}
                  loading={loading}
                  error={summary.isError}
                  value={summary.data?.lowMargin}
                  delta={{ value: '', direction: 'down' }}
                  comparison={t('supplier.sales.offers.kpi.lowMarginHint')}
                />
                <KpiCard
                  label={t('supplier.sales.offers.kpi.outOfStock')}
                  icon={PackageX}
                  loading={loading}
                  error={summary.isError}
                  value={summary.data?.outOfStock}
                  delta={{ value: '', direction: 'down' }}
                  comparison={t('supplier.sales.offers.kpi.outOfStockHint')}
                />
              </KpiGrid>
            </>
          )
        }
        filters={{
          search: { value: search, onChange: (v) => (setSearch(v), setPage(1)), placeholder: t('supplier.sales.offers.search') },
          filters: (
            <>
              <FacetFilter
                label={t('supplier.sales.offers.filters.status')}
                options={[
                  { value: 'ACTIVE', label: t('status.offer.ACTIVE') },
                  { value: 'PROVISIONAL', label: t('supplier.sales.offers.table.provisional') },
                  { value: 'PAUSED', label: t('status.offer.PAUSED') },
                  { value: 'DRAFT', label: t('status.offer.DRAFT') },
                ]}
                selected={statuses}
                onChange={setStatuses}
              />
              <FacetFilter
                label={t('supplier.sales.offers.filters.category')}
                options={categoryOptions.map((c) => ({ value: c, label: c }))}
                selected={categories}
                onChange={setCategories}
              />
              <FacetFilter
                label={t('supplier.sales.offers.filters.margin')}
                options={[
                  { value: 'low', label: t('supplier.sales.offers.filters.marginLow') },
                  { value: 'ok', label: t('supplier.sales.offers.filters.marginOk') },
                ]}
                selected={margins}
                onChange={setMargins}
              />
            </>
          ),
          trailing: (
            <FacetFilter
              label={t('supplier.sales.offers.filters.source')}
              options={(['PRICE_LIST', 'MARKUP_RULE', 'MANUAL'] as const).map((s) => ({ value: s, label: t(`supplier.sales.offers.source.${s}`) }))}
              selected={sources}
              onChange={setSources}
            />
          ),
        }}
        table={{
          label: t('supplier.sales.offers.table.label'),
          columns,
          data: rows.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE),
          getRowId: (o) => o.id,
          loading: offersQuery.isLoading,
          error: offersQuery.isError ? { onRetry: () => void offersQuery.refetch() } : null,
          onRowClick: openOffer,
          empty: filtered ? (
            <EmptyState size='inline' title={t('supplier.sales.offers.emptyFiltered')} />
          ) : (
            <EmptyState
              size='page'
              title={t('supplier.sales.offers.empty')}
              description={t('supplier.sales.offers.emptyText')}
              actions={
                <Button asChild>
                  <Link to='/supplier/catalog/new' search={{ step: 'find' }}>
                    <Plus aria-hidden />
                    {t('supplier.sales.offers.add')}
                  </Link>
                </Button>
              }
            />
          ),
        }}
        pagination={
          rows.length > 0
            ? { page, pageSize: PAGE_SIZE, total: rows.length, onPageChange: setPage, itemLabel: t('supplier.sales.offers.itemLabel') }
            : undefined
        }
      />
      <PauseOfferDialog offer={offers.find((o) => o.id === pauseId) ?? null} open={pauseDialog.open} onOpenChange={pauseDialog.onOpenChange} />
    </>
  );
}
