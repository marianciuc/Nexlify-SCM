import { createColumnHelper } from '@tanstack/react-table';
import { CircleAlert, CircleCheck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { DataTable } from '@/components/data/DataTable';
import { NumberCell, TextCell } from '@/components/data/DataTableCells';
import { addDecimal } from '@/components/money/decimal';
import { Money } from '@/components/money/Money';
import { formatMoney, formatNumber, formatQuantity } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma CostAllocationTable `State`. */
export type CostAllocationState = 'match' | 'mismatch';
/** Allocation key of the additional cost. */
export type CostAllocationKey = 'weight' | 'value';

export interface CostAllocationRow {
  id: string;
  /** Item name, e.g. `Folia stretch 23 µm`. */
  name: string;
  weightKg: number;
  /** Line value — API decimal string. */
  value: string;
  /** Share 0–1 by the allocation key. */
  share: number;
  /** Cost allocated to the line — API decimal string. */
  allocated: string;
}

export interface CostAllocationTableProps {
  rows: CostAllocationRow[];
  /** Additional cost to distribute (decimal string), e.g. transport `1100.00`. */
  totalCost: string;
  /** What the cost is, e.g. `transport`. */
  costLabel: string;
  allocationKey: CostAllocationKey;
  className?: string;
}

interface TableRow extends CostAllocationRow {
  isTotal?: boolean;
}

function negate(decimal: string): string {
  return decimal.startsWith('-') ? decimal.slice(1) : `-${decimal}`;
}

/** Sum of allocated costs, signed difference to `totalCost` and the Match/Mismatch state. */
export function costAllocationCheck(rows: CostAllocationRow[], totalCost: string) {
  const allocated = rows.reduce<string>((sum, r) => addDecimal(sum, r.allocated) ?? sum, '0');
  const diff = addDecimal(allocated, negate(addDecimal(totalCost, '0') ?? '0')) ?? '0.00';
  const state: CostAllocationState = Number(diff) === 0 ? 'match' : 'mismatch';
  return { allocated, diff, state };
}

/**
 * Additional cost allocation on PZ/PZK lines (Figma CostAllocationTable 21:3191, SCR-307): key by weight
 * or value, shares, allocated cost, and a sum-check row. Mismatch blocks approval (parent decides).
 */
export function CostAllocationTable({
  rows,
  totalCost,
  costLabel,
  allocationKey,
  className,
}: CostAllocationTableProps) {
  const { t } = useTranslation();
  const check = costAllocationCheck(rows, totalCost);
  const mismatch = check.state === 'mismatch';

  const data = React.useMemo<TableRow[]>(() => {
    const total: TableRow = {
      id: '__total',
      name: t('ops.cost.total'),
      weightKg: rows.reduce((s, r) => s + r.weightKg, 0),
      value: rows.reduce<string>((s, r) => addDecimal(s, r.value) ?? s, '0'),
      share: rows.reduce((s, r) => s + r.share, 0),
      allocated: check.allocated,
      isTotal: true,
    };
    return [...rows, total];
  }, [rows, check.allocated, t]);

  const columns = React.useMemo(() => {
    const col = createColumnHelper<TableRow>();
    return [
      col.accessor('name', {
        header: t('ops.cost.col.item'),
        meta: { label: t('ops.cost.col.item'), mobile: 'title' },
        enableSorting: false,
        cell: c => <TextCell>{c.getValue()}</TextCell>,
      }),
      col.accessor('weightKg', {
        header: t('ops.cost.col.weight'),
        meta: { type: 'number', label: t('ops.cost.col.weight'), width: '90px' },
        enableSorting: false,
        cell: c => <NumberCell>{formatQuantity(c.getValue(), 'kg')}</NumberCell>,
      }),
      col.accessor('value', {
        header: t('ops.cost.col.value'),
        meta: { type: 'number', label: t('ops.cost.col.value'), width: '130px' },
        enableSorting: false,
        cell: c => <Money amount={c.getValue()} showBasis={false} size='inherit' align='end' />,
      }),
      col.accessor('share', {
        header: t('ops.cost.col.share'),
        meta: { type: 'number', label: t('ops.cost.col.share'), width: '80px' },
        enableSorting: false,
        cell: c => (
          <NumberCell>{`${formatNumber(Math.round(c.getValue() * 1000) / 10, { maximumFractionDigits: 1 })} %`}</NumberCell>
        ),
      }),
      col.accessor('allocated', {
        header: t('ops.cost.col.allocated'),
        meta: {
          type: 'number',
          label: t('ops.cost.col.allocated'),
          width: '160px',
          mobile: 'trailing',
        },
        enableSorting: false,
        cell: c => (
          <Money
            amount={c.getValue()}
            showBasis={false}
            size='inherit'
            align='end'
            className={cn(
              c.row.original.isTotal && (mismatch ? 'text-destructive' : 'text-status-success-fg')
            )}
          />
        ),
      }),
    ];
  }, [t, mismatch]);

  const amount = formatMoney(totalCost);
  const message = mismatch
    ? t('ops.cost.mismatch', { diff: formatMoney(check.diff.replace(/^-/, '')), amount })
    : t('ops.cost.match', { cost: costLabel, amount, key: t(`ops.cost.key.${allocationKey}`) });

  return (
    <div
      data-slot='cost-allocation-table'
      data-state={check.state}
      className={cn('flex w-full flex-col gap-2', className)}
    >
      <DataTable
        label={t('ops.cost.label')}
        columns={columns}
        data={data}
        getRowId={r => r.id}
        density='compact'
        stickyHeader={false}
        // Last row = sum check (Figma: muted background, medium weight).
        className='[&_tbody_tr:last-child]:bg-muted [&_tbody_tr:last-child]:font-medium [&_tbody_tr:last-child]:hover:bg-muted'
      />
      <p
        role={mismatch ? 'alert' : 'status'}
        className={cn(
          'type-caption flex items-start gap-1.5',
          mismatch ? 'text-destructive' : 'text-status-success-fg'
        )}
      >
        {mismatch ? (
          <CircleAlert className='mt-px size-3.5 shrink-0' aria-hidden />
        ) : (
          <CircleCheck className='mt-px size-3.5 shrink-0' aria-hidden />
        )}
        {message}
      </p>
    </div>
  );
}
