import { createColumnHelper } from '@tanstack/react-table';
import { Pencil, Percent, Plus, Trash2 } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { allocationRows, documentTotals, type StockDocCost, type StockDocInput } from '@/api/warehouse/documents';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, TextCell } from '@/components/data/DataTableCells';
import { CostAllocationTable } from '@/components/domain/warehouse/CostAllocationTable';
import { InfoNote } from '@/components/feedback/Notice';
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
import { formatMoney, fromIsoDay, toIsoDay } from '@/lib/format';
import { cn } from '@/lib/utils';

import { DocumentCounterpartyField, OrderLinkText, type DocumentOrderLink } from '../../trade/DocumentCounterpartyField';
import { staticColumns } from '../shared/columns';
import { useWarehouseOptions } from '../shared/warehouse-options';

import { LinesSection, type LinesController } from './LinesTable';

export interface ReceiptFormProps {
  input: StockDocInput;
  update: (patch: Partial<StockDocInput>) => void;
  lines: LinesController;
  /** The purchase order the PZ was created from: it fixes the counterparty. */
  orderLink?: DocumentOrderLink | null;
  /** The role may save this document (no counterparty picker otherwise). */
  canWrite?: boolean;
  onAddCost: () => void;
  onEditCost: (id: string) => void;
  onRemoveCost: (id: string) => void;
}

const costCol = createColumnHelper<StockDocCost>();

/** SCR-307 Przyjęcie zewnętrzne (PZ): header, lines, additional costs with allocation, summary. */
export function ReceiptForm({ input, update, lines, orderLink, canWrite = true, onAddCost, onEditCost, onRemoveCost }: ReceiptFormProps) {
  const { t } = useTranslation();
  const { options: warehouses } = useWarehouseOptions();
  const totals = documentTotals(input.lines, input.costs);
  const reconciled = Number(totals.difference) === 0;
  // lines the server sent without a price (no cost right): the sums would be 0,00, which is not the truth
  const priceHidden = input.lines.some(l => l.priceHidden);
  const hiddenText = (
    <span className='text-muted-foreground'>{t('warehouse.stockDocs.lines.priceHiddenShort')}</span>
  );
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
                {warehouses.map(w => (
                  <SelectItem key={w.code} value={w.code}>
                    {w.code} · {w.name}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
          <Field label={t('warehouse.stockDocs.receipt.supplier')}>
            <Input
              value={input.supplierName ?? ''}
              onChange={e => update({ supplierName: e.target.value })}
              placeholder={t('warehouse.stockDocs.receipt.supplierPlaceholder')}
              maxLength={200}
            />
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
              value={input.date ? fromIsoDay(input.date) : undefined}
              onChange={date => date && update({ date: toIsoDay(date) })}
            />
          </Field>
        </div>
        <div className='mt-4 grid gap-4 sm:grid-cols-2 xl:grid-cols-4'>
          <div className='sm:col-span-2'>
            <DocumentCounterpartyField
              counterpartyId={input.counterpartyId}
              orderLink={orderLink}
              disabled={!canWrite}
              onChange={counterparty =>
                update({
                  counterpartyId: counterparty?.id ?? null,
                  // the supplier text follows the directory (the server prints the counterparty's name anyway)
                  ...(counterparty ? { supplierName: counterparty.name } : {}),
                })
              }
            />
          </div>
          {orderLink ? (
            <Field label={t('trade.docs.order')}>
              <p className='type-body flex h-9 items-center'>
                <OrderLinkText link={orderLink} />
              </p>
            </Field>
          ) : null}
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
                    value: priceHidden ? hiddenText : formatMoney(totals.goods),
                  },
                  {
                    label: t('warehouse.stockDocs.summary.costs'),
                    value: priceHidden ? hiddenText : formatMoney(totals.costs),
                  },
                ]}
              />
              <Separator className='my-2' />
              <KeyValueList
                items={[
                  {
                    label: t('warehouse.stockDocs.summary.total'),
                    value: priceHidden ? (
                      hiddenText
                    ) : (
                      <span className='type-heading-3'>{formatMoney(totals.total)}</span>
                    ),
                  },
                  {
                    label: t('warehouse.stockDocs.summary.reconciliation'),
                    value: priceHidden ? (
                      hiddenText
                    ) : (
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
            <InfoNote icon={Percent} iconClassName='mt-0'>{t('warehouse.stockDocs.summary.note')}</InfoNote>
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
