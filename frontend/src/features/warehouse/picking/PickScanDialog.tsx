import { CircleCheck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useConfirmPickMutation, type FulfillmentOrder, type PickLine } from '@/api/warehouse';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { formatNumber } from '@/lib/format';

import { useWarehouseError } from '../shared/errors';
import { ScanDialog } from '../shared/ScanDialog';

export interface PickScanDialogProps {
  order: FulfillmentOrder;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/**
 * SCR-317.02 → DLG-207: scan the batch label of the next line (or confirm it by hand, with a lower
 * quantity for a partial pick). Every confirmation updates the pick list and moves the order to IN_PROCESSING.
 */
export function PickScanDialog({ order, open, onOpenChange }: PickScanDialogProps) {
  const { t } = useTranslation();
  const mutation = useConfirmPickMutation();
  const toError = useWarehouseError();
  const pending = order.lines.filter(l => l.status !== 'PICKED');

  const confirm = (line: PickLine, quantity: number) =>
    mutation.mutate(
      { orderId: order.id, lineId: line.id, quantity },
      {
        onSuccess: () =>
          toast.success(
            t('warehouse.pickScan.done', { product: line.productName, qty: formatNumber(quantity) })
          ),
        onError: error => {
          const text = toError(error);
          if (text) toast.error(text.title);
        },
      }
    );

  return (
    <ScanDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.pickScan.title')}
      description={t('warehouse.pickScan.description')}
      hint={t('warehouse.pickScan.hint')}
      isValidFormat={code => code.trim().length >= 3}
      validate={code =>
        pending.some(
          l => l.batchNo.replace(/\W/g, '').toUpperCase() === code.replace(/\W/g, '').toUpperCase()
        )
          ? null
          : t('warehouse.pickScan.wrongCode', { code })
      }
      onDetected={code => {
        const line = pending.find(
          l => l.batchNo.replace(/\W/g, '').toUpperCase() === code.replace(/\W/g, '').toUpperCase()
        );
        if (line) confirm(line, line.quantity);
      }}
    >
      {pending.length === 0 ? (
        <p className='type-body flex items-center gap-2 text-status-success-fg'>
          <CircleCheck aria-hidden className='size-4' />
          {t('warehouse.pickScan.allPicked')}
        </p>
      ) : (
        <section aria-label={t('warehouse.pickScan.pendingTitle')} className='flex flex-col gap-2'>
          <h3 className='type-body-strong text-foreground'>
            {t('warehouse.pickScan.pendingTitle')}
          </h3>
          <ul className='flex flex-col divide-y divide-border rounded-lg border border-border'>
            {pending.map(line => (
              <PendingLine
                key={line.id}
                line={line}
                busy={mutation.isPending}
                onConfirm={qty => confirm(line, qty)}
              />
            ))}
          </ul>
        </section>
      )}
    </ScanDialog>
  );
}

function PendingLine({
  line,
  busy,
  onConfirm,
}: {
  line: PickLine;
  busy: boolean;
  onConfirm: (qty: number) => void;
}) {
  const { t } = useTranslation();
  const [qty, setQty] = React.useState(line.quantity);
  return (
    <li className='flex flex-wrap items-center gap-3 px-3 py-2'>
      <div className='flex min-w-0 flex-1 flex-col'>
        <span className='type-body-strong truncate text-foreground'>{line.productName}</span>
        <span className='type-caption text-muted-foreground'>
          <span className='font-mono'>{line.batchNo}</span> ·{' '}
          <span className='font-mono'>{line.location}</span> ·{' '}
          {t('warehouse.pickScan.toPick', { qty: formatNumber(line.quantity) })}
        </span>
      </div>
      <NumberStepper
        value={qty}
        onValueChange={setQty}
        min={0}
        max={line.quantity}
        hint={null}
        unit={t('warehouse.common.pcs')}
        aria-label={t('warehouse.pickScan.quantity', { product: line.productName })}
        className='w-36'
      />
      <Button size='sm' disabled={busy || qty <= 0} onClick={() => onConfirm(qty)}>
        {t('warehouse.pickScan.confirm')}
      </Button>
    </li>
  );
}
