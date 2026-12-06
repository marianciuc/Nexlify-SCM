import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { CircleDot, Download, ExternalLink, Inbox, ListFilter, Lock, Pencil, Percent, Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useStockDocumentsQuery, type StockDocFormType, type StockDocStatus, type StockDocument } from '@/api/warehouse/documents';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote } from '@/components/feedback/Notice';
import { Money } from '@/components/money/Money';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu';
import { downloadCsv } from '@/lib/csv';
import { formatDate, formatMonth, formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { staticColumns } from '../shared/columns';
import { useWarehouseOptions } from '../shared/warehouse-options';

import { documentTarget, NEW_DOCUMENT_PATH, typeLabel, useDocTypeAccess } from './doc-meta';

const col = createColumnHelper<StockDocument>();
const TYPES = ['PZ', 'PZK', 'WZ', 'MM', 'RW', 'PW', 'INW'] as const;
const STATUSES: StockDocStatus[] = ['DRAFT', 'POSTED', 'CANCELLED'];
const NEW_TYPES: StockDocFormType[] = ['PZ', 'RW', 'PW', 'MM'];

const monthRange = (yearMonth: string) => {
  const [y, m] = yearMonth.split('-').map(Number);
  const last = new Date(Date.UTC(y!, m!, 0)).getUTCDate();
  return `01.${String(m).padStart(2, '0')}–${last}.${String(m).padStart(2, '0')}.${y}`;
};

/** SCR-306 Dokumenty magazynowe (84 SCR-306.01–.04). */
export function DocumentsListScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useStockDocumentsQuery();
  const [search, setSearch] = React.useState('');
  const [type, setType] = React.useState('');
  const [status, setStatus] = React.useState('');
  const { options: warehouseOptions, nameOf } = useWarehouseOptions();
  const mayWrite = useDocTypeAccess();
  const [warehouseChoice, setWarehouse] = React.useState<string | undefined>(undefined);
  // the first warehouse of the company until the user picks one (all of them when none is known yet)
  const warehouse = warehouseChoice ?? warehouseOptions[0]?.code ?? '';
  // `undefined` = newest month that has documents (Figma: the current accounting period).
  const [periodChoice, setPeriodChoice] = React.useState<string | undefined>(undefined);

  const rows = React.useMemo(() => query.data ?? [], [query.data]);
  const months = React.useMemo(
    () => [...new Set(rows.map(r => r.date.slice(0, 7)))].sort().reverse(),
    [rows]
  );
  const period = periodChoice ?? months[0] ?? '';
  const needle = search.trim().toLowerCase();
  const filtered = rows.filter(
    r =>
      (!type || r.type === type) &&
      (!status || r.status === status) &&
      (!warehouse || r.warehouseCode === warehouse || r.targetWarehouseCode === warehouse) &&
      (!period || r.date.startsWith(period)) &&
      (!needle ||
        (r.number ?? '').toLowerCase().includes(needle) ||
        r.counterparty.toLowerCase().includes(needle) ||
        r.lines.some(l => l.batchNo.toLowerCase().includes(needle)))
  );

  const open = (doc: StockDocument) => void navigate(documentTarget(doc));
  const numberOf = (doc: StockDocument) =>
    doc.number ?? t('warehouse.stockDocs.list.draftNumber', { type: doc.type });

  const exportCsv = () => {
    toast.info(t('warehouse.stockDocs.list.exporting'), { duration: 3000 });
    downloadCsv(
      `dokumenty-magazynowe-${period || 'wszystkie'}.csv`,
      [
        t('warehouse.stockDocs.list.columns.number'),
        t('warehouse.stockDocs.list.columns.type'),
        t('warehouse.stockDocs.list.columns.counterparty'),
        t('warehouse.stockDocs.list.columns.date'),
        t('warehouse.stockDocs.list.columns.lines'),
        t('warehouse.stockDocs.list.columns.value'),
        t('warehouse.stockDocs.list.columns.status'),
      ],
      filtered.map(d => [
        numberOf(d),
        typeLabel(d),
        d.counterparty,
        formatDate(d.date),
        d.lines.length,
        d.value.replace('.', ','),
        t(`warehouse.stockDocs.status.${d.status}`),
      ])
    );
  };

  const columns: DataTableColumn<StockDocument>[] = staticColumns([
    col.accessor(numberOf, {
      id: 'number',
      header: t('warehouse.stockDocs.list.columns.number'),
      meta: { type: 'mono', label: t('warehouse.stockDocs.list.columns.number'), width: '230px', mobile: 'title' },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.accessor(typeLabel, {
      id: 'type',
      header: t('warehouse.stockDocs.list.columns.type'),
      meta: { label: t('warehouse.stockDocs.list.columns.type'), width: '90px' },
    }),
    col.accessor('counterparty', {
      header: t('warehouse.stockDocs.list.columns.counterparty'),
      meta: { label: t('warehouse.stockDocs.list.columns.counterparty'), mobile: 'subtitle' },
      cell: info => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
    }),
    col.accessor('date', {
      header: t('warehouse.stockDocs.list.columns.date'),
      meta: { label: t('warehouse.stockDocs.list.columns.date'), width: '130px' },
      cell: info => formatDate(info.getValue()),
    }),
    col.accessor(d => d.lines.length, {
      id: 'lines',
      header: t('warehouse.stockDocs.list.columns.lines'),
      meta: { type: 'number', label: t('warehouse.stockDocs.list.columns.lines'), width: '90px' },
      cell: info => <NumberCell>{formatNumber(info.getValue())}</NumberCell>,
    }),
    col.accessor('value', {
      header: t('warehouse.stockDocs.list.columns.value'),
      meta: { type: 'number', label: t('warehouse.stockDocs.list.columns.value'), width: '140px', mobile: 'trailing' },
      cell: info => <Money amount={info.getValue()} showBasis={false} size='inherit' />,
    }),
    col.accessor('status', {
      header: t('warehouse.stockDocs.list.columns.status'),
      meta: { type: 'status', label: t('warehouse.stockDocs.list.columns.status'), width: '170px' },
      cell: info => (
        <StatusCell>
          <StatusChip machine='warehouseDocument' status={info.getValue()} />
        </StatusCell>
      ),
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => {
        const doc = row.original;
        return (
          <ActionsCell
            actions={[
              doc.status === 'DRAFT'
                ? { label: t('warehouse.stockDocs.list.actions.continue'), icon: Pencil, onSelect: () => open(doc) }
                : { label: t('warehouse.stockDocs.list.actions.open'), icon: ExternalLink, onSelect: () => open(doc) },
              ...(doc.type === 'PZ' && doc.status === 'POSTED'
                ? [
                    {
                      label: t('warehouse.stockDocs.list.correction'),
                      icon: Percent,
                      onSelect: () =>
                        void navigate({ to: NEW_DOCUMENT_PATH, search: { type: 'PZK', pz: doc.id } }),
                    },
                  ]
                : []),
            ]}
          />
        );
      },
    }),
  ]);

  const newTypes = NEW_TYPES.filter(mayWrite);

  const subtitle = [
    warehouse ? `${warehouse} · ${nameOf(warehouse)}` : t('warehouse.stockDocs.list.allWarehouses'),
    period ? formatMonth(period) : t('warehouse.stockDocs.list.allPeriods'),
  ].join(' · ');

  return (
    <div className='flex min-w-0 flex-col gap-6'>
    <ListPage<StockDocument>
      header={{
        title: t('warehouse.stockDocs.list.title'),
        subtitle,
        actions: (
          <>
            <Button variant='ghost' onClick={exportCsv} disabled={filtered.length === 0}>
              <Download aria-hidden />
              {t('warehouse.stockDocs.list.export')}
            </Button>
            {mayWrite('PZK') ? (
              <Link
                to={NEW_DOCUMENT_PATH}
                search={{ type: 'PZK' }}
                className={buttonVariants({ variant: 'outline' })}
              >
                <Percent aria-hidden />
                {t('warehouse.stockDocs.list.correction')}
              </Link>
            ) : null}
            {newTypes.length > 0 ? (
              <DropdownMenu>
                <DropdownMenuTrigger asChild>
                  <Button>
                    <Plus aria-hidden />
                    {t('warehouse.stockDocs.list.new')}
                  </Button>
                </DropdownMenuTrigger>
                <DropdownMenuContent align='end'>
                  {newTypes.map(newType => (
                    <DropdownMenuItem
                      key={newType}
                      onSelect={() => void navigate({ to: NEW_DOCUMENT_PATH, search: { type: newType } })}
                    >
                      {t(`warehouse.stockDocs.types.${newType}`)}
                    </DropdownMenuItem>
                  ))}
                </DropdownMenuContent>
              </DropdownMenu>
            ) : null}
          </>
        ),
      }}
      table={{
        label: t('warehouse.stockDocs.list.title'),
        columns,
        data: filtered,
        getRowId: r => r.id,
        loading: query.isLoading,
        error: query.isError ? { onRetry: () => void query.refetch() } : null,
        onRowClick: open,
        empty: <EmptyState size='page' icon={Inbox} title={t('warehouse.stockDocs.list.empty')} />,
        toolbar: table => (
          <FilterBar
            search={{
              value: search,
              onChange: setSearch,
              placeholder: t('warehouse.stockDocs.list.search'),
            }}
            filters={
              <>
                <FacetMenu
                  icon={CircleDot}
                  label={t('warehouse.stockDocs.list.filters.type')}
                  allLabel={t('warehouse.stockDocs.list.filters.all')}
                  options={TYPES.map(value => ({ value, label: t(`warehouse.stockDocs.types.${value}`) }))}
                  value={type}
                  onValueChange={setType}
                  renderTriggerLabel={option =>
                    t('warehouse.stockDocs.list.filters.typeValue', {
                      value: option ? option.value : t('warehouse.stockDocs.list.filters.allLower'),
                    })
                  }
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('warehouse.stockDocs.list.filters.status')}
                  allLabel={t('warehouse.stockDocs.list.filters.all')}
                  options={STATUSES.map(value => ({ value, label: t(`warehouse.stockDocs.status.${value}`) }))}
                  value={status}
                  onValueChange={setStatus}
                  renderTriggerLabel={option =>
                    t('warehouse.stockDocs.list.filters.statusValue', {
                      value: option ? option.label : t('warehouse.stockDocs.list.filters.allLower'),
                    })
                  }
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('warehouse.stockDocs.list.filters.warehouse')}
                  allLabel={t('warehouse.stockDocs.list.filters.all')}
                  options={warehouseOptions.map(w => ({
                    value: w.code,
                    label: `${w.code} · ${w.name}`,
                  }))}
                  value={warehouse}
                  onValueChange={setWarehouse}
                  renderTriggerLabel={option =>
                    t('warehouse.stockDocs.list.filters.warehouseValue', {
                      value: option ? option.value : t('warehouse.stockDocs.list.filters.allLower'),
                    })
                  }
                />
              </>
            }
            trailing={
              <>
                <FacetMenu
                  variant='ghost'
                  align='end'
                  icon={ListFilter}
                  label={t('warehouse.stockDocs.list.filters.period')}
                  allLabel={t('warehouse.stockDocs.list.allPeriods')}
                  options={months.map(value => ({ value, label: monthRange(value) }))}
                  value={period}
                  onValueChange={setPeriodChoice}
                  renderTriggerLabel={option =>
                    option ? option.label : t('warehouse.stockDocs.list.allPeriods')
                  }
                />
                <DataTableColumnsMenu table={table} />
              </>
            }
          />
        ),
      }}
    />
      {newTypes.length === 0 ? (
        <InfoNote icon={Lock} iconClassName='mt-0'>{t('warehouse.stockDocs.list.readOnlyRole')}</InfoNote>
      ) : null}
      <InfoNote icon={Lock} iconClassName='mt-0'>{t('warehouse.stockDocs.list.note')}</InfoNote>
    </div>
  );
}
