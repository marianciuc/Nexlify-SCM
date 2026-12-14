import { Info, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { useRejectRebalanceMutation } from '@/api/warehouse/rebalance';
import { InfoNote } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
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

import type { RebalanceDialogProps } from './AcceptRebalanceDialog';

const REASONS = ['PROMOTION', 'RESERVED', 'PRICE', 'OTHER'] as const;
const MAX_COMMENT = 500;

/** DLG-312 Odrzuć propozycję (84 DLG-312.01 → toast „Odrzucono propozycję”, .02 Anuluj). */
export function RejectProposalDialog({ proposal, open, onOpenChange, onStale }: RebalanceDialogProps) {
  const { t } = useTranslation();
  const mutation = useRejectRebalanceMutation();
  const toError = useWarehouseError();
  const [reason, setReason] = React.useState('');
  const [comment, setComment] = React.useState('');

  React.useEffect(() => {
    if (!open) return;
    setReason('');
    setComment('');
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open]);

  const submit = () =>
    mutation.mutate(
      { id: proposal.id, reason: reason || undefined, comment: comment.trim() || undefined },
      {
        onSuccess: () => {
          toast.success(t('warehouse.rebalance.reject.done'));
          onOpenChange(false);
        },
        onError: error => {
          if (isApiError(error) && error.code === 'PROPOSAL_STALE') {
            mutation.reset();
            onOpenChange(false);
            onStale();
          }
        },
      }
    );

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.rebalance.reject.title')}
      description={t('warehouse.rebalance.reject.description', {
        quantity: formatQuantity(proposal.quantity),
        product: proposal.productName,
        from: proposal.donor.warehouseCode,
        to: proposal.recipient.warehouseCode,
      })}
      submitLabel={
        <>
          <X aria-hidden />
          {t('warehouse.rebalance.reject.submit')}
        </>
      }
      destructive
      onSubmit={submit}
      submitting={mutation.isPending}
      error={toError(mutation.error)}
    >
      <Field label={t('warehouse.rebalance.reject.reason')} className='sm:max-w-60'>
        <Select value={reason} onValueChange={setReason}>
          <SelectTrigger className='w-full min-w-0 [&>span]:min-w-0 [&>span]:truncate'>
            <SelectValue placeholder={t('warehouse.rebalance.reject.reasonPlaceholder')} />
          </SelectTrigger>
          <SelectContent>
            {REASONS.map(code => (
              <SelectItem key={code} value={code}>
                {t(`warehouse.rebalance.reject.reasons.${code}`)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <Field
        label={t('warehouse.rebalance.reject.comment')}
        hint={t('warehouse.rebalance.reject.counter', { count: comment.length, max: MAX_COMMENT })}
      >
        <Textarea value={comment} onChange={event => setComment(event.target.value)} maxLength={MAX_COMMENT} />
      </Field>
      <InfoNote icon={Info}>{t('warehouse.rebalance.reject.note')}</InfoNote>
    </FormDialog>
  );
}
