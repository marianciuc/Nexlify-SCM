import { createColumnHelper } from '@tanstack/react-table';
import { CircleAlert, CopyPlus, PackagePlus, Pencil, Plus, Trash2 } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import {
  lineGoodsValue,
  priceLines,
  type StockDocCost,
  type StockDocLine,
  type StockDocLineInput,
} from '@/api/warehouse/documents';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Section } from '@/components/layout/Section';
import { Money } from '@/components/money/Money';
import { Button } from '@/components/ui/button';
import { formatQuantity } from '@/lib/format';

import { staticColumns } from '../shared/columns';

import { expiryLabel } from './form-model';

export interface LinesController {
  lines: StockDocLineInput[];
  /** 1-based row flagged by 422 DOCUMENT_INVALID / 409 BATCH_ALREADY_CONSUMED. */
  errorRow?: number;
  onAdd: () => void;
  onEdit: (id: string) => void;
  onRemove: (id: string) => void;
  /**
   * "Dodaj partię" of a line that fulfils a line of an order: another batch for the same order line (the new line
   * keeps its `orderLineId`). Offered only for such lines.
   */
  onSplit?: (id: string) => void;
}

export interface LinesSectionProps extends LinesController {
  /** `receipt` = PZ columns (purchase price + cost-inclusive unit cost); `plain` = RW / PW / MM. */
  variant: 'receipt' | 'plain';
  costs?: StockDocCost[];
}

const col = createColumnHelper<StockDocLine>();

/** The price of a line the caller's role may not see: said so, not shown as 0,00. */
function HiddenPrice() {
  const { t } = useTranslation();
  return (
    <span className='text-muted-foreground' title={t('warehouse.stockDocs.lines.priceHiddenTitle')}>
      {t('warehouse.stockDocs.lines.priceHiddenShort')}
    </span>
  );
}

/** „Pozycje” card of the entry forms (SCR-307.01 / SCR-308.02 Dodaj pozycję → DLG-305). */
export function LinesSection({ variant, lines, costs = [], errorRow, onAdd, onEdit, onRemove, onSplit }: LinesSectionProps) {
  const { t } = useTranslation();
  const priced = priceLines(lines, costs);
  const receipt = variant === 'receipt';

  const columns: DataTableColumn<StockDocLine>[] = staticColumns([
    col.accessor('productName', {
      header: t('warehouse.stockDocs.lines.product'),
      meta: { label: t('warehouse.stockDocs.lines.product'), mobile: 'title' },
      cell: info =>
        info.row.index + 1 === errorRow ? (
          <span className='flex min-w-0 items-center gap-2 font-medium text-destructive' data-invalid-row=''>
            <CircleAlert aria-hidden className='size-4 shrink-0' />
            <TextCell title={info.getValue()}>{info.getValue()}</TextCell>
          </span>
        ) : (
          <TextCell title={info.getValue()}>{info.getValue()}</TextCell>
        ),
    }),
    col.accessor(l => (receipt ? `${l.batchNo} · ${expiryLabel(l.expiresAt)}` : l.batchNo), {
      id: 'batch',
      header: t(`warehouse.stockDocs.lines.${receipt ? 'batchExpiry' : 'batch'}`),
      meta: {
        type: 'mono',
        label: t(`warehouse.stockDocs.lines.${receipt ? 'batchExpiry' : 'batch'}`),
        width: receipt ? '170px' : '120px',
        mobile: 'subtitle',
      },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.accessor('quantity', {
      header: t('warehouse.stockDocs.lines.quantity'),
      meta: { type: 'number', label: t('warehouse.stockDocs.lines.quantity'), width: '170px' },
      cell: info => {
        const l = info.row.original;
        const base = formatQuantity(info.getValue(), l.unit);
        // A line typed in an additional unit shows what was typed and the base equivalent: `3 karton (36 szt.)`.
        return (
          <NumberCell>
            {l.enteredUnit && l.enteredQuantity != null
              ? `${formatQuantity(l.enteredQuantity, l.enteredUnitLabel ?? l.enteredUnit)} (${base})`
              : base}
          </NumberCell>
        );
      },
    }),
    ...(receipt
      ? [
          col.accessor('price', {
            header: t('warehouse.stockDocs.lines.price'),
            meta: { type: 'number', label: t('warehouse.stockDocs.lines.price'), width: '120px' },
            cell: info =>
              info.row.original.priceHidden ? (
                <HiddenPrice />
              ) : (
                <Money amount={info.getValue()} showBasis={false} size='inherit' />
              ),
          }),
        ]
      : []),
    col.accessor(receipt ? 'unitCost' : 'price', {
      id: 'unitCost',
      header: t(`warehouse.stockDocs.lines.${receipt ? 'unitCostWithCosts' : 'unitCost'}`),
      meta: {
        type: 'number',
        label: t(`warehouse.stockDocs.lines.${receipt ? 'unitCostWithCosts' : 'unitCost'}`),
        width: receipt ? '190px' : '120px',
      },
      cell: info =>
        info.row.original.priceHidden ? (
          <HiddenPrice />
        ) : (
          <Money amount={info.getValue()} showBasis={false} size='inherit' />
        ),
    }),
    col.accessor(l => lineGoodsValue(l), {
      id: 'value',
      header: t(`warehouse.stockDocs.lines.${receipt ? 'netValue' : 'value'}`),
      meta: {
        type: 'number',
        label: t(`warehouse.stockDocs.lines.${receipt ? 'netValue' : 'value'}`),
        width: '140px',
        mobile: 'trailing',
      },
      cell: info =>
        info.row.original.priceHidden ? (
          <HiddenPrice />
        ) : (
          <Money amount={info.getValue()} showBasis={false} size='inherit' emphasize={receipt} />
        ),
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => (
        <ActionsCell
          actions={[
            { label: t('warehouse.stockDocs.lines.edit'), icon: Pencil, onSelect: () => onEdit(row.original.id) },
            ...(onSplit && row.original.orderLineId
              ? [{ label: t('trade.docs.addBatch'), icon: CopyPlus, onSelect: () => onSplit(row.original.id) }]
              : []),
            {
              label: t('warehouse.stockDocs.lines.remove'),
              icon: Trash2,
              destructive: true,
              separated: true,
              onSelect: () => onRemove(row.original.id),
            },
          ]}
        />
      ),
    }),
  ]);

  return (
    <Section
      title={t('warehouse.stockDocs.lines.title')}
      actions={
        <Button variant='outline' onClick={onAdd}>
          <Plus aria-hidden />
          {t('warehouse.stockDocs.lines.add')}
        </Button>
      }
    >
      <DataTable
        label={t('warehouse.stockDocs.lines.title')}
        columns={columns}
        data={priced}
        getRowId={l => l.id}
        stickyHeader={false}
        empty={
          <EmptyState
            size='inline'
            icon={PackagePlus}
            title={t('warehouse.stockDocs.lines.empty')}
            actions={
              <Button variant='outline' onClick={onAdd}>
                {t('warehouse.stockDocs.lines.add')}
              </Button>
            }
          />
        }
      />
    </Section>
  );
}
