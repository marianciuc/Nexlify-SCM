import { Truck, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useChangeBatchMutation, type PickLine } from '@/api/warehouse';
import { Field } from '@/components/forms/FormField';
import { RadioCard, RadioCardGroup } from '@/components/forms/RadioCard';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { formatNumber } from '@/lib/format';

import { useWarehouseError } from '../shared/errors';

const FEFO_REASONS = ['damaged', 'unreachable', 'customer', 'other'] as const;

const monthYear = (iso: string) => {
  const [y, m] = iso.split('-');
  return `${m}.${y}`;
};

export interface ChangeBatchDialogProps {
  orderId: string;
  line: PickLine | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-313 Zmień partię — manual batch with the FEFO deviation reason (84 DLG-313.01 / .02). */
export function ChangeBatchDialog({ orderId, line, open, onOpenChange }: ChangeBatchDialogProps) {
  const { t } = useTranslation();
  const mutation = useChangeBatchMutation();
  const toError = useWarehouseError();
  const [batchNo, setBatchNo] = React.useState('');
  const [reason, setReason] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (open && line) {
      setBatchNo(line.batchNo);
      setReason('');
      setSubmitted(false);
      mutation.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open, line?.id]);

  if (!line) return null;
  const fefoBatch = [...line.batchOptions]
    .filter(b => !b.blockedReason)
    .sort((a, b) => a.expiresAt.localeCompare(b.expiresAt))[0]?.batchNo;
  const deviates = batchNo !== fefoBatch;
  const reasonError =
    submitted && deviates && !reason ? t('warehouse.changeBatch.reasonRequired') : undefined;

  const submit = () => {
    setSubmitted(true);
    if (deviates && !reason) return;
    mutation.mutate(
      {
        orderId,
        lineId: line.id,
        batchNo,
        reason: reason ? t(`warehouse.changeBatch.reasons.${reason}`) : '',
      },
      {
        onSuccess: () => {
          toast.success(t('warehouse.changeBatch.done'));
          onOpenChange(false);
        },
      }
    );
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.changeBatch.title')}
      description={t('warehouse.changeBatch.description', {
        product: line.productName,
        qty: formatNumber(line.quantity),
      })}
      submitLabel={t('warehouse.changeBatch.submit')}
      onSubmit={submit}
      submitting={mutation.isPending}
      error={toError(mutation.error)}
    >
      <fieldset className='grid gap-2'>
        <legend className='type-body-strong mb-2 text-foreground'>
          {t('warehouse.changeBatch.batch')}
        </legend>
        <RadioCardGroup
          value={batchNo}
          onValueChange={setBatchNo}
          aria-label={t('warehouse.changeBatch.batch')}
        >
          {line.batchOptions.map(b => (
            <RadioCard
              key={b.batchNo}
              value={b.batchNo}
              disabled={Boolean(b.blockedReason)}
              icon={Truck}
              title={
                <span className='type-body-strong'>
                  {t('warehouse.changeBatch.option', {
                    batch: b.batchNo,
                    date: monthYear(b.expiresAt),
                  })}
                </span>
              }
              description={
                b.blockedReason ??
                t(
                  b.batchNo === fefoBatch
                    ? 'warehouse.changeBatch.optionFefo'
                    : 'warehouse.changeBatch.optionPlain',
                  {
                    qty: formatNumber(b.available),
                    location: b.location,
                  }
                )
              }
            />
          ))}
        </RadioCardGroup>
      </fieldset>
      {deviates ? (
        <>
          <Field label={t('warehouse.changeBatch.reason')} required error={reasonError}>
            <Select value={reason} onValueChange={setReason}>
              <SelectTrigger className='w-full sm:w-72'>
                <SelectValue placeholder={t('warehouse.changeBatch.reasonPlaceholder')} />
              </SelectTrigger>
              <SelectContent>
                {FEFO_REASONS.map(r => (
                  <SelectItem key={r} value={r}>
                    {t(`warehouse.changeBatch.reasons.${r}`)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
          <Alert tone='warning'>
            <TriangleAlert aria-hidden />
            <AlertTitle>{t('warehouse.changeBatch.warningTitle')}</AlertTitle>
            <AlertDescription>{t('warehouse.changeBatch.warningDescription')}</AlertDescription>
          </Alert>
        </>
      ) : null}
    </FormDialog>
  );
}
