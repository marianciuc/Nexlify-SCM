import { createColumnHelper } from '@tanstack/react-table';
import { Info, TrendingDown } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { fixtureScenario } from '@/api/fixture-scenario';
import {
  ADDITIONAL_COST_KINDS,
  correctionEffect,
  useDocumentBatchesQuery,
  useStockDocumentsQuery,
  type AdditionalCostKind,
  type CorrectionEffectRow,
  type CostAllocationKey,
  type StockDocInput,
} from '@/api/warehouse/documents';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { MonoCell, NumberCell } from '@/components/data/DataTableCells';
import { Field } from '@/components/forms/FormField';
import { Section } from '@/components/layout/Section';
import { Money } from '@/components/money/Money';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatMoney, formatNumber } from '@/lib/format';

import { staticColumns } from '../shared/columns';

import { parseDecimal } from './form-model';

export interface CorrectionFormProps {
  input: StockDocInput;
  update: (patch: Partial<StockDocInput>) => void;
}

const col = createColumnHelper<CorrectionEffectRow>();
const KEYS: CostAllocationKey[] = ['weight', 'value'];

/** SCR-309 Korekta kosztu (PZK): corrected PZ, correction amount and its effect per batch. */
export function CorrectionForm({ input, update }: CorrectionFormProps) {
  const { t } = useTranslation();
  const documents = useStockDocumentsQuery();
  const batches = useDocumentBatchesQuery(true);
  const receipts = (documents.data ?? []).filter(d => d.type === 'PZ' && d.status === 'POSTED');
  const pz = receipts.find(d => d.number === input.refDocNo);
  const correction = input.correction ?? { costKind: 'TRANSPORT' as const, amount: '', key: 'weight' as const };
  const amount = parseDecimal(correction.amount);
  const rows =
    pz && amount !== null
      ? correctionEffect(pz, { ...correction, amount: amount.toFixed(2) }, batches.data ?? [])
      : [];
  const issued = rows.filter(r => r.issuedQuantity > 0);
  const orders = new Map<string, number>();
  rows.forEach(r => r.orders.forEach(o => orders.set(o.orderNo, (orders.get(o.orderNo) ?? 0) + Number(o.amount))));
  const bannerVariant = fixtureScenario() === 'issued';

  const setCorrection = (patch: Partial<typeof correction>) => update({ correction: { ...correction, ...patch } });

  const columns: DataTableColumn<CorrectionEffectRow>[] = staticColumns([
    col.accessor('batchNo', {
      header: t('warehouse.stockDocs.pzk.columns.batch'),
      meta: { type: 'mono', label: t('warehouse.stockDocs.pzk.columns.batch'), width: '130px', mobile: 'title' },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.accessor('share', {
      header: t('warehouse.stockDocs.pzk.columns.share'),
      meta: { type: 'number', label: t('warehouse.stockDocs.pzk.columns.share'), width: '90px' },
      cell: info => <NumberCell>{`${formatNumber(Math.round(info.getValue() * 100))} %`}</NumberCell>,
    }),
    col.accessor('correction', {
      header: t('warehouse.stockDocs.pzk.columns.correction'),
      meta: { type: 'number', label: t('warehouse.stockDocs.pzk.columns.correction'), width: '130px', mobile: 'trailing' },
      cell: info => <Money amount={info.getValue()} showBasis={false} size='inherit' emphasize />,
    }),
    col.accessor('newUnitCost', {
      header: t('warehouse.stockDocs.pzk.columns.newUnitCost'),
      meta: { type: 'number', label: t('warehouse.stockDocs.pzk.columns.newUnitCost'), width: '150px' },
      cell: info => <Money amount={info.getValue()} showBasis={false} size='inherit' />,
    }),
    col.accessor('issuedPart', {
      header: t('warehouse.stockDocs.pzk.columns.issued'),
      meta: { type: 'number', label: t('warehouse.stockDocs.pzk.columns.issued'), width: '220px' },
      cell: info => (
        <NumberCell>
          {info.row.original.issuedOrders > 0
            ? t('warehouse.stockDocs.pzk.issuedValue', {
                amount: formatMoney(info.getValue()),
                count: info.row.original.issuedOrders,
              })
            : formatMoney(info.getValue())}
        </NumberCell>
      ),
    }),
    col.accessor('stockPart', {
      header: t('warehouse.stockDocs.pzk.columns.stock'),
      meta: { type: 'number', label: t('warehouse.stockDocs.pzk.columns.stock'), width: '170px' },
      cell: info => <Money amount={info.getValue()} showBasis={false} size='inherit' />,
    }),
  ]);

  const first = issued[0];
  return (
    <>
      {bannerVariant && issued.length > 0 ? (
        <Alert tone='info' layout='banner'>
          <Info aria-hidden />
          <AlertTitle>{t('warehouse.stockDocs.pzk.issuedBanner.title')}</AlertTitle>
          <AlertDescription>
            {t('warehouse.stockDocs.pzk.issuedBanner.description', { orders: [...orders.keys()].join(', ') })}
          </AlertDescription>
        </Alert>
      ) : null}
      <Section aria-label={t('warehouse.stockDocs.pzk.header')}>
        <div className='grid gap-4 sm:grid-cols-2 xl:grid-cols-4'>
          <Field label={t('warehouse.stockDocs.pzk.document')}>
            <Select value={pz?.number ?? ''} onValueChange={refDocNo => update({ refDocNo, warehouseCode: receipts.find(r => r.number === refDocNo)?.warehouseCode ?? input.warehouseCode })}>
              <SelectTrigger className='w-full min-w-0 font-mono'>
                <SelectValue placeholder={t('warehouse.stockDocs.pzk.documentPlaceholder')} />
              </SelectTrigger>
              <SelectContent>
                {receipts.map(r => (
                  <SelectItem key={r.id} value={r.number!} className='font-mono'>
                    {r.number}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
          <Field label={t('warehouse.stockDocs.pzk.kind')}>
            <Select
              value={correction.costKind}
              onValueChange={costKind => setCorrection({ costKind: costKind as AdditionalCostKind })}
            >
              <SelectTrigger className='w-full min-w-0'>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {ADDITIONAL_COST_KINDS.map(kind => (
                  <SelectItem key={kind} value={kind}>
                    {t(`warehouse.stockDocs.pzk.kinds.${kind}`)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
          <Field label={t('warehouse.stockDocs.pzk.amount')}>
            <Input
              inputMode='decimal'
              value={correction.amount}
              onChange={e => setCorrection({ amount: e.target.value })}
              onBlur={() => {
                const parsed = parseDecimal(correction.amount);
                if (parsed !== null) {
                  setCorrection({ amount: `${parsed > 0 ? '+' : ''}${parsed.toFixed(2).replace('.', ',')}` });
                }
              }}
              suffix='zł'
              placeholder='+0,00'
              aria-invalid={correction.amount !== '' && amount === null}
            />
          </Field>
          <Field label={t('warehouse.stockDocs.pzk.key')}>
            <Select value={correction.key} onValueChange={key => setCorrection({ key: key as CostAllocationKey })}>
              <SelectTrigger className='w-full min-w-0'>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {KEYS.map(key => (
                  <SelectItem key={key} value={key}>
                    {t(`warehouse.stockDocs.costs.keys.${key}`)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
        </div>
      </Section>

      {!bannerVariant && first ? (
        <Alert tone='info'>
          <Info aria-hidden />
          <AlertTitle>{t('warehouse.stockDocs.pzk.issuedAlert.title')}</AlertTitle>
          <AlertDescription>
            {t('warehouse.stockDocs.pzk.issuedAlert.description', {
              batch: first.batchNo,
              issued: formatNumber(first.issuedQuantity),
              received: formatNumber(first.receivedQuantity),
            })}
          </AlertDescription>
        </Alert>
      ) : null}

      <Section title={t('warehouse.stockDocs.pzk.effect')}>
        <DataTable
          label={t('warehouse.stockDocs.pzk.effect')}
          columns={columns}
          data={rows}
          getRowId={r => r.id}
          stickyHeader={false}
          loading={Boolean(input.refDocNo) && (documents.isLoading || batches.isLoading)}
          loadingRows={3}
          empty={
            <p className='type-body px-4 py-6 text-center text-muted-foreground'>
              {t('warehouse.stockDocs.pzk.effectEmpty')}
            </p>
          }
        />
      </Section>

      {[...orders.entries()].map(([orderNo, value]) => (
        <p
          key={orderNo}
          className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'
        >
          <TrendingDown aria-hidden className='size-4 shrink-0' />
          {t('warehouse.stockDocs.pzk.orderNote', {
            order: orderNo,
            amount: `${value >= 0 ? '+' : '−'}${formatMoney(Math.abs(value).toFixed(2))}`,
          })}
        </p>
      ))}
    </>
  );
}
