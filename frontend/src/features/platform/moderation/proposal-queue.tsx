import { createColumnHelper } from '@tanstack/react-table';
import { ArrowUpRight, Check, CircleDashed, Copy } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isProposalOpen, type ProductProposal } from '@/api/platform';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, TextCell } from '@/components/data/DataTableCells';
import { StatusChip } from '@/components/status/StatusChip';
import { EMPTY_VALUE, formatNumber } from '@/lib/format';

import { SlaValue } from '../common/sla';

/** URL state of SCR-701. `view=open` hides decided proposals; default shows all (Figma "Widok: Wszystkie"). */
export interface ModerationSearch {
  q?: string;
  status?: string;
  category?: string;
  similarity?: 'high' | 'mid' | 'low';
  view?: 'open';
  sort?: 'submitted';
}

const str = (v: unknown) => (typeof v === 'string' && v ? v : undefined);

export function parseModerationSearch(search: Record<string, unknown>): ModerationSearch {
  const similarity = str(search.similarity);
  return {
    q: str(search.q),
    status: str(search.status),
    category: str(search.category),
    similarity: similarity === 'high' || similarity === 'mid' || similarity === 'low' ? similarity : undefined,
    view: search.view === 'open' ? 'open' : undefined,
    sort: search.sort === 'submitted' ? 'submitted' : undefined,
  };
}

export const PROPOSAL_STATUS_FILTERS = ['IN_REVIEW', 'PROVISIONAL_CREATED', 'APPROVED', 'LINKED', 'REJECTED'] as const;

export const similarityBand = (score: number): 'high' | 'mid' | 'low' => (score >= 0.9 ? 'high' : score >= 0.6 ? 'mid' : 'low');

export function filterProposals(proposals: ProductProposal[], search: ModerationSearch): ProductProposal[] {
  const q = search.q?.trim().toLowerCase();
  const rows = proposals.filter((p) => {
    if (q && ![p.name, p.gtin, p.sellerName].some((v) => v.toLowerCase().includes(q))) return false;
    if (search.status && p.status !== search.status) return false;
    if (search.category && p.categoryPath[0] !== search.category) return false;
    if (search.similarity && similarityBand(p.duplicateScore) !== search.similarity) return false;
    if (search.view === 'open' && !isProposalOpen(p)) return false;
    return true;
  });
  return rows.sort((a, b) => {
    if (search.sort === 'submitted') return b.submittedAt.localeCompare(a.submittedAt);
    const openA = isProposalOpen(a) ? 0 : 1;
    const openB = isProposalOpen(b) ? 0 : 1;
    if (openA !== openB) return openA - openB;
    return a.slaDueAt.localeCompare(b.slaDueAt);
  });
}

const BAND = {
  high: { tone: 'danger', icon: Copy },
  mid: { tone: 'warning', icon: CircleDashed },
  low: { tone: 'success', icon: Check },
} as const;

/** Duplicate score chip (86.07: ≥ 0,90 red — almost certainly a duplicate). */
export function DuplicateScoreChip({ score }: { score: number }) {
  const { t } = useTranslation();
  const band = BAND[similarityBand(score)];
  const value = formatNumber(score, { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  return (
    <StatusChip
      tone={band.tone}
      icon={band.icon}
      label={
        <>
          <span aria-hidden className='tabular-nums'>
            {value}
          </span>
          <span className='sr-only'>{t('admin.moderation.duplicateSr', { score: value })}</span>
        </>
      }
    />
  );
}

const column = createColumnHelper<ProductProposal>();

export function useProposalColumns(onOpen: (p: ProductProposal) => void): DataTableColumn<ProductProposal>[] {
  const { t } = useTranslation();
  return React.useMemo(
    () => [
      column.accessor('name', {
        header: t('admin.moderation.columns.product'),
        cell: (info) => (
          <span className='flex min-w-0 flex-col'>
            <TextCell className='text-foreground'>{info.getValue()}</TextCell>
            <span className='type-caption truncate text-muted-foreground'>
              {t('admin.moderation.columns.gtin', { gtin: info.row.original.gtin })}
            </span>
          </span>
        ),
        enableSorting: false,
        meta: { mobile: 'title', label: t('admin.moderation.columns.product') },
      }),
      column.accessor('sellerName', {
        header: t('admin.moderation.columns.seller'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '172px', mobile: 'subtitle' },
      }),
      column.accessor('status', {
        header: t('admin.moderation.columns.status'),
        cell: (info) => <StatusChip machine='productProposal' status={info.getValue()} />,
        enableSorting: false,
        meta: { type: 'status', width: '170px', mobile: 'trailing' },
      }),
      column.accessor('duplicateScore', {
        header: t('admin.moderation.columns.duplicate'),
        cell: (info) => <DuplicateScoreChip score={info.getValue()} />,
        enableSorting: false,
        meta: { type: 'status', width: '110px' },
      }),
      column.accessor('salesCount', {
        header: t('admin.moderation.columns.sales'),
        cell: (info) => {
          const count = info.getValue();
          return <TextCell>{count ? t('admin.moderation.salesCount', { count }) : EMPTY_VALUE}</TextCell>;
        },
        enableSorting: false,
        meta: { width: '120px' },
      }),
      column.accessor('slaDueAt', {
        header: t('admin.moderation.columns.sla'),
        cell: (info) => <SlaValue chip dueAt={info.getValue()} open={isProposalOpen(info.row.original)} />,
        enableSorting: false,
        meta: { type: 'status', width: '160px' },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => (
          <ActionsCell
            actions={[{ label: t('admin.moderation.openProposal'), icon: ArrowUpRight, onSelect: () => onOpen(info.row.original) }]}
          />
        ),
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [onOpen, t]
  );
}
