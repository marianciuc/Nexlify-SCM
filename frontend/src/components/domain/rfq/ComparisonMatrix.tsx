import { ArrowDown, ArrowUp, Award, Check, type LucideIcon, Star, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Money } from '@/components/money/Money';
import { formatDelta, formatMoney, formatNumber, formatQuantity } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma `ComparisonMatrix/Cell` (21:3252) `State`. */
export type MatrixCellState = 'Default' | 'Best' | 'Partial' | 'Substitute' | 'Expired' | 'Shortlisted';
/** Figma `ComparisonMatrix` (21:3439) `Mode`: whole bid ("Całość") / per item ("Po pozycjach"). */
export type ComparisonMode = 'Total' | 'PerItem';

export interface MatrixSupplier {
  id: string;
  name: string;
  /** `Ocena 92 · dostawa 3 dni` */
  meta?: React.ReactNode;
  shortlisted?: boolean;
}

export interface MatrixOffer {
  /** Net unit price (decimal string). In Total mode: the bid's goods total. */
  unitPrice: string;
  quantity: number;
  requestedQuantity: number;
  /** Landed cost per unit (goods + share of delivery). In Total mode: landed total. */
  landedUnitPrice: string;
  /** Deviation from the target price in percent points (`-4.1`). */
  deviation: number;
  /** Substitute product name (`Folia 20 µm`). */
  substitute?: string;
  expired?: boolean;
  unit?: string;
}

export interface MatrixRow {
  id: string;
  /** `Folia stretch 23 µm · 500 szt. · cel 22,80 zł` */
  label: React.ReactNode;
  /** Offer per supplier id; `null`/missing = the supplier did not quote the item (dashed cell). */
  offers: Readonly<Record<string, MatrixOffer | null | undefined>>;
}

export const cellKey = (rowId: string, supplierId: string) => `${rowId}:${supplierId}`;

const num = (v: string) => Number(String(v).replace(',', '.'));

/**
 * Best offer per row = lowest landed cost among valid (non-expired) offers; offers covering the full quantity win
 * over partial ones. Ties are all marked best. Returns `rowId:supplierId` keys.
 */
export function bestCellKeys(rows: ReadonlyArray<MatrixRow>): Set<string> {
  const best = new Set<string>();
  for (const row of rows) {
    const valid = Object.entries(row.offers).filter((e): e is [string, MatrixOffer] => !!e[1] && !e[1].expired && e[1].quantity > 0);
    const full = valid.filter(([, o]) => o.quantity >= o.requestedQuantity);
    const pool = full.length ? full : valid;
    if (!pool.length) continue;
    const min = Math.min(...pool.map(([, o]) => num(o.landedUnitPrice)));
    for (const [supplierId, o] of pool) if (num(o.landedUnitPrice) === min) best.add(cellKey(row.id, supplierId));
  }
  return best;
}

export function matrixCellState(offer: MatrixOffer, { best, shortlisted }: { best: boolean; shortlisted: boolean }): MatrixCellState {
  if (offer.expired) return 'Expired';
  if (best) return 'Best';
  if (offer.quantity < offer.requestedQuantity) return 'Partial';
  if (offer.substitute) return 'Substitute';
  if (shortlisted) return 'Shortlisted';
  return 'Default';
}

/** Deviation tone (82 SCR-119): ≤ 0 % success ↓, ≤ +10 % warning ↑, > +10 % danger ⚠ — icon always with the number. */
export function deviationTone(deviation: number): { tone: 'success' | 'warning' | 'danger'; icon: LucideIcon } {
  if (deviation <= 0) return { tone: 'success', icon: ArrowDown };
  if (deviation <= 10) return { tone: 'warning', icon: ArrowUp };
  return { tone: 'danger', icon: TriangleAlert };
}

const TONE_TEXT = { success: 'text-status-success-fg', warning: 'text-status-warning-fg', danger: 'text-status-danger-fg' } as const;

const CELL_STATE_CLASS: Record<MatrixCellState, string> = {
  Default: 'bg-card',
  Best: 'bg-status-success-bg border-status-success-border',
  Partial: 'bg-card',
  Substitute: 'bg-card',
  Expired: 'bg-card',
  Shortlisted: 'bg-accent',
};

export interface ComparisonCellContentProps {
  offer: MatrixOffer;
  state: MatrixCellState;
}

