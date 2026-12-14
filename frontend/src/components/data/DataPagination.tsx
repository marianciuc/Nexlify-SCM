import { ChevronLeft, ChevronRight } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { Pagination, PaginationContent, PaginationItem } from '@/components/ui/pagination';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';

export type DataPaginationType = 'simple' | 'full';

export interface DataPaginationProps {
  /** 1-based current page. */
  page: number;
  pageSize: number;
  /** Total number of items on the server. */
  total: number;
  onPageChange: (page: number) => void;
  /** Full only: enables the "Na stronie" select. */
  onPageSizeChange?: (pageSize: number) => void;
  pageSizeOptions?: number[];
  /** Figma Pagination `Type`: Full (page size + numbers) or Simple (prev/next — mobile, side panels). */
  type?: DataPaginationType;
  /** Declined noun appended to the range, e.g. "zamówień" → "1–20 z 248 zamówień". */
  itemLabel?: string;
  className?: string;
}

type PageToken = number | `gap-${number}`;

/** First, last, current ±1; the first/last three pages are shown without a gap. */
function pageWindow(page: number, pages: number): PageToken[] {
  if (pages <= 7) return Array.from({ length: pages }, (_, i) => i + 1);
  const set = new Set<number>([1, pages, page - 1, page, page + 1]);
  if (page <= 3) [2, 3].forEach((p) => set.add(p));
  if (page >= pages - 2) [pages - 1, pages - 2].forEach((p) => set.add(p));
  const sorted = [...set].filter((p) => p >= 1 && p <= pages).sort((a, b) => a - b);
  const out: PageToken[] = [];
  sorted.forEach((p, i) => {
    const prev = sorted[i - 1];
    if (prev !== undefined && p - prev === 2) out.push(prev + 1);
    else if (prev !== undefined && p - prev > 2) out.push(`gap-${p}`);
    out.push(p);
  });
  return out;
}

/** Server pagination (Figma Pagination 13:1160) built on `ui/pagination`. */
export function DataPagination({
  page,
  pageSize,
  total,
  onPageChange,
  onPageSizeChange,
  pageSizeOptions = [20, 50, 100],
  type = 'full',
  itemLabel,
  className,
}: DataPaginationProps) {
  const { t } = useTranslation();
  const sizeLabelId = React.useId();
  const pages = Math.max(1, Math.ceil(total / pageSize));
  const current = Math.min(Math.max(1, page), pages);
  const from = total === 0 ? 0 : (current - 1) * pageSize + 1;
  const to = Math.min(current * pageSize, total);
  const range = t('components.pagination.range', {
    from: formatNumber(from),
    to: formatNumber(to),
    total: formatNumber(total),
  });
  const pageText = t('components.pagination.page', { page: current, pages });

  const arrow = (dir: 'prev' | 'next') => {
    const disabled = dir === 'prev' ? current <= 1 : current >= pages;
    return (
      <Button
        type='button'
        variant='outline'
        size='icon-sm'
        disabled={disabled}
        onClick={() => onPageChange(dir === 'prev' ? current - 1 : current + 1)}
        aria-label={dir === 'prev' ? t('components.pagination.previous') : t('components.pagination.next')}
        className='rounded-sm bg-card [&_svg]:size-4'
      >
        {dir === 'prev' ? <ChevronLeft aria-hidden /> : <ChevronRight aria-hidden />}
      </Button>
    );
  };

  return (
    <div
      data-slot='data-pagination'
      data-type={type}
      className={cn('flex flex-wrap items-center gap-x-4 gap-y-2', className)}
    >
      <p className='type-body min-w-0 flex-1 text-muted-foreground tabular-nums' aria-live='polite'>
        {range}
        {itemLabel ? ` ${itemLabel}` : ''}
      </p>

      {type === 'full' && onPageSizeChange && (
        <div className='hidden items-center gap-2 sm:flex'>
          <span className='type-body text-muted-foreground' id={sizeLabelId}>
            {t('components.pagination.pageSize')}
          </span>
          <Select value={String(pageSize)} onValueChange={(v) => onPageSizeChange(Number(v))}>
            <SelectTrigger size='sm' className='w-16 bg-card px-2 font-mono text-xs' aria-labelledby={sizeLabelId}>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {pageSizeOptions.map((size) => (
                <SelectItem key={size} value={String(size)}>
                  {size}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>
      )}

      <Pagination aria-label={t('components.pagination.label')} className='mx-0 w-auto'>
        <PaginationContent>
          <PaginationItem>{arrow('prev')}</PaginationItem>
          {type === 'full' ? (
            <>
              {pageWindow(current, pages).map((token) =>
                typeof token === 'number' ? (
                  <PaginationItem key={token} className='hidden sm:list-item'>
                    <Button
                      type='button'
                      variant='outline'
                      size='icon-sm'
                      aria-current={token === current ? 'page' : undefined}
                      aria-label={t('components.pagination.goTo', { page: token })}
                      onClick={() => onPageChange(token)}
                      className={cn(
                        'rounded-sm font-mono text-xs tabular-nums',
                        token === current
                          ? 'border-foreground bg-foreground text-background hover:bg-foreground/90 hover:text-background'
                          : 'bg-card text-foreground'
                      )}
                    >
                      {token}
                    </Button>
                  </PaginationItem>
                ) : (
                  <PaginationItem key={token} aria-hidden className='hidden sm:list-item'>
                    <span className='flex size-8 items-center justify-center font-mono text-xs text-muted-foreground'>…</span>
                  </PaginationItem>
                )
              )}
              <PaginationItem className='sm:hidden'>
                <span className='type-mono px-1'>{pageText}</span>
              </PaginationItem>
            </>
          ) : (
            <PaginationItem>
              <span className='type-mono px-1'>{pageText}</span>
            </PaginationItem>
          )}
          <PaginationItem>{arrow('next')}</PaginationItem>
        </PaginationContent>
      </Pagination>
    </div>
  );
}
DataPagination.displayName = 'DataPagination';
