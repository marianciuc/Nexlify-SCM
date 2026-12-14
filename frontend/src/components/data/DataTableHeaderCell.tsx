import { ArrowDown, ArrowUp, ArrowUpDown } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { cn } from '@/lib/utils';

export type DataTableSort = 'none' | 'asc' | 'desc';

export interface DataTableHeaderCellProps {
  /** Column label (caption/strong, muted). */
  children: React.ReactNode;
  /** Figma Table/HeaderCell `Sort`. */
  sort?: DataTableSort;
  /** Figma Table/HeaderCell `Align` — numbers and amounts are right-aligned. */
  align?: 'left' | 'right';
  /** Renders a button cycling none → asc → desc. Without it the label is static. */
  onSort?: (event: React.MouseEvent<HTMLButtonElement>) => void;
  /** Plain-text column name for the sort button's accessible label. */
  label?: string;
  className?: string;
}

const SORT_ICON = { none: ArrowUpDown, asc: ArrowUp, desc: ArrowDown } as const;

/**
 * Content of a column header (Figma Table/HeaderCell 13:871). The surrounding `<th>` sets `aria-sort`;
 * the sort icon sits after the label for left alignment and before it for right alignment.
 */
export function DataTableHeaderCell({
  children,
  sort = 'none',
  align = 'left',
  onSort,
  label,
  className,
}: DataTableHeaderCellProps) {
  const { t } = useTranslation();
  const Icon = SORT_ICON[sort];
  const icon = onSort ? (
    <Icon
      aria-hidden
      className={cn('size-3 shrink-0', sort === 'none' ? 'text-muted-foreground' : 'text-foreground')}
    />
  ) : null;
  const content = (
    <>
      {align === 'right' && icon}
      <span className='truncate'>{children}</span>
      {align === 'left' && icon}
    </>
  );
  const base = cn(
    'type-label inline-flex max-w-full items-center gap-1 text-muted-foreground',
    align === 'right' && 'justify-end',
    className
  );
  if (!onSort) return <span className={base}>{content}</span>;
  return (
    <button
      type='button'
      onClick={onSort}
      aria-label={label ? t('components.dataTable.sortBy', { column: label }) : undefined}
      className={cn(
        base,
        '-mx-1 cursor-pointer rounded-sm px-1 py-0.5 transition-colors duration-[140ms] hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring'
      )}
    >
      {content}
    </button>
  );
}
DataTableHeaderCell.displayName = 'DataTableHeaderCell';
