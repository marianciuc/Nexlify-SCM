import { CircleAlert, Pencil, Plus, Trash2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useProductUnitsQuery,
  useSaveProductUnitsMutation,
  useUnitsQuery,
  type ProductUnitView,
  type ProductView,
} from '@/api/warehouse/products';
import { Field } from '@/components/forms/FormField';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatNumber } from '@/lib/format';

import { useWarehouseError } from '../shared/errors';

interface Row {
  key: string;
  unitCode: string;
  factor: string;
  gtin: string;
}

let rowSeq = 0;
const newRow = (unitCode = '', factor = '', gtin = ''): Row => ({ key: `u${(rowSeq += 1)}`, unitCode, factor, gtin });

export interface ProductUnitsSectionProps {
  product: ProductView;
  canEdit: boolean;
}

/** Base unit and the additional units of a product (`1 karton = 12 szt.`); stock stays in the base unit. */
export function ProductUnitsSection({ product, canEdit }: ProductUnitsSectionProps) {
  const { t } = useTranslation();
  const units = useProductUnitsQuery(product.id);
  const dictionary = useUnitsQuery();
  const mutation = useSaveProductUnitsMutation();
  const toError = useWarehouseError();
  const [rows, setRows] = React.useState<Row[] | null>(null);
  const [submitted, setSubmitted] = React.useState(false);

  const edit = () => {
    mutation.reset();
    setSubmitted(false);
    setRows((units.data ?? []).map(u => newRow(u.unitCode, String(u.factor), u.gtin ?? '')));
  };
  const patch = (key: string, change: Partial<Row>) =>
    setRows(prev => prev?.map(r => (r.key === key ? { ...r, ...change } : r)) ?? null);

  const available = (dictionary.data ?? []).filter(u => u.code !== product.baseUnit);
  const factorOk = (text: string) => /^\d+$/.test(text.trim()) && Number(text) >= 2;
  const invalid = (rows ?? []).some(r => !r.unitCode || !factorOk(r.factor));
  const duplicate = (rows ?? []).some((r, i) => r.unitCode && rows!.findIndex(o => o.unitCode === r.unitCode) !== i);

  const save = () => {
    setSubmitted(true);
    if (!rows || invalid || duplicate) return;
    mutation.mutate(
      {
        productId: product.id,
        units: rows.map(r => ({ unitCode: r.unitCode, factor: Number(r.factor), gtin: r.gtin.trim() || null })),
      },
      {
        onSuccess: () => {
          toast.success(t('warehouse.products.units.saved'));
          setRows(null);
        },
      }
    );
  };

  const error = toError(mutation.error);
  const additional: ProductUnitView[] = units.data ?? [];

  return (
    <Section
      title={t('warehouse.products.units.title')}
      description={t('warehouse.products.units.description')}
      actions={
        canEdit && rows === null ? (
          <Button variant='outline' size='sm' onClick={edit} disabled={units.isLoading}>
            <Pencil aria-hidden />
            {t('warehouse.products.units.edit')}
          </Button>
        ) : undefined
      }
    >
      {rows === null ? (
        <dl className='flex flex-col gap-1'>
          <div className='flex flex-wrap gap-x-4 py-1'>
            <dt className='text-muted-foreground'>{t('warehouse.products.units.base')}</dt>
            <dd className='type-body-strong ml-auto'>{product.baseUnitLabel}</dd>
          </div>
          {additional.length === 0 ? (
            <p className='type-caption text-muted-foreground'>{t('warehouse.products.units.none')}</p>
          ) : (
            additional.map(u => (
              <div key={u.unitCode} className='flex flex-wrap gap-x-4 py-1'>
                <dt className='text-muted-foreground'>{`1 ${u.label}`}</dt>
                <dd className='type-body-strong ml-auto'>
                  {`= ${formatNumber(u.factor)} ${product.baseUnitLabel}`}
                  {u.gtin ? <span className='type-mono ml-3 text-muted-foreground'>{`GTIN ${u.gtin}`}</span> : null}
                </dd>
              </div>
            ))
          )}
        </dl>
      ) : (
        <div className='flex flex-col gap-4'>
          {error ? (
            <Alert tone='danger' data-error-code={error.code}>
              <CircleAlert aria-hidden />
              <AlertTitle>{error.title}</AlertTitle>
              <AlertDescription>{error.description}</AlertDescription>
            </Alert>
          ) : null}
          {rows.map((row, index) => (
            <div key={row.key} className='grid items-start gap-3 sm:grid-cols-[minmax(0,1fr)_120px_minmax(0,1fr)_auto]'>
              <Field label={t('warehouse.products.units.unit')} error={submitted && !row.unitCode ? t('warehouse.products.dialog.required') : undefined}>
                <Select value={row.unitCode} onValueChange={v => patch(row.key, { unitCode: v })}>
                  <SelectTrigger className='w-full min-w-0' aria-label={t('warehouse.products.units.unit')}>
                    <SelectValue placeholder={t('warehouse.products.units.unitPlaceholder')} />
                  </SelectTrigger>
                  <SelectContent>
                    {available.map(u => (
                      <SelectItem key={u.code} value={u.code}>
                        {u.label}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </Field>
              <Field
                label={t('warehouse.products.units.factor', { unit: product.baseUnitLabel })}
                error={submitted && !factorOk(row.factor) ? t('warehouse.products.units.factorInvalid') : undefined}
              >
                <Input inputMode='numeric' value={row.factor} onChange={e => patch(row.key, { factor: e.target.value })} />
              </Field>
              <Field label={t('warehouse.products.units.gtin')}>
                <Input className='font-mono' inputMode='numeric' value={row.gtin} onChange={e => patch(row.key, { gtin: e.target.value })} />
              </Field>
              <Button
                type='button'
                variant='ghost'
                size='icon'
                className='mt-6'
                aria-label={t('warehouse.products.units.remove', { n: index + 1 })}
                onClick={() => setRows(prev => prev?.filter(r => r.key !== row.key) ?? null)}
              >
                <Trash2 aria-hidden />
              </Button>
            </div>
          ))}
          {submitted && duplicate ? (
            <p role='alert' className='type-caption text-destructive'>
              {t('warehouse.products.units.duplicate')}
            </p>
          ) : null}
          <div className='flex flex-wrap items-center gap-2'>
            <Button type='button' variant='outline' size='sm' onClick={() => setRows(prev => [...(prev ?? []), newRow()])}>
              <Plus aria-hidden />
              {t('warehouse.products.units.add')}
            </Button>
            <div className='ml-auto flex gap-2'>
              <Button type='button' variant='outline' onClick={() => setRows(null)} disabled={mutation.isPending}>
                {t('dialog.cancel')}
              </Button>
              <Button type='button' onClick={save} loading={mutation.isPending}>
                {t('warehouse.products.units.save')}
              </Button>
            </div>
          </div>
        </div>
      )}
    </Section>
  );
}
