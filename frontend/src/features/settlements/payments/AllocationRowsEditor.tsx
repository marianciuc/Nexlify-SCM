import { useTranslation } from 'react-i18next';

import { fromGrosze, toGrosze } from '@/api/billing/invoice-money';
import type { OpenItemView } from '@/api/billing/settlements-types';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatDate, formatMoney } from '@/lib/format';
import { cn } from '@/lib/utils';

import { normalizeMoney, remaining, type AllocationFormRow } from './payment-dialog-model';

export interface AllocationRowsEditorProps {
  /** Open items of the counterparty on the payment's side (positive `open` only). */
  items: OpenItemView[];
  rows: AllocationFormRow[];
  /** The payment amount as typed: "Całość" fills at most what is left of it. */
  amount: string;
  disabled?: boolean;
  /** Message under the amount field of a document (by id), e.g. "above what is still payable". */
  rowErrors?: Readonly<Record<string, string>>;
  onChange: (rows: AllocationFormRow[]) => void;
}

/** One amount field per open item of the counterparty; the rows with an amount become the payment's allocations. */
export function AllocationRowsEditor({ items, rows, amount, disabled, rowErrors, onChange }: AllocationRowsEditorProps) {
  const { t } = useTranslation();
  const amountOf = (item: OpenItemView) => rows.find(r => r.targetId === item.id)?.amount ?? '';
  const set = (item: OpenItemView, value: string) => {
    const others = rows.filter(r => r.targetId !== item.id);
    onChange(value === '' ? others : [...others, { targetType: item.targetType, targetId: item.id, amount: value }]);
  };
  const fillWhole = (item: OpenItemView) => {
    const others = rows.filter(r => r.targetId !== item.id);
    const left = toGrosze(remaining(amount, others)) ?? 0n;
    const open = toGrosze(item.open) ?? 0n;
    const part = left < open ? left : open;
    set(item, part > 0n ? fromGrosze(part) : '');
  };
  const above = (item: OpenItemView) => {
    const typed = normalizeMoney(amountOf(item));
    return typed !== null && (toGrosze(typed) ?? 0n) > (toGrosze(item.open) ?? 0n);
  };

  return (
    <div className='overflow-hidden rounded-md border border-border' data-testid='allocation-rows'>
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>{t('settlement.payment.alloc.document')}</TableHead>
            <TableHead className='text-right'>{t('settlement.payment.alloc.open')}</TableHead>
            <TableHead className='w-44 text-right'>{t('settlement.payment.alloc.amount')}</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {items.map(item => (
            <TableRow key={item.id} data-testid={`alloc-${item.id}`}>
              <TableCell>
                <span className='type-mono block'>{item.number}</span>
                <span className={cn('type-caption block', (item.daysOverdue ?? 0) > 0 ? 'text-status-danger-fg' : 'text-muted-foreground')}>
                  {item.dueDate
                    ? t(item.daysOverdue && item.daysOverdue > 0 ? 'settlement.payment.alloc.overdue' : 'settlement.payment.alloc.due', {
                        date: formatDate(item.dueDate),
                        days: item.daysOverdue ?? 0,
                      })
                    : t('settlement.payment.alloc.noDue')}
                </span>
              </TableCell>
              <TableCell className='text-right tabular-nums'>{formatMoney(item.open)}</TableCell>
              <TableCell>
                <div className='flex items-center justify-end gap-1.5'>
                  <Button
                    type='button'
                    variant='outline'
                    size='sm'
                    disabled={disabled}
                    onClick={() => fillWhole(item)}
                    aria-label={t('settlement.payment.alloc.wholeFor', { number: item.number })}
                  >
                    {t('settlement.payment.alloc.whole')}
                  </Button>
                  <Input
                    value={amountOf(item)}
                    onChange={e => set(item, e.target.value)}
                    disabled={disabled}
                    inputMode='decimal'
                    aria-label={t('settlement.payment.alloc.amountFor', { number: item.number })}
                    aria-invalid={above(item) || rowErrors?.[item.id] !== undefined || undefined}
                    className='w-28 text-right tabular-nums'
                  />
                </div>
                {rowErrors?.[item.id] ? (
                  <p role='alert' className='type-caption mt-1 text-right text-destructive'>
                    {rowErrors[item.id]}
                  </p>
                ) : null}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}
