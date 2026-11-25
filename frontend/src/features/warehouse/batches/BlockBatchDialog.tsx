import { Boxes, Lock, PackageMinus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useBlockBatchMutation, type Batch } from '@/api/warehouse/batches';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { RadioCard, RadioCardGroup } from '@/components/forms/RadioCard';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { Textarea } from '@/components/ui/textarea';
import { formatQuantity } from '@/lib/format';

import { useWarehouseError } from '../shared/errors';

export const BLOCK_REASONS = [
  'QUALITY_CLAIM',
  'QUALITY_CONTROL',
  'DAMAGE',
  'EXPIRY',
  'OTHER',
] as const;
type BlockReason = (typeof BLOCK_REASONS)[number];
const NOTE_LIMIT = 500;

export interface BlockBatchDialogProps {
  batch: Batch | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-303 Zablokuj partię (84 DLG-303.01 Zablokuj → toast „Partia zablokowana”, .02 Anuluj). */
export function BlockBatchDialog({ batch, open, onOpenChange }: BlockBatchDialogProps) {
  const { t } = useTranslation();
  const mutation = useBlockBatchMutation();
  const toError = useWarehouseError();
  const [scope, setScope] = React.useState<'all' | 'part'>('all');
  const [quantity, setQuantity] = React.useState(1);
  const [reason, setReason] = React.useState<BlockReason | ''>('');
  const [note, setNote] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (open && batch) {
      setScope('all');
      setQuantity(Math.max(1, Math.min(batch.onHand, batch.blocked || 1)));
      setReason('');
      setNote('');
      setSubmitted(false);
      mutation.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open, batch?.id]);

  if (!batch) return null;
  const onHand = formatQuantity(batch.onHand);
  const partValid = Number.isFinite(quantity) && quantity >= 1 && quantity <= batch.onHand;

  const submit = () => {
    setSubmitted(true);
    if (!reason || (scope === 'part' && !partValid)) return;
    mutation.mutate(
      {
        id: batch.id,
        quantity: scope === 'all' ? batch.onHand : quantity,
        reason: t(`warehouse.batches.block.reasons.${reason}`),
        note: note.trim() || undefined,
      },
      {
        onSuccess: () => {
          toast.success(t('warehouse.batches.block.done'));
          onOpenChange(false);
        },
      }
    );
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.batches.block.title')}
      description={t('warehouse.batches.block.description', {
        batch: batch.batchNo,
        product: batch.productName,
        qty: onHand,
      })}
      submitLabel={
        <>
          <Lock aria-hidden />
          {t('warehouse.batches.block.submit')}
        </>
      }
      destructive
      onSubmit={submit}
      submitting={mutation.isPending}
      error={toError(mutation.error)}
    >
      <fieldset className='flex flex-col gap-2'>
        <legend className='type-body-strong mb-2 text-foreground'>
          {t('warehouse.batches.block.scope')}
        </legend>
        <RadioCardGroup value={scope} onValueChange={v => setScope(v as 'all' | 'part')}>
          <RadioCard
            value='all'
            icon={Boxes}
            title={t('warehouse.batches.block.all')}
            description={onHand}
          />
          <RadioCard
            value='part'
            icon={PackageMinus}
            title={t('warehouse.batches.block.part')}
            description={t('warehouse.batches.block.partHint')}
          />
        </RadioCardGroup>
      </fieldset>
      {scope === 'part' ? (
        <Field label={t('warehouse.batches.block.quantity')} required>
          <NumberStepper
            value={quantity}
            onValueChange={setQuantity}
            min={1}
            max={batch.onHand}
            unit={t('warehouse.common.pcs')}
            hint={t('warehouse.batches.block.quantityHint', { qty: onHand })}
            aria-label={t('warehouse.batches.block.quantity')}
          />
        </Field>
      ) : null}
      <Field
        label={t('warehouse.batches.block.reason')}
        required
        error={submitted && !reason ? t('warehouse.batches.block.reasonRequired') : undefined}
      >
        <Select value={reason} onValueChange={v => setReason(v as BlockReason)}>
          <SelectTrigger className='w-full sm:w-72'>
            <SelectValue placeholder={t('warehouse.batches.block.reasonPlaceholder')} />
          </SelectTrigger>
          <SelectContent>
            {BLOCK_REASONS.map(code => (
              <SelectItem key={code} value={code}>
                {t(`warehouse.batches.block.reasons.${code}`)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <Field label={t('warehouse.batches.block.note')} hint={`${note.length} / ${NOTE_LIMIT}`}>
        <Textarea
          value={note}
          onChange={e => setNote(e.target.value.slice(0, NOTE_LIMIT))}
          rows={3}
          placeholder={t('warehouse.batches.block.notePlaceholder')}
        />
      </Field>
      <p className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
        <Lock aria-hidden className='mt-0.5 size-4 shrink-0' />
        {t('warehouse.batches.block.hint')}
      </p>
    </FormDialog>
  );
}
