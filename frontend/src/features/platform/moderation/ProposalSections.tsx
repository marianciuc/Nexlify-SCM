import { createColumnHelper } from '@tanstack/react-table';
import { CircleCheck, FileText, Info, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isProposalOpen, type ProductProposal, type ProposalAttributes } from '@/api/platform';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { MonoCell, TextCell } from '@/components/data/DataTableCells';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Separator } from '@/components/ui/separator';
import { EMPTY_VALUE, formatDate, formatDateTime, formatNumber, formatQuantity } from '@/lib/format';

/** S1 / base banners of SCR-702 (provisional product already on sale) + closed state. */
export function ProposalBanners({ proposal }: { proposal: ProductProposal }) {
  const { t } = useTranslation();
  if (!isProposalOpen(proposal)) {
    return (
      <Alert tone={proposal.status === 'REJECTED' ? 'neutral' : 'success'} layout='inline'>
        <CircleCheck aria-hidden />
        <AlertTitle className='line-clamp-none'>
          {t('admin.moderation.detail.banners.closed', {
            date: formatDateTime(proposal.resolution?.decidedAt),
            status: t(`status.productProposal.${proposal.status}`),
          })}
        </AlertTitle>
      </Alert>
    );
  }
  if (proposal.status !== 'PROVISIONAL_CREATED') return null;
  if (proposal.ordersInProgress > 0) {
    return (
      <Alert tone='info' layout='inline'>
        <Info aria-hidden />
        <AlertTitle className='line-clamp-none'>{t('admin.moderation.detail.banners.activeTitle')}</AlertTitle>
        <AlertDescription>
          {t('admin.moderation.detail.banners.activeDescription', { offers: proposal.activeOffers, orders: proposal.ordersInProgress })}
        </AlertDescription>
      </Alert>
    );
  }
  if (!proposal.salesCount) return null;
  return (
    <Alert tone='warning' layout='inline'>
      <TriangleAlert aria-hidden />
      <AlertTitle className='line-clamp-none'>{t('admin.moderation.detail.banners.onSaleTitle')}</AlertTitle>
      <AlertDescription>
        {t('admin.moderation.detail.banners.onSaleDescription', {
          count: proposal.salesCount,
          date: formatDate(proposal.onSaleSince),
        })}
      </AlertDescription>
    </Alert>
  );
}

interface ComparisonRow {
  id: string;
  name: string;
  gtin: string;
  similarity: number | null;
  attributes: ProposalAttributes;
}

const column = createColumnHelper<ComparisonRow>();
const litres = (v: string | null) => (v ? formatQuantity(v, 'l') : EMPTY_VALUE);

