import * as React from 'react';

/** Rows rendered at once by the list screens whose endpoint is not paged (search and filters still run over all rows). */
export const LIST_PAGE_SIZE = 50;

/**
 * Client-side paging for unpaged endpoints: returns the slice of `rows` for the current page plus the props for the
 * `pagination` slot (undefined while everything fits on one page). The page resets when `resetKey` changes.
 */
export function usePagedRows<T>(rows: readonly T[], resetKey: string, pageSize = LIST_PAGE_SIZE) {
  const [page, setPage] = React.useState(1);
  const pageCount = Math.max(1, Math.ceil(rows.length / pageSize));
  const current = Math.min(page, pageCount);
  React.useEffect(() => setPage(1), [resetKey]);
  const pageRows = React.useMemo(
    () => rows.slice((current - 1) * pageSize, current * pageSize),
    [rows, current, pageSize]
  );
  const pagination =
    rows.length > pageSize
      ? { page: current, pageSize, total: rows.length, onPageChange: setPage, type: 'simple' as const }
      : undefined;
  return { pageRows, pagination };
}
