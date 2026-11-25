import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useReceiveTransferMutation, type WarehouseTransfer } from '@/api/warehouse/transfers';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Textarea } from '@/components/ui/textarea';

import { useWarehouseError } from '../shared/errors';

export interface ReportDiscrepancyDialogProps {
  transfer: WarehouseTransfer;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** SCR-314.02 Zgłoś rozbieżność: received quantity lower than issued → RECEIVED_WITH_DISCREPANCY. */
export function ReportDiscrepancyDialog({ transfer, open, onOpenChange }: ReportDiscrepancyDialogProps) {
  const { t } = useTranslation();
  const mutation = useReceiveTransferMutation();
  const toError = useWarehouseError();
  const [received, setReceived] = React.useState(transfer.quantity - 1);
  const [note, setNote] = React.useState('');

  React.useEffect(() => {
    if (!open) return;
    setReceived(transfer.quantity - 1);
    setNote('');
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open]);

  const valid = received >= 0 && received < transfer.quantity;
  const submit = () => {
    if (!valid) return;
    mutation.mutate(
      { id: transfer.id, receivedQuantity: received, note: note.trim() || undefined },
      {
        onSuccess: () => {
          toast.warning(t('warehouse.transfers.discrepancyDialog.done'));
          onOpenChange(false);
        },
      }
    );
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.transfers.discrepancyDialog.title')}
      description={t('warehouse.transfers.discrepancyDialog.description', {
        number: transfer.number,
        count: transfer.quantity,
      })}
      submitLabel={t('warehouse.transfers.discrepancyDialog.submit')}
      onSubmit={submit}
      submitting={mutation.isPending}
      submitDisabled={!valid}
      error={toError(mutation.error)}
    >
      <Field label={t('warehouse.transfers.discrepancyDialog.received')} required>
        <NumberStepper
          value={received}
          onValueChange={setReceived}
          min={0}
          max={transfer.quantity - 1}
          unit={t('warehouse.common.pcs')}
          hint={t('warehouse.transfers.discrepancyDialog.missing', {
            count: Math.max(transfer.quantity - received, 0),
          })}
          aria-label={t('warehouse.transfers.discrepancyDialog.received')}
        />
      </Field>
      <Field label={t('warehouse.transfers.discrepancyDialog.note')}>
        <Textarea value={note} onChange={event => setNote(event.target.value)} maxLength={500} />
      </Field>
    </FormDialog>
  );
}
