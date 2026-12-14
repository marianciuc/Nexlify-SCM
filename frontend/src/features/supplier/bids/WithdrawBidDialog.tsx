import { Clock, Undo2 } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { useWithdrawBidMutation, type SellerBid } from '@/api/rfq';
import { InfoNote } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { apiErrorCode } from '@/lib/api-error-copy';
import { formatMoney, formatTime, formatWeekdayDate } from '@/lib/format';


/** DLG-213 Wycofaj ofertę (84 DLG-213.01 Wycofaj ofertę → toast, .02 Nie wycofuj). */
export function WithdrawBidDialog({
  bid,
  deadline,
  open,
  onOpenChange,
}: {
  bid: SellerBid | null;
  deadline: string | undefined;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const { t } = useTranslation();
  const withdraw = useWithdrawBidMutation();
  const code = apiErrorCode(withdraw.error);
  return (
    <FormDialog
      open={open && Boolean(bid)}
      onOpenChange={(next) => {
        if (!next) withdraw.reset();
        onOpenChange(next);
      }}
      destructive
      title={t('supplier.sales.withdraw.title')}
      description={bid ? t('supplier.sales.withdraw.description', { number: bid.rfqNumber, total: formatMoney(bid.total) }) : undefined}
      cancelLabel={t('supplier.sales.withdraw.cancel')}
      submitLabel={
        <>
          <Undo2 aria-hidden />
          {t('supplier.sales.withdraw.confirm')}
        </>
      }
      submitting={withdraw.isPending}
      error={
        code
          ? {
              title: t(`supplier.sales.errors.${code}.title`, { defaultValue: t('supplier.sales.common.errorTitle') }),
              description: t(`supplier.sales.errors.${code}.text`, { defaultValue: t('supplier.sales.errors.generic') }),
            }
          : null
      }
      onSubmit={(event) => {
        event.preventDefault();
        if (!bid) return;
        withdraw.mutate(bid.id, {
          onSuccess: () => {
            toast.success(t('supplier.sales.withdraw.done'));
            onOpenChange(false);
          },
        });
      }}
    >
      <KeyValueList density='flush'
        items={[
          { label: t('supplier.sales.withdraw.deadline'), value: deadline ? `${formatWeekdayDate(deadline)}, ${formatTime(deadline)}` : '—' },
          { label: t('supplier.sales.withdraw.after'), value: t('supplier.sales.withdraw.afterValue') },
          { label: t('supplier.sales.withdraw.buyer'), value: t('supplier.sales.withdraw.buyerValue') },
        ]}
      />
      <InfoNote icon={Clock}>{t('supplier.sales.withdraw.note')}</InfoNote>
    </FormDialog>
  );
}
