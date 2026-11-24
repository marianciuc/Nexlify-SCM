import * as React from 'react';

import { DataPagination, type DataPaginationProps } from '@/components/data/DataPagination';
import { DataTable, type DataTableProps } from '@/components/data/DataTable';
import { FilterBar, type FilterBarProps } from '@/components/data/FilterBar';
import { PageHeader, type PageHeaderProps } from '@/components/layout/PageHeader';
import { cn } from '@/lib/utils';

export interface ListPageProps<TData> {
  /** PageHeader Type=List: title, one-line description, actions (max one primary). */
  header: Omit<PageHeaderProps, 'type'>;
  /** Segmented tabs / KPI strip between the header and the filters. */
  above?: React.ReactNode;
  /** FilterBar (search, facets, active chips, result count). */
  filters?: FilterBarProps;
  /** The DataTable (states L/E/X are DataTable's `loading` / `empty` / `error`). */
  table: DataTableProps<TData>;
  /** Server pagination under the rows (Pagination Full). */
  pagination?: DataPaginationProps;
  className?: string;
}

/** PAT-02 List page (25:1369): PageHeader + FilterBar + DataTable + Pagination. Composition only. */
export function ListPage<TData>({ header, above, filters, table, pagination, className }: ListPageProps<TData>) {
  return (
    <div data-slot='list-page' className={cn('flex min-w-0 flex-col gap-6', className)}>
      <PageHeader type='list' {...header} />
      {above}
      <div className='flex min-w-0 flex-col gap-4'>
        {filters ? <FilterBar {...filters} /> : null}
        <DataTable {...table} footer={table.footer ?? (pagination ? <DataPagination type='full' {...pagination} /> : undefined)} />
      </div>
    </div>
  );
}
