import { createColumnHelper } from '@tanstack/react-table';
import { ArrowUpRight } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isKybCaseOpen, kybScore, kybTierOf, type KybCase } from '@/api/platform';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, TextCell } from '@/components/data/DataTableCells';
import { formatDateTime, formatNip } from '@/lib/format';

import { SlaValue, slaInfo } from '../common/sla';

import { KybCaseStatusChip, KybTierBadge } from './KybBadges';

/** URL state of SCR-711 (FilterBar: "Stan w URL"). */
export interface KybQueueSearch {
  q?: string;
  risk?: string;
  status?: string;
  type?: string;
  cap?: string;
  sort?: 'sla' | 'submitted';
}

const str = (v: unknown) => (typeof v === 'string' && v ? v : undefined);

export function parseKybQueueSearch(search: Record<string, unknown>): KybQueueSearch {
  return {
    q: str(search.q),
    risk: str(search.risk),
    status: str(search.status),
    type: str(search.type),
    cap: str(search.cap),
    sort: search.sort === 'submitted' ? 'submitted' : undefined,
  };
}

/** Status facet values: `kyb` machine codes + the two queue states. */
export const KYB_STATUS_FILTERS = ['PENDING', 'BLOCKING', 'NEEDS_INFO', 'REVERIFICATION_DUE', 'VERIFIED', 'REJECTED'] as const;

function statusKey(c: KybCase): string {
  if (c.blockingFlag && isKybCaseOpen(c)) return 'BLOCKING';
  return c.status;
}

/** Filter + sort (open cases by remaining SLA first, closed ones last). */
export function filterKybCases(cases: KybCase[], search: KybQueueSearch): KybCase[] {
  const q = search.q?.trim().toLowerCase();
  const digits = q?.replace(/\D/g, '');
  const rows = cases.filter((c) => {
    if (q && !c.companyName.toLowerCase().includes(q) && !(digits && c.nip.includes(digits))) return false;
    if (search.risk && kybTierOf(kybScore(c)) !== search.risk) return false;
    if (search.status && statusKey(c) !== search.status) return false;
    if (search.type && c.type !== search.type) return false;
    if (search.cap && !c.requestedCapabilities.includes(search.cap as KybCase['requestedCapabilities'][number])) return false;
    return true;
  });
  return rows.sort((a, b) => {
    if (search.sort === 'submitted') return b.submittedAt.localeCompare(a.submittedAt);
    const openA = isKybCaseOpen(a) ? 0 : 1;
    const openB = isKybCaseOpen(b) ? 0 : 1;
    if (openA !== openB) return openA - openB;
    return a.slaDueAt.localeCompare(b.slaDueAt);
  });
}

const capabilitiesText = (c: KybCase) => c.requestedCapabilities.join(' · ');

const column = createColumnHelper<KybCase>();

export function useKybColumns(onOpen: (c: KybCase) => void): DataTableColumn<KybCase>[] {
  const { t } = useTranslation();
  return React.useMemo(
    () => [
      column.accessor('companyName', {
        header: t('admin.verification.columns.company'),
        cell: (info) => <TextCell className='type-body-strong'>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title' },
      }),
      column.accessor('nip', {
        header: t('admin.verification.columns.nip'),
        cell: (info) => <MonoCell>{formatNip(info.getValue())}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '136px', mobile: 'subtitle' },
      }),
      column.display({
        id: 'capabilities',
        header: t('admin.verification.columns.capabilities'),
        cell: (info) => <TextCell>{capabilitiesText(info.row.original)}</TextCell>,
        enableSorting: false,
        meta: { width: '104px', label: t('admin.verification.columns.capabilities') },
      }),
      column.display({
        id: 'risk',
        header: t('admin.verification.columns.risk'),
        cell: (info) => <KybTierBadge kybCase={info.row.original} />,
        enableSorting: false,
        meta: { type: 'status', width: '148px', label: t('admin.verification.columns.risk') },
      }),
      column.accessor('type', {
        header: t('admin.verification.columns.type'),
        cell: (info) => <TextCell className='whitespace-normal'>{t(`admin.verification.type.${info.getValue()}`)}</TextCell>,
        enableSorting: false,
        meta: { width: '164px' },
      }),
      column.display({
        id: 'status',
        header: t('admin.verification.columns.status'),
        cell: (info) => <KybCaseStatusChip kybCase={info.row.original} />,
        enableSorting: false,
        meta: { type: 'status', width: '220px', mobile: 'trailing', label: t('admin.verification.columns.status') },
      }),
      column.accessor('slaDueAt', {
        header: t('admin.verification.columns.sla'),
        cell: (info) => (
          <TextCell>
            <SlaValue dueAt={info.getValue()} open={isKybCaseOpen(info.row.original)} />
          </TextCell>
        ),
        enableSorting: false,
        meta: { width: '132px' },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => (
          <ActionsCell
            actions={[{ label: t('admin.verification.openCase'), icon: ArrowUpRight, onSelect: () => onOpen(info.row.original) }]}
          />
        ),
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [onOpen, t]
  );
}

/** CSV rows of the filtered queue ("Eksportuj CSV"). */
export function kybCsv(t: ReturnType<typeof useTranslation>['t'], cases: KybCase[]) {
  const header = [
    t('admin.verification.columns.company'),
    t('admin.verification.columns.nip'),
    t('admin.verification.columns.capabilities'),
    t('admin.verification.columns.risk'),
    t('admin.verification.columns.type'),
    t('admin.verification.columns.status'),
    t('admin.verification.columns.submitted'),
    t('admin.verification.columns.sla'),
  ];
  const rows = cases.map((c) => [
    c.companyName,
    formatNip(c.nip),
    capabilitiesText(c),
    kybScore(c),
    t(`admin.verification.type.${c.type}`),
    c.status,
    formatDateTime(c.submittedAt),
    isKybCaseOpen(c) ? slaInfo(t, c.slaDueAt).text : '',
  ]);
  return { header, rows };
}