/** "Porównanie z kandydatami": proposal row (highlighted) + candidates with score and key attributes. */
export function ProposalComparisonSection({ proposal }: { proposal: ProductProposal }) {
  const { t } = useTranslation();
  const rows: ComparisonRow[] = React.useMemo(
    () => [
      { id: 'proposal', name: proposal.name, gtin: proposal.gtin, similarity: null, attributes: proposal.attributes },
      ...proposal.candidates.map((c) => ({ id: c.productId, name: c.name, gtin: c.gtin, similarity: c.similarity, attributes: c.attributes })),
    ],
    [proposal]
  );
  const columns: DataTableColumn<ComparisonRow>[] = React.useMemo(
    () => [
      column.accessor('name', {
        header: t('admin.moderation.detail.comparison.columns.product'),
        cell: (info) => <TextCell className='type-body-strong max-w-[180px]'>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title' },
      }),
      column.accessor('similarity', {
        header: t('admin.moderation.detail.comparison.columns.similarity'),
        cell: (info) => {
          const v = info.getValue();
          return (
            <TextCell>
              {v === null
                ? t('admin.moderation.detail.comparison.proposalRow')
                : t('admin.moderation.detail.comparison.similar', { score: formatNumber(v, { minimumFractionDigits: 2 }) })}
            </TextCell>
          );
        },
        enableSorting: false,
        meta: { width: '128px', mobile: 'subtitle' },
      }),
      column.accessor('gtin', {
        header: t('admin.moderation.detail.comparison.columns.gtin'),
        cell: (info) => <MonoCell>{info.getValue()}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '136px' },
      }),
      column.display({
        id: 'volume',
        header: t('admin.moderation.detail.comparison.columns.volume'),
        cell: (info) => <TextCell>{litres(info.row.original.attributes.volumeL)}</TextCell>,
        enableSorting: false,
        meta: { width: '88px', label: t('admin.moderation.detail.comparison.columns.volume') },
      }),
      column.display({
        id: 'ph',
        header: t('admin.moderation.detail.comparison.columns.ph'),
        cell: (info) => <TextCell>{formatNumber(info.row.original.attributes.ph)}</TextCell>,
        enableSorting: false,
        meta: { width: '60px', label: t('admin.moderation.detail.comparison.columns.ph') },
      }),
      column.display({
        id: 'weight',
        header: t('admin.moderation.detail.comparison.columns.weight'),
        cell: (info) => <TextCell>{formatQuantity(info.row.original.attributes.weightKg, 'kg')}</TextCell>,
        enableSorting: false,
        meta: { width: '80px', label: t('admin.moderation.detail.comparison.columns.weight') },
      }),
    ],
    [t]
  );
  const top = proposal.candidates[0];
  const volumeDiffers = Boolean(top && proposal.attributes.volumeL && top.attributes.volumeL && top.attributes.volumeL !== proposal.attributes.volumeL);
  return (
    <Section
      title={t('admin.moderation.detail.comparison.title')}
      description={
        volumeDiffers
          ? t('admin.moderation.detail.comparison.volumeDiff', {
              proposal: formatNumber(proposal.attributes.volumeL),
              candidate: formatNumber(top!.attributes.volumeL),
            })
          : t('admin.moderation.detail.comparison.generic')
      }
      contentClassName='pt-3 pb-5'
    >
      <DataTable
        label={t('admin.moderation.detail.comparison.tableLabel')}
        columns={columns}
        data={rows}
        getRowId={(row) => row.id}
        rowSelection={{ proposal: true }}
        density='comfortable'
      />
    </Section>
  );
}

export function ProposalDataSection({ proposal }: { proposal: ProductProposal }) {
  const { t } = useTranslation();
  return (
    <Section title={t('admin.moderation.detail.data.title')} contentClassName='flex flex-col gap-2 pt-3 pb-5'>
      <KeyValueList
        items={[
          { id: 'brand', label: t('admin.moderation.detail.data.brand'), value: proposal.brand },
          { id: 'category', label: t('admin.moderation.detail.data.category'), value: proposal.categoryPath.join(' › ') },
          { id: 'unit', label: t('admin.moderation.detail.data.unit'), value: proposal.unit },
          { id: 'pallet', label: t('admin.moderation.detail.data.pallet'), value: t('admin.moderation.detail.data.palletValue', { count: proposal.palletQty }) },
          {
            id: 'sds',
            label: t('admin.moderation.detail.data.sds'),
            value: t(proposal.sdsAttached ? 'admin.moderation.detail.data.sdsAttached' : 'admin.moderation.detail.data.sdsMissing'),
          },
        ]}
      />
      <Separator />
      <KeyValueList
        items={[
          { id: 'seller', label: t('admin.moderation.detail.data.seller'), value: proposal.sellerName },
          { id: 'score', label: t('admin.moderation.detail.data.sellerScore'), value: formatNumber(proposal.sellerScore) },
        ]}
      />
    </Section>
  );
}

export function ProposalPhotosSection({ proposal }: { proposal: ProductProposal }) {
  const { t } = useTranslation();
  return (
    <Section title={t('admin.moderation.detail.photos.title')} contentClassName='flex flex-col gap-3 pt-3 pb-5'>
      {proposal.photos.map((photo) => (
        <div key={photo.fileName} className='flex items-center gap-3 rounded-lg border border-border px-4 py-4'>
          <FileText aria-hidden className='size-5 shrink-0 text-muted-foreground' />
          <div className='flex min-w-0 flex-1 flex-col'>
            <span className='type-body-strong truncate'>{photo.fileName}</span>
            <span className='type-caption text-muted-foreground'>
              {t('admin.moderation.detail.photos.uploaded', { size: formatNumber(photo.sizeMb, { maximumFractionDigits: 1 }) })}
            </span>
          </div>
          <CircleCheck aria-label={t('admin.moderation.detail.photos.uploadedSr')} className='size-4 shrink-0 text-status-success-fg' />
        </div>
      ))}
    </Section>
  );
}
