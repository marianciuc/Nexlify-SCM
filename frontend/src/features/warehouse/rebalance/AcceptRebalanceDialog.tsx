import { useNavigate } from '@tanstack/react-router';
import { Check, Route } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { useAcceptRebalanceMutation, type RebalanceProposal } from '@/api/warehouse/rebalance';
import { nextTransferNumber } from '@/api/warehouse/transfers';
import { InfoNote } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { formatMoney, formatQuantity } from '@/lib/format';

import { useWarehouseError } from '../shared/errors';
import { transferPath } from '../transfers/transfers-model';

export interface RebalanceDialogProps {
  proposal: RebalanceProposal;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** 409 PROPOSAL_STALE — the screen shows the banner (SCR-315 X1). */
  onStale: () => void;
}

/** DLG-311 Akceptuj rebalansowanie (84 DLG-311.01 Akceptuj → SCR-314 of the new PROPOSED transfer). */
export function AcceptRebalanceDialog({ proposal, open, onOpenChange, onStale }: RebalanceDialogProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const mutation = useAcceptRebalanceMutation();
  const toError = useWarehouseError();
  const net = (Number(proposal.benefit) - Number(proposal.price)).toFixed(2);

  const submit = () =>
    mutation.mutate(
      { id: proposal.id },
      {
        onSuccess: transfer => {
          toast.success(t('warehouse.rebalance.accept.done', { number: transfer.number }));
          void navigate({ to: transferPath(transfer.id) });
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
      title={t('warehouse.rebalance.accept.title')}
      description={[
        proposal.productName,
        `${proposal.donor.warehouseCode} → ${proposal.recipient.warehouseCode}`,
        formatQuantity(proposal.quantity),
      ].join(' · ')}
      submitLabel={
        <>
          <Check aria-hidden />
          {t('warehouse.rebalance.accept.submit')}
        </>
      }
      onSubmit={submit}
      submitting={mutation.isPending}
      error={toError(mutation.error)}
    >
      <KeyValueList density='flush'
        items={[
          { label: t('warehouse.rebalance.accept.benefit'), value: formatMoney(proposal.benefit) },
          { label: t('warehouse.rebalance.price'), value: formatMoney(proposal.price) },
          {
            label: t('warehouse.rebalance.accept.result'),
            value: (
              <span className={Number(net) >= 0 ? 'text-status-success-fg' : 'text-status-danger-fg'}>
                {`${Number(net) >= 0 ? '+' : '−'}${formatMoney(net.replace('-', ''))}`}
              </span>
            ),
            separated: true,
            total: true,
          },
        ]}
      />
      <InfoNote icon={Route}>{t('warehouse.rebalance.accept.note', { number: nextTransferNumber() })}</InfoNote>
    </FormDialog>
  );
}
