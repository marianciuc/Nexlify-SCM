import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { CircleDot, Download, ListFilter } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useAuditEntriesQuery } from '@/api/platform/admin-ops-queries';
import type { AuditEntry } from '@/api/platform/admin-ops-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { MonoCell, TextCell } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { downloadCsv } from '@/lib/csv';
import { EMPTY_VALUE, formatDateTime } from '@/lib/format';
import { ListPage } from '@/patterns';

import { AUDIT_PERIODS, DEFAULT_AUDIT_PERIOD, actionDomain, filterAuditEntries, type AuditSearch } from './audit-filters';

const column = createColumnHelper<AuditEntry>();
const PAGE_SIZE_DEFAULT = 20;

/** `21.11.2026, 09:14:02` — the audit log needs seconds. */
const formatAuditTime = (iso: string) =>
  `${formatDateTime(iso)}:${String(new Date(iso).getSeconds()).padStart(2, '0')}`;

/** SCR-725 Dziennik audytu (Figma 111:7618, E1 132:62582): immutable log, filters in the URL, CSV export. */
export function AuditLogScreen({ search }: { search: AuditSearch }) {
  const { t } = useTranslation();
  const navigate = useNavigate({ from: '/admin/audit' });
  const query = useAuditEntriesQuery();
  const [page, setPage] = React.useState(1);
  const [pageSize, setPageSize] = React.useState(PAGE_SIZE_DEFAULT);

  const setSearch = React.useCallback(
    (patch: Partial<AuditSearch>) => {
      setPage(1);
      void navigate({ search: (prev: AuditSearch) => ({ ...prev, ...patch }), replace: true });
    },
    [navigate]
  );

  const all = React.useMemo(() => query.data ?? [], [query.data]);
  const rows = React.useMemo(() => filterAuditEntries(all, search), [all, search]);
  const pageRows = rows.slice((page - 1) * pageSize, page * pageSize);
  const filtered = Boolean(search.q || search.period || search.user || search.role || search.action);

  const users = React.useMemo(() => [...new Set(all.map((e) => e.actor))].sort((a, b) => a.localeCompare(b, 'pl')), [all]);
  const roles = React.useMemo(() => [...new Set(all.map((e) => e.role ?? 'system'))].sort(), [all]);
  const domains = React.useMemo(() => [...new Set(all.map((e) => actionDomain(e.action)))].sort(), [all]);

  const columns = React.useMemo<DataTableColumn<AuditEntry>[]>(
    () => [
      column.accessor('at', {
        header: t('admin.audit.columns.at'),
        cell: (info) => <TextCell className='tabular-nums'>{formatAuditTime(info.getValue())}</TextCell>,
        enableSorting: false,
        meta: { width: '170px', mobile: 'subtitle', label: t('admin.audit.columns.at') },
      }),
      column.accessor('actor', {
        header: t('admin.audit.columns.actor'),
        cell: (info) => <TextCell>{info.getValue() === 'system' ? t('admin.audit.system') : info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '150px', label: t('admin.audit.columns.actor') },
      }),
      column.accessor('role', {
        header: t('admin.audit.columns.role'),
        cell: (info) => <TextCell>{info.getValue() ?? EMPTY_VALUE}</TextCell>,
        enableSorting: false,
        meta: { width: '70px', label: t('admin.audit.columns.role') },
      }),
      column.accessor('action', {
        header: t('admin.audit.columns.action'),
        cell: (info) => <MonoCell>{info.getValue()}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', mobile: 'title', label: t('admin.audit.columns.action') },
      }),
      column.accessor('object', {
        header: t('admin.audit.columns.object'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '170px', label: t('admin.audit.columns.object') },
      }),
      column.accessor('correlationId', {
        header: t('admin.audit.columns.correlationId'),
        cell: (info) => <MonoCell>{info.getValue()}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '140px', mobile: 'trailing', label: t('admin.audit.columns.correlationId') },
      }),
    ],
    [t]
  );

  const exportCsv = () => {
    toast.info(t('admin.audit.downloading'), { duration: 3000 });
    downloadCsv(
      t('admin.audit.csvFile'),
      [
        t('admin.audit.columns.at'),
        t('admin.audit.columns.actor'),
        t('admin.audit.columns.role'),
        t('admin.audit.columns.action'),
        t('admin.audit.columns.object'),
        t('admin.audit.columns.correlationId'),
      ],
      rows.map((e) => [e.at, e.actor, e.role ?? '', e.action, e.object, e.correlationId])
    );
  };

  const facetTrigger = (label: string) => (o: { label: React.ReactNode } | undefined) => (o ? `${label}: ${String(o.label)}` : label);
  const roleLabel = (role: string) => (role === 'system' ? t('admin.audit.system') : `${role} · ${t(`admin.roles.roleNames.${role}`)}`);

  return (
    <ListPage
      header={{
        title: t('admin.audit.title'),
        subtitle: t('admin.audit.subtitle'),
        actions: (
          <Button variant='outline' disabled={rows.length === 0} onClick={exportCsv}>
            <Download aria-hidden />
            {t('admin.audit.export')}
          </Button>
        ),
      }}
      table={{
        label: t('admin.audit.tableLabel'),
        columns,
        data: pageRows,
        getRowId: (row) => row.id,
        loading: query.isLoading,
        error: query.isError ? { title: t('admin.audit.loadError'), onRetry: () => void query.refetch() } : null,
        empty: filtered ? (
          <EmptyState
            size='inline'
            title={t('admin.audit.empty.filteredTitle')}
            description={t('admin.audit.empty.filteredDescription')}
            actions={
              <Button
                variant='outline'
                size='sm'
                onClick={() => setSearch({ q: undefined, period: undefined, user: undefined, role: undefined, action: undefined })}
              >
                {t('admin.platform.clearFilters')}
              </Button>
            }
          />
        ) : (
          <EmptyState size='inline' title={t('admin.audit.empty.title')} />
        ),
        toolbar: (table) => (
          <FilterBar
            search={{ value: search.q ?? '', onChange: (q) => setSearch({ q: q || undefined }), placeholder: t('admin.audit.searchPlaceholder') }}
            filters={
              <>
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.audit.filters.period')}
                  renderTriggerLabel={facetTrigger(t('admin.audit.filters.period'))}
                  options={AUDIT_PERIODS.map((p) => ({ value: p, label: t(`admin.audit.period.${p}`) }))}
                  value={search.period ?? DEFAULT_AUDIT_PERIOD}
                  onValueChange={(period) => setSearch({ period: period && period !== DEFAULT_AUDIT_PERIOD ? (period as AuditSearch['period']) : undefined })}
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.audit.filters.user')}
                  renderTriggerLabel={facetTrigger(t('admin.audit.filters.user'))}
                  allLabel={t('admin.audit.filters.all')}
                  options={users.map((u) => ({ value: u, label: u === 'system' ? t('admin.audit.system') : u }))}
                  value={search.user ?? ''}
                  onValueChange={(user) => setSearch({ user: user || undefined })}
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.audit.filters.role')}
                  renderTriggerLabel={facetTrigger(t('admin.audit.filters.role'))}
                  allLabel={t('admin.audit.filters.all')}
                  options={roles.map((r) => ({ value: r, label: roleLabel(r) }))}
                  value={search.role ?? ''}
                  onValueChange={(role) => setSearch({ role: role || undefined })}
                />
              </>
            }
            trailing={
              <>
                <FacetMenu
                  variant='ghost'
                  align='end'
                  icon={ListFilter}
                  label={t('admin.audit.filters.action')}
                  renderTriggerLabel={facetTrigger(t('admin.audit.filters.action'))}
                  allLabel={t('admin.audit.filters.all')}
                  options={domains.map((d) => ({ value: d, label: t(`admin.audit.domains.${d}`, { defaultValue: d }) }))}
                  value={search.action ?? ''}
                  onValueChange={(action) => setSearch({ action: action || undefined })}
                />
                <DataTableColumnsMenu table={table} />
              </>
            }
          />
        ),
      }}
      pagination={
        rows.length > pageSize
          ? {
              page,
              pageSize,
              total: rows.length,
              onPageChange: setPage,
              onPageSizeChange: (size) => {
                setPageSize(size);
                setPage(1);
              },
              itemLabel: t('admin.audit.itemLabel'),
            }
          : undefined
      }
    />
  );
}
