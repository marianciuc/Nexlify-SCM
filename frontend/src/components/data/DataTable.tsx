import {
  flexRender,
  getCoreRowModel,
  getSortedRowModel,
  useReactTable,
  type Cell,
  type Column,
  type Header,
  type OnChangeFn,
  type Row,
  type RowSelectionState,
  type SortingState,
  type Table as TanstackTable,
  type VisibilityState,
} from '@tanstack/react-table';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { EmptyState } from '@/components/feedback/EmptyState';
import { ErrorState } from '@/components/feedback/ErrorState';
import { Card } from '@/components/ui/card';
import { Skeleton } from '@/components/ui/skeleton';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { cn } from '@/lib/utils';

import type { DataTableColumn, DataTableDensity } from './data-table-types';
import { CheckboxCell } from './DataTableCells';
import { DataTableColumnsMenu } from './DataTableColumnsMenu';
import { DataTableHeaderCell } from './DataTableHeaderCell';

export interface DataTableErrorInfo {
  correlationId?: string | null;
  onRetry?: () => void;
  title?: React.ReactNode;
  description?: React.ReactNode;
}

export interface DataTableProps<TData> {
  columns: DataTableColumn<TData>[];
  data: TData[];
  /** Stable row id (defaults to the row index). Needed for selection that survives refetches. */
  getRowId?: (row: TData, index: number) => string;
  /** Figma Table/Cell `Density`: comfortable 40 px (default) / compact 32 px. */
  density?: DataTableDensity;
  /** Adds the checkbox column with "select all" (indeterminate when partial). */
  selectable?: boolean;
  rowSelection?: RowSelectionState;
  onRowSelectionChange?: (selection: RowSelectionState) => void;
  /** Controlled sorting. Omit for client-side sorting with internal state. */
  sorting?: SortingState;
  onSortingChange?: (sorting: SortingState) => void;
  /** Server-side sorting: rows are rendered in the given order, the header only reports the change. */
  manualSorting?: boolean;
  columnVisibility?: VisibilityState;
  onColumnVisibilityChange?: (visibility: VisibilityState) => void;
  /** Header stays visible while scrolling; pair with `maxHeight` to scroll inside the table. */
  stickyHeader?: boolean;
  /** CSS max-height of the scroll area, e.g. `480px` or `60vh`. */
  maxHeight?: string;
  /** Renders skeleton rows (Figma Table/Row State=Loading). */
  loading?: boolean;
  loadingRows?: number;
  /** Error replaces the body with an inline ErrorState (header stays). `true` = default copy. */
  error?: boolean | DataTableErrorInfo | null;
  /** Content for zero rows; defaults to an inline EmptyState. */
  empty?: React.ReactNode;
  /** Whole row is clickable (opens details); actions/checkboxes inside the row do not trigger it. */
  onRowClick?: (row: TData) => void;
  /** Accessible name of the table. */
  label: string;
  /** Above the table, receives the table instance (FilterBar + DataTableColumnsMenu). */
  toolbar?: (table: TanstackTable<TData>) => React.ReactNode;
  /** Shortcut: show the "Kolumny" menu in a right-aligned toolbar (ignored when `toolbar` is given). */
  showColumnsMenu?: boolean;
  /** Below the rows inside the card (DataPagination). */
  footer?: React.ReactNode;
  /** Custom mobile card; by default a card is generated from the columns' `meta.mobile`. */
  renderMobileCard?: (row: Row<TData>) => React.ReactNode;
  /**
   * Expanded detail under a row (e.g. batches of a stock row, 84 SCR-302.01). Return `null` for collapsed
   * rows; the content spans all columns (desktop) or follows the card (mobile).
   */
  renderSubRow?: (row: Row<TData>) => React.ReactNode;
  /** `card` (default) wraps the table in a bordered card; `plain` for tables already inside a Section. */
  variant?: 'card' | 'plain';
  className?: string;
}

const SELECT_COLUMN_ID = '__select';

