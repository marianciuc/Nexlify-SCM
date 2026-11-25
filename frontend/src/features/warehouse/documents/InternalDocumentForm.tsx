import { Info, Truck } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { WAREHOUSE_NAMES } from '@/api/warehouse/batches';
import {
  ISSUE_REASONS,
  RECEIPT_REASONS,
  TRANSFER_TRANSPORTS,
  WAREHOUSE_CODES,
  type StockDocInput,
} from '@/api/warehouse/documents';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { Section } from '@/components/layout/Section';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';

import { fromIsoDate, toIsoDate } from './form-model';
import { LinesSection, type LinesController } from './LinesTable';

export interface InternalDocumentFormProps {
  input: StockDocInput;
  update: (patch: Partial<StockDocInput>) => void;
  lines: LinesController;
}

function WarehouseSelect({
  value,
  onChange,
  exclude,
}: {
  value: string | undefined;
  onChange: (code: string) => void;
  exclude?: string;
}) {
  return (
    <Select value={value ?? ''} onValueChange={onChange}>
      <SelectTrigger className='w-full min-w-0 sm:max-w-60'>
        <SelectValue />
      </SelectTrigger>
      <SelectContent>
        {WAREHOUSE_CODES.filter(code => code !== exclude).map(code => (
          <SelectItem key={code} value={code}>
            {code} · {WAREHOUSE_NAMES[code]}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  );
}

/** SCR-308 Dokument RW / PW / MM — one template, header fields depend on the type (SCR-308.01). */
export function InternalDocumentForm({ input, update, lines }: InternalDocumentFormProps) {
  const { t } = useTranslation();
  const type = input.type as 'RW' | 'PW' | 'MM';
  const reasons = type === 'RW' ? ISSUE_REASONS : RECEIPT_REASONS;
  const NoteIcon = type === 'MM' ? Truck : Info;

  return (
    <>
      <Section title={t('warehouse.stockDocs.internal.header', { type })}>
        <div className='grid gap-4 sm:grid-cols-2'>
          <Field label={t(`warehouse.stockDocs.internal.${type === 'MM' ? 'source' : 'warehouse'}`)} required>
            <WarehouseSelect
              value={input.warehouseCode}
              onChange={warehouseCode =>
                update({
                  warehouseCode,
                  targetWarehouseCode:
                    type === 'MM' && input.targetWarehouseCode === warehouseCode
                      ? WAREHOUSE_CODES.find(code => code !== warehouseCode)
                      : input.targetWarehouseCode,
                })
              }
            />
          </Field>
          {type === 'MM' ? (
            <Field label={t('warehouse.stockDocs.internal.target')} required>
              <WarehouseSelect
                value={input.targetWarehouseCode}
                exclude={input.warehouseCode}
                onChange={targetWarehouseCode => update({ targetWarehouseCode })}
              />
            </Field>
          ) : (
            <Field label={t(`warehouse.stockDocs.internal.reason.${type}`)} required>
              <Select
                value={input.reason ?? ''}
                onValueChange={reason => update({ reason: reason as StockDocInput['reason'] })}
              >
                <SelectTrigger className='w-full min-w-0 sm:max-w-60'>
                  <SelectValue placeholder={t('warehouse.stockDocs.internal.reasonPlaceholder')} />
                </SelectTrigger>
                <SelectContent>
                  {reasons.map(reason => (
                    <SelectItem key={reason} value={reason}>
                      {t(`warehouse.stockDocs.reasons.${reason}`)}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </Field>
          )}
          <Field label={t(`warehouse.stockDocs.internal.date.${type}`)}>
            <DatePicker
              mode='single'
              value={fromIsoDate(input.date)}
              onChange={date => date && update({ date: toIsoDate(date) })}
            />
          </Field>
          {type === 'MM' ? (
            <Field label={t('warehouse.stockDocs.internal.transport')}>
              <Select
                value={input.transport ?? 'PLATFORM_TRIP'}
                onValueChange={transport => update({ transport: transport as StockDocInput['transport'] })}
              >
                <SelectTrigger className='w-full min-w-0 sm:max-w-60'>
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  {TRANSFER_TRANSPORTS.map(transport => (
                    <SelectItem key={transport} value={transport}>
                      {t(`warehouse.stockDocs.transports.${transport}`)}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </Field>
          ) : null}
        </div>
      </Section>

      <LinesSection variant='plain' {...lines} />

      <p className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
        <NoteIcon aria-hidden className='size-4 shrink-0' />
        {t(`warehouse.stockDocs.internal.note.${type}`)}
      </p>
    </>
  );
}
