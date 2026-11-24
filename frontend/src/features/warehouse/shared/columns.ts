import type { DataTableColumn } from '@/components/data/data-table-types';

/** Figma warehouse tables have no sortable headers (Table/HeaderCell `sortable=false`). */
export function staticColumns<TData>(columns: DataTableColumn<TData>[]): DataTableColumn<TData>[] {
  return columns.map(column => ({ ...column, enableSorting: false }));
}