function alignOf<TData>(column: Column<TData, unknown>): 'left' | 'right' {
  const meta = column.columnDef.meta;
  if (meta?.align) return meta.align;
  return meta?.type === 'number' || meta?.type === 'actions' ? 'right' : 'left';
}

function headerLabel<TData>(header: Header<TData, unknown>): string | undefined {
  const meta = header.column.columnDef.meta;
  if (meta?.label) return meta.label;
  return typeof header.column.columnDef.header === 'string' ? header.column.columnDef.header : undefined;
}

function cellLabel<TData>(cell: Cell<TData, unknown>): string {
  const def = cell.column.columnDef;
  return def.meta?.label ?? (typeof def.header === 'string' ? def.header : cell.column.id);
}

function isInteractiveTarget(target: EventTarget | null, row: HTMLElement): boolean {
  if (!(target instanceof Element)) return false;
  const hit = target.closest('a,button,input,select,textarea,label,[role="checkbox"],[role="menuitem"],[data-row-interactive]');
  return hit !== null && row.contains(hit) && hit !== row;
}

function useControllable<T>(value: T | undefined, onChange: ((v: T) => void) | undefined, initial: T) {
  const [inner, setInner] = React.useState<T>(initial);
  const current = value ?? inner;
  const set: OnChangeFn<T> = (updater) => {
    const next = typeof updater === 'function' ? (updater as (old: T) => T)(current) : updater;
    if (value === undefined) setInner(next);
    onChange?.(next);
  };
  return [current, set] as const;
}

/**
 * The one table of the app (Figma Table/HeaderCell, Table/Cell, Table/Row; PAT-02 list page).
 * TanStack Table v8 on top of `ui/table`; below `md` it renders a card list instead.
 */