/** Cell body (price, quantity / landed, substitute, deviation). Exported for single-cell use (e.g. DRW-103). */
export function ComparisonCellContent({ offer, state }: ComparisonCellContentProps) {
  const { t } = useTranslation();
  const unit = offer.unit ?? 'szt.';
  if (state === 'Expired') {
    return (
      <div className='flex flex-col gap-0.5 opacity-60'>
        <span className='type-body-strong text-muted-foreground'>—</span>
        <span className='type-caption text-muted-foreground'>{t('domain.matrix.expired')}</span>
      </div>
    );
  }
  const partial = offer.quantity < offer.requestedQuantity;
  const { tone, icon: DevIcon } = deviationTone(offer.deviation);
  const StateIcon = state === 'Best' ? Award : state === 'Shortlisted' ? Star : null;
  return (
    <div className='flex flex-col items-start gap-0.5'>
      <span className='flex items-center gap-1.5 type-body-strong tabular-nums text-foreground'>
        {formatMoney(offer.unitPrice)}
        {StateIcon ? <StateIcon aria-hidden='true' className={cn('size-3.5', state === 'Best' ? 'text-status-success-fg' : 'text-primary')} /> : null}
        {state === 'Best' ? <span className='sr-only'>{` — ${t('domain.matrix.best')}`}</span> : null}
      </span>
      <span className={cn('type-caption whitespace-nowrap', partial ? 'text-status-warning-fg' : 'text-muted-foreground')}>
        {partial
          ? t('domain.matrix.partial', { qty: formatNumber(offer.quantity), requested: formatQuantity(offer.requestedQuantity, unit) })
          : t('domain.matrix.qtyLanded', { qty: formatQuantity(offer.quantity, unit), landed: formatMoney(offer.landedUnitPrice) })}
      </span>
      {offer.substitute ? (
        <span className='rounded-sm bg-status-info-bg px-1.5 type-caption-strong text-status-info-fg'>
          {t('domain.matrix.substitute', { name: offer.substitute })}
        </span>
      ) : null}
      <span className={cn('inline-flex items-center gap-0.5 type-caption-strong whitespace-nowrap', TONE_TEXT[tone])}>
        <DevIcon aria-hidden='true' className='size-3' />
        <span aria-hidden='true'>{t('domain.matrix.deviation', { value: formatDelta(offer.deviation) })}</span>
        <span className='sr-only'>
          {offer.deviation <= 0
            ? t('domain.matrix.deviationBelowSr', { value: formatDelta(Math.abs(offer.deviation)).replace('+', '') })
            : t('domain.matrix.deviationAboveSr', { value: formatDelta(offer.deviation).replace('+', '') })}
        </span>
      </span>
    </div>
  );
}

export interface ComparisonMatrixProps extends Omit<React.ComponentProps<'div'>, 'children'> {
  mode?: ComparisonMode;
  suppliers: ReadonlyArray<MatrixSupplier>;
  /** PerItem rows (one per RFQ item). */
  rows: ReadonlyArray<MatrixRow>;
  /** Total mode: the aggregated row ("Razem (3 pozycje) · cel 31 200 zł"). Falls back to `rows`. */
  totalRow?: MatrixRow;
  /** Footer "Suma landed" per supplier id (decimal strings). */
  totals?: Readonly<Record<string, string>>;
  /** Caption under a supplier's footer total (`całość · dostawa 384,00 zł`, `tylko 1 z 4 pozycji`). */
  totalsMeta?: Readonly<Record<string, React.ReactNode>>;
  /** Caption under the footer label (`cel 12 508,00 zł`). */
  totalsLabelMeta?: React.ReactNode;
  /** Supplier whose footer total is highlighted (best whole bid). */
  bestTotalSupplierId?: string;
  /** Cells chosen for the award (`cellKey(rowId, supplierId)`). Makes the cells selectable (aria-selected). */
  selected?: ReadonlyArray<string>;
  /** Enter / Space / click on an offer cell. Providing it makes the grid selectable. */
  onCellSelect?: (rowId: string, supplierId: string) => void;
  /** Toggle "Dodaj do krótkiej listy" from the column header ([A:SCR-119.04]). */
  onToggleShortlist?: (supplierId: string) => void;
  /** Accessible name of the grid. */
  label?: string;
}

