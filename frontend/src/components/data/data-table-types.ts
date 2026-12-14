import type { ColumnDef, RowData } from '@tanstack/react-table';

/** Figma Table/Cell `Type`. Drives alignment and typography of the column. */
export type DataTableCellType = 'text' | 'mono' | 'number' | 'status' | 'actions' | 'checkbox';

/** Figma Table/Cell `Density`: Comfortable 48 px, Compact 36 px rows. */
export type DataTableDensity = 'comfortable' | 'compact';

/** Where a column lands in the auto-generated card (below `md`). */
export type DataTableMobileSlot = 'title' | 'subtitle' | 'trailing' | 'field' | 'hidden';

declare module '@tanstack/react-table' {
  // eslint-disable-next-line @typescript-eslint/no-unused-vars
  interface ColumnMeta<TData extends RowData, TValue> {
    /** Cell type — `number` right-aligns with tabular figures, `mono` uses Plex Mono. */
    type?: DataTableCellType;
    /** Explicit alignment (defaults: right for number/actions, left otherwise). */
    align?: 'left' | 'right';
    /** Plain-text column name for the "Kolumny" menu and the mobile card label. */
    label?: string;
    /** Fixed column width, e.g. `180px` or `12rem`. */
    width?: string;
    /** Mobile card placement (auto card list below `md`). Default: `field`. */
    mobile?: DataTableMobileSlot;
    headerClassName?: string;
    cellClassName?: string;
  }
}

/**
 * Column definition accepted by DataTable. `any` value type so `createColumnHelper().accessor(...)`
 * columns with different value types fit in one array (TanStack Table v8 recommendation).
 */
// eslint-disable-next-line @typescript-eslint/no-explicit-any
export type DataTableColumn<TData> = ColumnDef<TData, any>;