export function DataTable<TData>({
  columns,
  data,
  getRowId,
  density = 'comfortable',
  selectable = false,
  rowSelection: rowSelectionProp,
  onRowSelectionChange,
  sorting: sortingProp,
  onSortingChange,
  manualSorting = false,
  columnVisibility: visibilityProp,
  onColumnVisibilityChange,
  stickyHeader = true,
  maxHeight,
  loading = false,
  loadingRows = 5,
  error,
  empty,
  onRowClick,
  label,
  toolbar,
  showColumnsMenu = false,
  footer,
  renderMobileCard,
  renderSubRow,
  variant = 'card',
  className,
}: DataTableProps<TData>) {
  const { t } = useTranslation();
  const [sorting, setSorting] = useControllable<SortingState>(sortingProp, onSortingChange, []);
  const [rowSelection, setRowSelection] = useControllable<RowSelectionState>(rowSelectionProp, onRowSelectionChange, {});
  const [columnVisibility, setColumnVisibility] = useControllable<VisibilityState>(
    visibilityProp,
    onColumnVisibilityChange,
    {}
  );

  const allColumns = React.useMemo<DataTableColumn<TData>[]>(() => {
    if (!selectable) return columns;
    const selectColumn: DataTableColumn<TData> = {
      id: SELECT_COLUMN_ID,
      enableSorting: false,
      enableHiding: false,
      meta: { type: 'checkbox', width: '44px', mobile: 'hidden' },
      header: ({ table }) => (
        <CheckboxCell
          checked={table.getIsAllRowsSelected() ? true : table.getIsSomeRowsSelected() ? 'indeterminate' : false}
          onCheckedChange={(value) => table.toggleAllRowsSelected(value)}
          label={t('components.dataTable.selectAll')}
        />
      ),
      cell: ({ row }) => (
        <CheckboxCell
          checked={row.getIsSelected()}
          disabled={!row.getCanSelect()}
          onCheckedChange={(value) => row.toggleSelected(value)}
          label={t('components.dataTable.selectRow')}
        />
      ),
    };
    return [selectColumn, ...columns];
  }, [columns, selectable, t]);

  const table = useReactTable<TData>({
    data,
    columns: allColumns,
    getRowId,
    state: { sorting, rowSelection, columnVisibility },
    onSortingChange: setSorting,
    onRowSelectionChange: setRowSelection,
    onColumnVisibilityChange: setColumnVisibility,
    enableRowSelection: selectable,
    manualSorting,
    // Figma Table/HeaderCell: none → ascending → descending, also for numeric columns.
    sortDescFirst: false,
    getCoreRowModel: getCoreRowModel(),
    getSortedRowModel: manualSorting ? undefined : getSortedRowModel(),
  });

  const rows = table.getRowModel().rows;
  const visibleColumns = table.getVisibleLeafColumns();
  const errorInfo: DataTableErrorInfo | null = error ? (error === true ? {} : error) : null;
  const rowHeight = density === 'compact' ? 'h-8' : 'h-10';

  const stateNode = errorInfo ? (
    <ErrorState
      size='inline'
      type='error'
      correlationId={errorInfo.correlationId}
      onRetry={errorInfo.onRetry}
      title={errorInfo.title}
      description={errorInfo.description}
    />
  ) : !loading && rows.length === 0 ? (
    (empty ?? (
      <EmptyState
        size='inline'
        title={t('components.dataTable.emptyTitle')}
        description={t('components.dataTable.emptyText')}
      />
    ))
  ) : null;

  const handleRowClick = (row: Row<TData>) => (event: React.MouseEvent<HTMLElement>) => {
    if (!onRowClick || isInteractiveTarget(event.target, event.currentTarget)) return;
    onRowClick(row.original);
  };
  const handleRowKey = (row: Row<TData>) => (event: React.KeyboardEvent<HTMLElement>) => {
    if (!onRowClick || event.target !== event.currentTarget) return;
    if (event.key === 'Enter' || event.key === ' ') {
      event.preventDefault();
      onRowClick(row.original);
    }
  };

  const toolbarNode = toolbar
    ? toolbar(table)
    : showColumnsMenu && (
        <div className='flex justify-end'>
          <DataTableColumnsMenu table={table} />
        </div>
      );

  const desktop = (
    <Table
      aria-label={label}
      aria-busy={loading || undefined}
      containerClassName={cn(maxHeight && 'max-h-(--dt-max-h) overflow-auto')}
    >
      <TableHeader className={cn(stickyHeader && 'sticky top-0 z-10', 'bg-muted [&_tr]:border-b [&_tr]:border-border')}>
        {table.getHeaderGroups().map((group) => (
          <TableRow key={group.id} className='hover:bg-transparent'>
            {group.headers.map((header) => {
              const align = alignOf(header.column);
              const canSort = header.column.getCanSort();
              const sorted = header.column.getIsSorted();
              const meta = header.column.columnDef.meta;
              return (
                <TableHead
                  key={header.id}
                  scope='col'
                  aria-sort={canSort ? (sorted === 'asc' ? 'ascending' : sorted === 'desc' ? 'descending' : 'none') : undefined}
                  style={meta?.width ? { width: meta.width } : undefined}
                  className={cn(
                    'h-9 bg-muted px-3',
                    align === 'right' && 'text-right',
                    meta?.type === 'checkbox' && 'pr-0',
                    meta?.headerClassName
                  )}
                >
                  {header.isPlaceholder ? null : meta?.type === 'checkbox' ? (
                    flexRender(header.column.columnDef.header, header.getContext())
                  ) : (
                    <DataTableHeaderCell
                      align={align}
                      sort={sorted === false ? 'none' : sorted}
                      label={headerLabel(header)}
                      onSort={canSort ? header.column.getToggleSortingHandler() : undefined}
                    >
                      {flexRender(header.column.columnDef.header, header.getContext())}
                    </DataTableHeaderCell>
                  )}
                </TableHead>
              );
            })}
          </TableRow>
        ))}
      </TableHeader>
      <TableBody>
        {loading
          ? Array.from({ length: loadingRows }, (_, i) => (
              <TableRow key={`skeleton-${i}`} className='hover:bg-transparent' aria-hidden>
                {visibleColumns.map((column) => (
                  <TableCell key={column.id} className={cn(rowHeight, 'px-3 py-0')}>
                    <Skeleton
                      className={cn(
                        'h-3 rounded-sm bg-muted',
                        column.columnDef.meta?.type === 'checkbox'
                          ? 'size-3'
                          : column.columnDef.meta?.type === 'actions'
                            ? 'ml-auto w-4'
                            : alignOf(column) === 'right'
                              ? 'ml-auto w-20'
                              : 'w-3/4 max-w-[220px]'
                      )}
                    />
                  </TableCell>
                ))}
              </TableRow>
            ))
          : stateNode
            ? (
                <TableRow className='hover:bg-transparent'>
                  <TableCell colSpan={visibleColumns.length} className='whitespace-normal p-0'>
                    {stateNode}
                  </TableCell>
                </TableRow>
              )
            : rows.map((row) => {
                const subRow = renderSubRow?.(row) ?? null;
                return (
                <React.Fragment key={row.id}>
                <TableRow
                  data-state={row.getIsSelected() ? 'selected' : undefined}
                  aria-selected={selectable ? row.getIsSelected() : undefined}
                  tabIndex={onRowClick ? 0 : undefined}
                  onClick={onRowClick ? handleRowClick(row) : undefined}
                  onKeyDown={onRowClick ? handleRowKey(row) : undefined}
                  className={cn(
                    'transition-colors duration-[140ms] hover:bg-accent/40 data-[state=selected]:bg-accent data-[state=selected]:hover:bg-accent',
                    onRowClick && 'cursor-pointer focus-visible:bg-accent/40 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring'
                  )}
                >
                  {row.getVisibleCells().map((cell) => {
                    const meta = cell.column.columnDef.meta;
                    return (
                      <TableCell
                        key={cell.id}
                        className={cn(
                          rowHeight,
                          'px-3 py-0',
                          alignOf(cell.column) === 'right' && 'text-right',
                          meta?.type === 'number' && 'font-mono text-[0.8125rem] tabular-nums [font-variant-numeric:tabular-nums_slashed-zero]',
                          meta?.type === 'mono' && 'type-mono',
                          meta?.type === 'checkbox' && 'pr-0',
                          meta?.cellClassName
                        )}
                      >
                        {flexRender(cell.column.columnDef.cell, cell.getContext())}
                      </TableCell>
                    );
                  })}
                </TableRow>
                {subRow !== null ? (
                  <TableRow data-slot='data-table-subrow' className='bg-muted/50 hover:bg-muted/50'>
                    <TableCell colSpan={visibleColumns.length} className='whitespace-normal px-3 py-3'>
                      {subRow}
                    </TableCell>
                  </TableRow>
                ) : null}
                </React.Fragment>
                );
              })}
      </TableBody>
    </Table>
  );

  const mobile = (
    <div className='flex flex-col gap-3'>
      {loading ? (
        Array.from({ length: Math.min(loadingRows, 3) }, (_, i) => (
          <Card key={i} aria-hidden className='gap-2 rounded-lg p-4'>
            <Skeleton className='h-3 w-1/2 rounded-sm bg-muted' />
            <Skeleton className='h-3 w-3/4 rounded-sm bg-muted' />
            <Skeleton className='h-3 w-1/3 rounded-sm bg-muted' />
          </Card>
        ))
      ) : stateNode ? (
        <Card className='rounded-lg'>{stateNode}</Card>
      ) : (
        <ul aria-label={label} className='flex flex-col gap-3'>
          {rows.map((row) => (
            <li key={row.id}>
              {renderMobileCard ? (
                renderMobileCard(row)
              ) : (
                <DataTableMobileCard
                  row={row}
                  selectable={selectable}
                  selectLabel={t('components.dataTable.selectRow')}
                  onClick={onRowClick ? handleRowClick(row) : undefined}
                  onKeyDown={onRowClick ? handleRowKey(row) : undefined}
                />
              )}
              {renderSubRow?.(row) ?? null}
            </li>
          ))}
        </ul>
      )}
    </div>
  );

  return (
    <div data-slot='data-table' data-density={density} className={cn('flex flex-col gap-3', className)}>
      {toolbarNode}
      <div className='hidden md:block'>
        <div
          className={cn(variant === 'card' && 'overflow-hidden rounded-lg border border-border bg-card')}
          style={maxHeight ? ({ '--dt-max-h': maxHeight } as React.CSSProperties) : undefined}
        >
          {desktop}
          {footer && <div className={cn(variant === 'card' && 'border-t border-border px-4 py-2.5')}>{footer}</div>}
        </div>
      </div>
      <div className='md:hidden'>
        {mobile}
        {footer && <div className='pt-3'>{footer}</div>}
      </div>
    </div>
  );
}
DataTable.displayName = 'DataTable';

