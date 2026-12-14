import { Info, Truck } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { ISSUE_REASONS, RECEIPT_REASONS, TRANSFER_TRANSPORTS, type StockDocInput } from '@/api/warehouse/documents';
import { InfoNote } from '@/components/feedback/Notice';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { Section } from '@/components/layout/Section';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { fromIsoDay, toIsoDay } from '@/lib/format';

import { useWarehouseOptions } from '../shared/warehouse-options';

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
  const { options } = useWarehouseOptions();
  return (
    <Select value={value ?? ''} onValueChange={onChange}>
      <SelectTrigger className='w-full min-w-0 sm:max-w-60'>
        <SelectValue />
      </SelectTrigger>
      <SelectContent>
        {options
          .filter(w => w.code !== exclude)
          .map(w => (
            <SelectItem key={w.code} value={w.code}>
              {w.code} · {w.name}
            </SelectItem>
          ))}
      </SelectContent>
    </Select>
  );
}

/** SCR-308 Dokument RW / PW / MM — one template, header fields depend on the type (SCR-308.01). */
export function InternalDocumentForm({ input, update, lines }: InternalDocumentFormProps) {
  const { t } = useTranslation();
  const { options: warehouseOptions } = useWarehouseOptions();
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
                      ? warehouseOptions.find(w => w.code !== warehouseCode)?.code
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
              value={input.date ? fromIsoDay(input.date) : undefined}
              onChange={date => date && update({ date: toIsoDay(date) })}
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

      <InfoNote icon={NoteIcon} iconClassName='mt-0'>{t(`warehouse.stockDocs.internal.note.${type}`)}</InfoNote>
    </>
  );
}