/**
 * Offer comparison matrix (SCR-119): columns = suppliers (shortlist ★), rows = items with target price,
 * footer = landed total. ARIA grid: one tab stop, arrow keys move between offer cells (Home/End = row ends,
 * Ctrl+Home/End = first/last cell), Enter/Space selects a cell for the award. Horizontal scroll with a sticky
 * first column and sticky header.
 */
export function ComparisonMatrix({
  mode = 'PerItem',
  suppliers,
  rows,
  totalRow,
  totals,
  totalsMeta,
  totalsLabelMeta,
  bestTotalSupplierId,
  selected,
  onCellSelect,
  onToggleShortlist,
  label,
  className,
  ...props
}: ComparisonMatrixProps) {
  const { t } = useTranslation();
  const bodyRows = React.useMemo(() => (mode === 'Total' && totalRow ? [totalRow] : rows), [mode, totalRow, rows]);
  const best = React.useMemo(() => bestCellKeys(bodyRows), [bodyRows]);
  const selectedSet = React.useMemo(() => new Set(selected ?? []), [selected]);
  const selectable = !!onCellSelect;

  const [active, setActive] = React.useState<[number, number]>([0, 0]);
  const cellRefs = React.useRef(new Map<string, HTMLTableCellElement>());
  const rowCount = bodyRows.length;
  const colCount = suppliers.length;
  const [ar, ac] = [Math.min(active[0], rowCount - 1), Math.min(active[1], colCount - 1)];

  const focusCell = (r: number, c: number) => {
    const nr = Math.max(0, Math.min(rowCount - 1, r));
    const nc = Math.max(0, Math.min(colCount - 1, c));
    setActive([nr, nc]);
    cellRefs.current.get(`${nr}:${nc}`)?.focus();
  };

  const select = (rowIndex: number, colIndex: number) => {
    const row = bodyRows[rowIndex];
    const supplier = suppliers[colIndex];
    if (!onCellSelect || !row || !supplier) return;
    const offer = row.offers[supplier.id];
    if (!offer || offer.expired) return;
    onCellSelect(row.id, supplier.id);
  };

  const onKeyDown = (e: React.KeyboardEvent<HTMLTableCellElement>, r: number, c: number) => {
    const moves: Record<string, () => void> = {
      ArrowRight: () => focusCell(r, c + 1),
      ArrowLeft: () => focusCell(r, c - 1),
      ArrowDown: () => focusCell(r + 1, c),
      ArrowUp: () => focusCell(r - 1, c),
      Home: () => (e.ctrlKey ? focusCell(0, 0) : focusCell(r, 0)),
      End: () => (e.ctrlKey ? focusCell(rowCount - 1, colCount - 1) : focusCell(r, colCount - 1)),
      PageDown: () => focusCell(rowCount - 1, c),
      PageUp: () => focusCell(0, c),
      Enter: () => select(r, c),
      ' ': () => select(r, c),
    };
    const fn = moves[e.key];
    if (fn) {
      e.preventDefault();
      fn();
    }
  };

  const stickyCol = 'sticky left-0 z-10';

  return (
    <div
      data-slot='comparison-matrix'
      data-mode={mode}
      className={cn('relative w-full overflow-auto rounded-lg border border-border bg-card', className)}
      {...props}
    >
      <table
        role='grid'
        aria-label={label ?? t('domain.matrix.label')}
        aria-multiselectable={selectable || undefined}
        aria-rowcount={rowCount + 2}
        className='w-max min-w-full border-collapse'
      >
        <thead>
          <tr>
            <th scope='col' className={cn(stickyCol, 'top-0 z-30 w-[220px] min-w-[220px] bg-muted px-3 py-2.5 text-left align-top type-caption-strong text-muted-foreground')}>
              {t('domain.matrix.itemTarget')}
            </th>
            {suppliers.map(s => (
              <th
                key={s.id}
                scope='col'
                className={cn('sticky top-0 z-20 w-[180px] min-w-[180px] px-3 py-2.5 text-left align-top', s.shortlisted ? 'bg-accent' : 'bg-muted')}
              >
                <span className='flex items-center gap-1'>
                  <span className='type-body-strong text-foreground'>{s.name}</span>
                  {onToggleShortlist ? (
                    <button
                      type='button'
                      aria-pressed={!!s.shortlisted}
                      aria-label={t(s.shortlisted ? 'domain.matrix.unshortlist' : 'domain.matrix.shortlist', { name: s.name })}
                      title={t(s.shortlisted ? 'domain.matrix.unshortlist' : 'domain.matrix.shortlist', { name: s.name })}
                      onClick={() => onToggleShortlist(s.id)}
                      className='inline-flex rounded-sm p-0.5 text-primary outline-none hover:bg-background/60 focus-visible:ring-2 focus-visible:ring-ring'
                    >
                      <Star aria-hidden='true' className={cn('size-3', s.shortlisted ? 'fill-current' : 'text-muted-foreground')} />
                    </button>
                  ) : s.shortlisted ? (
                    <>
                      <Star aria-hidden='true' className='size-3 text-primary' />
                      <span className='sr-only'>{t('status.bid.SHORTLISTED')}</span>
                    </>
                  ) : null}
                </span>
                {s.meta ? <span className='block type-caption font-normal text-muted-foreground'>{s.meta}</span> : null}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {bodyRows.map((row, r) => (
            <tr key={row.id}>
              <th scope='row' className={cn(stickyCol, 'w-[220px] min-w-[220px] max-w-[220px] bg-card px-3 py-2.5 text-left align-top type-body font-normal text-foreground')}>
                {row.label}
              </th>
              {suppliers.map((s, c) => {
                const offer = row.offers[s.id];
                const key = cellKey(row.id, s.id);
                const isActive = r === ar && c === ac;
                const common = {
                  ref: (el: HTMLTableCellElement | null) => {
                    if (el) cellRefs.current.set(`${r}:${c}`, el);
                    else cellRefs.current.delete(`${r}:${c}`);
                  },
                  role: 'gridcell',
                  tabIndex: isActive ? 0 : -1,
                  onKeyDown: (e: React.KeyboardEvent<HTMLTableCellElement>) => onKeyDown(e, r, c),
                  onFocus: () => setActive([r, c]),
                };
                if (!offer) {
                  return (
                    <td
                      key={s.id}
                      {...common}
                      data-state='Empty'
                      aria-disabled='true'
                      className='border border-dashed border-border bg-card px-3 py-2.5 align-top type-caption text-muted-foreground outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring'
                    >
                      {t('domain.matrix.noOffer')}
                    </td>
                  );
                }
                const state = matrixCellState(offer, { best: best.has(key), shortlisted: !!s.shortlisted });
                const isSelected = selectedSet.has(key);
                return (
                  <td
                    key={s.id}
                    {...common}
                    data-state={state}
                    aria-selected={selectable && !offer.expired ? isSelected : undefined}
                    aria-disabled={offer.expired || undefined}
                    onClick={() => {
                      setActive([r, c]);
                      select(r, c);
                    }}
                    className={cn(
                      'relative border border-border px-3 py-2.5 align-top outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring',
                      CELL_STATE_CLASS[state],
                      selectable && !offer.expired && 'cursor-pointer hover:bg-muted/60',
                      isSelected && 'ring-2 ring-inset ring-primary'
                    )}
                  >
                    <ComparisonCellContent offer={offer} state={state} />
                    {isSelected ? (
                      <span className='absolute right-2 top-2 flex size-4 items-center justify-center rounded-full bg-primary text-primary-foreground'>
                        <Check aria-hidden='true' className='size-3' strokeWidth={3} />
                      </span>
                    ) : null}
                  </td>
                );
              })}
            </tr>
          ))}
        </tbody>
        {totals ? (
          <tfoot>
            <tr className='bg-muted'>
              <th scope='row' className={cn(stickyCol, 'bg-muted px-3 py-2.5 text-left type-body-strong text-foreground')}>
                {t('domain.matrix.landedTotal')}
                {totalsLabelMeta ? <span className='block type-caption font-normal text-muted-foreground'>{totalsLabelMeta}</span> : null}
              </th>
              {suppliers.map(s => (
                <td key={s.id} className={cn('px-3 py-2.5 align-top type-body-strong', s.id === bestTotalSupplierId ? 'text-status-success-fg' : 'text-foreground')}>
                  {totals[s.id] !== undefined ? <Money amount={totals[s.id]} showBasis={false} layout='inline' size='inherit' align='start' /> : '—'}
                  {totalsMeta?.[s.id] ? <span className='block type-caption font-normal text-muted-foreground'>{totalsMeta[s.id]}</span> : null}
                </td>
              ))}
            </tr>
          </tfoot>
        ) : null}
      </table>
    </div>
  );
}

ComparisonMatrix.displayName = 'ComparisonMatrix';