interface DataTableMobileCardProps<TData> {
  row: Row<TData>;
  selectable: boolean;
  selectLabel: string;
  onClick?: (event: React.MouseEvent<HTMLElement>) => void;
  onKeyDown?: (event: React.KeyboardEvent<HTMLElement>) => void;
}

/** Auto card for one row below `md`: title / subtitle / trailing (status) / label–value fields / actions. */
function DataTableMobileCard<TData>({ row, selectable, selectLabel, onClick, onKeyDown }: DataTableMobileCardProps<TData>) {
  const cells = row.getVisibleCells().filter((cell) => cell.column.id !== SELECT_COLUMN_ID);
  const slot = (cell: Cell<TData, unknown>) => cell.column.columnDef.meta?.mobile;
  const type = (cell: Cell<TData, unknown>) => cell.column.columnDef.meta?.type;
  const actions = cells.find((c) => type(c) === 'actions');
  const titleCell = cells.find((c) => slot(c) === 'title') ?? cells.find((c) => type(c) !== 'actions' && slot(c) !== 'hidden');
  const subtitle = cells.find((c) => slot(c) === 'subtitle');
  const trailing = cells.find((c) => slot(c) === 'trailing') ?? cells.find((c) => type(c) === 'status' && !slot(c));
  const used = new Set(
    [actions, titleCell, subtitle, trailing].flatMap((c) => (c ? [c.id] : []))
  );
  const fields = cells.filter((c) => !used.has(c.id) && slot(c) !== 'hidden');
  const render = (cell: Cell<TData, unknown>) => flexRender(cell.column.columnDef.cell, cell.getContext());

  return (
    <Card
      interactive={Boolean(onClick)}
      selected={row.getIsSelected()}
      tabIndex={onClick ? 0 : undefined}
      onClick={onClick}
      onKeyDown={onKeyDown}
      className='gap-3 rounded-lg p-4'
    >
      <div className='flex items-start gap-3'>
        {selectable && (
          <span className='pt-0.5'>
            <CheckboxCell
              checked={row.getIsSelected()}
              onCheckedChange={(value) => row.toggleSelected(value)}
              label={selectLabel}
            />
          </span>
        )}
        <div className='flex min-w-0 flex-1 flex-col gap-0.5'>
          {titleCell && (
            <div className={cn('type-body-strong min-w-0 truncate', type(titleCell) === 'mono' && 'type-mono-strong')}>
              {render(titleCell)}
            </div>
          )}
          {subtitle && <div className='type-caption min-w-0 truncate text-muted-foreground'>{render(subtitle)}</div>}
        </div>
        {trailing && <div className='shrink-0'>{render(trailing)}</div>}
        {actions && <div className='-my-1 -mr-1 shrink-0'>{render(actions)}</div>}
      </div>
      {fields.length > 0 && (
        <dl className='grid grid-cols-[auto_1fr] gap-x-4 gap-y-1'>
          {fields.map((cell) => (
            <React.Fragment key={cell.id}>
              <dt className='type-label self-center text-muted-foreground'>{cellLabel(cell)}</dt>
              <dd className={cn('type-body min-w-0 text-right', type(cell) === 'number' && 'type-mono', type(cell) === 'mono' && 'type-mono')}>
                {render(cell)}
              </dd>
            </React.Fragment>
          ))}
        </dl>
      )}
    </Card>
  );
}
