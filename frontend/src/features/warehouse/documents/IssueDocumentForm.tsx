import { Info } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { StockDocInput } from '@/api/warehouse/documents';
import { InfoNote } from '@/components/feedback/Notice';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { Section } from '@/components/layout/Section';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { fromIsoDay, toIsoDay } from '@/lib/format';

import {
  DocumentCounterpartyField,
  OrderLinkText,
  type DocumentOrderLink,
} from '../../trade/DocumentCounterpartyField';
import { useWarehouseOptions } from '../shared/warehouse-options';

import { LinesSection, type LinesController } from './LinesTable';

export interface IssueDocumentFormProps {
  input: StockDocInput;
  update: (patch: Partial<StockDocInput>) => void;
  lines: LinesController;
  /** The sales order the WZ was created from: it fixes the counterparty and the warehouse. */
  orderLink?: DocumentOrderLink | null;
  canWrite?: boolean;
}

/**
 * WZ — external issue. Drafts come from a sales order ("Wydaj"): the operator picks the batches there, adding another
 * batch to an order line with "Dodaj partię". A plain WZ may name a counterparty from the directory.
 */
export function IssueDocumentForm({ input, update, lines, orderLink, canWrite = true }: IssueDocumentFormProps) {
  const { t } = useTranslation();
  const { options: warehouses } = useWarehouseOptions();
  return (
    <>
      <Section title={t('trade.docs.wz.header')}>
        <div className='grid gap-4 sm:grid-cols-2'>
          <Field label={t('trade.docs.wz.warehouse')}>
            <Select
              value={input.warehouseCode}
              onValueChange={warehouseCode => update({ warehouseCode })}
              disabled={Boolean(orderLink) || !canWrite}
            >
              <SelectTrigger className='w-full min-w-0 sm:max-w-60'>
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
          <Field label={t('trade.docs.wz.date')}>
            <DatePicker
              mode='single'
              value={input.date ? fromIsoDay(input.date) : undefined}
              onChange={date => date && update({ date: toIsoDay(date) })}
            />
          </Field>
          <DocumentCounterpartyField
            counterpartyId={input.counterpartyId}
            orderLink={orderLink}
            disabled={!canWrite}
            onChange={counterparty => update({ counterpartyId: counterparty?.id ?? null })}
          />
          {orderLink ? (
            <Field label={t('trade.docs.order')}>
              <p className='type-body flex h-9 items-center'>
                <OrderLinkText link={orderLink} />
              </p>
            </Field>
          ) : null}
        </div>
      </Section>

      <LinesSection variant='plain' {...lines} />

      <InfoNote icon={Info} iconClassName='mt-0'>
        {t('trade.docs.wz.note')}
      </InfoNote>
    </>
  );
}
