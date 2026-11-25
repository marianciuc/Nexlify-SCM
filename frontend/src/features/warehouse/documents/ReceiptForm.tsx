import { createColumnHelper } from '@tanstack/react-table';
import { Pencil, Percent, Plus, Trash2 } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { WAREHOUSE_NAMES } from '@/api/warehouse/batches';
import {
  allocationRows,
  documentTotals,
  SUPPLIER_OPTIONS,
  WAREHOUSE_CODES,
  type StockDocCost,
  type StockDocInput,
} from '@/api/warehouse/documents';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, TextCell } from '@/components/data/DataTableCells';
import { CostAllocationTable } from '@/components/domain/warehouse/CostAllocationTable';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { DetailLayout } from '@/components/layout/DetailLayout';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { Money } from '@/components/money/Money';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Separator } from '@/components/ui/separator';
import { formatMoney } from '@/lib/format';
import { cn } from '@/lib/utils';

import { staticColumns } from '../shared/columns';

import { fromIsoDate, toIsoDate } from './form-model';
import { LinesSection, type LinesController } from './LinesTable';

export interface ReceiptFormProps {
  input: StockDocInput;
  update: (patch: Partial<StockDocInput>) => void;
  lines: LinesController;
  onAddCost: () => void;
  onEditCost: (id: string) => void;
  onRemoveCost: (id: string) => void;
}

const costCol = createColumnHelper<StockDocCost>();

/** SCR-307 Przyjęcie zewnętrzne (PZ): header, lines, additional costs with allocation, summary. */
export function ReceiptForm({ input, update, lines, onAddCost, onEditCost, onRemoveCost }: ReceiptFormProps) {
  const { t } = useTranslation();
  const totals = documentTotals(input.lines, input.costs);
  const reconciled = Number(totals.difference) === 0;
  const costLabel = (cost: StockDocCost) => {
    const kind = t(`warehouse.stockDocs.cost.kinds.${cost.kind}`);
    return cost.note ? `${kind} (${cost.note})` : kind;
  };

  const costColumns: DataTableColumn<StockDocCost>[] = staticColumns([
    costCol.accessor(costLabel, {
      id: 'kind',
      header: t('warehouse.stockDocs.costs.kind'),
      meta: { label: t('warehouse.stockDocs.costs.kind'), mobile: 'title' },
      cell: info => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
    }),
    costCol.accessor('key', {
      header: t('warehouse.stockDocs.costs.key'),
      meta: { label: t('warehouse.stockDocs.costs.key'), width: '150px' },
      cell: info => t(`warehouse.stockDocs.costs.keys.${info.getValue()}`),
    }),
    costCol.accessor('amount', {
      header: t('warehouse.stockDocs.costs.amount'),
      meta: { type: 'number', label: t('warehouse.stockDocs.costs.amount'), width: '130px', mobile: 'trailing' },
      cell: info => <Money amount={info.getValue()} showBasis={false} size='inherit' />,
    }),
    costCol.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => (
        <ActionsCell
          actions={[
            { label: t('warehouse.stockDocs.lines.edit'), icon: Pencil, onSelect: () => onEditCost(row.original.id) },
            {
              label: t('warehouse.stockDocs.lines.remove'),
              icon: Trash2,
              destructive: true,
              separated: true,
              onSelect: () => onRemoveCost(row.original.id),
            },
          ]}
        />
      ),
    }),
  ]);

  return (
    <>
      <Section aria-label={t('warehouse.stockDocs.receipt.header')}>
        <div className='grid gap-4 sm:grid-cols-2 xl:grid-cols-4'>
          <Field label={t('warehouse.stockDocs.receipt.warehouse')}>
            <Select value={input.warehouseCode} onValueChange={warehouseCode => update({ warehouseCode })}>
              <SelectTrigger className='w-full min-w-0'>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {WAREHOUSE_CODES.map(code => (
                  <SelectItem key={code} value={code}>
                    {code} · {WAREHOUSE_NAMES[code]}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
          <Field label={t('warehouse.stockDocs.receipt.supplier')}>
            <Select value={input.supplierName ?? ''} onValueChange={supplierName => update({ supplierName })}>
              <SelectTrigger className='w-full min-w-0'>
                <SelectValue placeholder={t('warehouse.stockDocs.receipt.supplierPlaceholder')} />
              </SelectTrigger>
              <SelectContent>
                {SUPPLIER_OPTIONS.map(name => (
                  <SelectItem key={name} value={name}>
                    {name}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
          <Field label={t('warehouse.stockDocs.receipt.supplierDocNo')}>
            <Input
              value={input.supplierDocNo ?? ''}
              onChange={e => update({ supplierDocNo: e.target.value })}
              placeholder={t('warehouse.stockDocs.receipt.supplierDocNoPlaceholder')}
            />
          </Field>
          <Field label={t('warehouse.stockDocs.receipt.date')}>
            <DatePicker
              mode='single'
              value={fromIsoDate(input.date)}
              onChange={date => date && update({ date: toIsoDate(date) })}
            />
          </Field>
        </div>
      </Section>

      <LinesSection variant='receipt' costs={input.costs} {...lines} />

      <DetailLayout
        aside={
          <>
            <Section title={t('warehouse.stockDocs.summary.title')}>
              <KeyValueList
                items={[
                  {
                    label: t('warehouse.stockDocs.summary.goods'),
                    value: formatMoney(totals.goods),
                  },
                  {
                    label: t('warehouse.stockDocs.summary.costs'),
                    value: formatMoney(totals.costs),
                  },
                ]}
              />
              <Separator className='my-2' />
              <KeyValueList
                items={[
                  {
                    label: t('warehouse.stockDocs.summary.total'),
                    value: <span className='type-heading-3'>{formatMoney(totals.total)}</span>,
                  },
                  {
                    label: t('warehouse.stockDocs.summary.reconciliation'),
                    value: (
                      <span className={cn(reconciled ? 'text-status-success-fg' : 'text-destructive')}>
                        {t('warehouse.stockDocs.summary.difference', {
                          amount: formatMoney(totals.difference.replace('-', '')),
                        })}
                      </span>
                    ),
                  },
                ]}
              />
            </Section>
            <p className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
              <Percent aria-hidden className='size-4 shrink-0' />
              {t('warehouse.stockDocs.summary.note')}
            </p>
          </>
        }
      >
        <Section
          title={t('warehouse.stockDocs.costs.title')}
          actions={
            <Button variant='outline' onClick={onAddCost}>
              <Plus aria-hidden />
              {t('warehouse.stockDocs.costs.add')}
            </Button>
          }
          contentClassName='flex flex-col gap-4'
        >
          <DataTable
            label={t('warehouse.stockDocs.costs.title')}
            columns={costColumns}
            data={input.costs}
            getRowId={c => c.id}
            stickyHeader={false}
            empty={
              <p className='type-body px-4 py-6 text-center text-muted-foreground'>
                {t('warehouse.stockDocs.costs.empty')}
              </p>
            }
          />
          {input.lines.length > 0
            ? input.costs
                .filter(cost => Number(cost.amount) > 0)
                .map(cost => (
                  <CostAllocationTable
                    key={cost.id}
                    rows={allocationRows(input.lines, cost.amount, cost.key)}
                    totalCost={cost.amount}
                    costLabel={t(`warehouse.stockDocs.cost.kinds.${cost.kind}`).toLowerCase()}
                    allocationKey={cost.key}
                  />
                ))
            : null}
        </Section>
      </DetailLayout>
    </>
  );
}
