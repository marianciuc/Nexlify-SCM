import { Lock } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import {
  stocktakeTotals,
  usePostStocktakeMutation,
  type Stocktake,
} from '@/api/warehouse/stocktakes';
import { Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { formatMoney, formatQuantity } from '@/lib/format';

import { useWarehouseError } from '../shared/errors';

import { signedMoney } from './stocktake-model';

export interface PostStocktakeDialogProps {
  stocktake: Stocktake;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** 409 STOCKTAKE_SHORTAGE_RESERVED — the sheet shows the banner with the blocking line (SCR-312 X1). */
  onShortageReserved: () => void;
}

/** DLG-309 Zatwierdź inwentaryzację (84 DLG-309.01 → toast „Utworzono INW/…”, .02 Anuluj). */
export function PostStocktakeDialog({ stocktake, open, onOpenChange, onShortageReserved }: PostStocktakeDialogProps) {
  const { t } = useTranslation();
  const mutation = usePostStocktakeMutation();
  const toError = useWarehouseError();
  const totals = stocktakeTotals(stocktake);

  const submit = () =>
    mutation.mutate(
      { id: stocktake.id },
      {
        onSuccess: posted => {
          toast.success(t('warehouse.stocktake.post.done', { number: posted.number }));
          onOpenChange(false);
        },
        onError: error => {
          if (isApiError(error) && error.code === 'STOCKTAKE_SHORTAGE_RESERVED') {
            mutation.reset();
            onOpenChange(false);
            onShortageReserved();
          }
        },
      }
    );

  return (
    <FormDialog
      open={open}
      onOpenChange={next => {
        if (!next) mutation.reset();
        onOpenChange(next);
      }}
      title={t('warehouse.stocktake.post.title')}
      description={t('warehouse.stocktake.post.description', { number: stocktake.number })}
      submitLabel={
        <>
          <Lock aria-hidden />
          {t('warehouse.stocktake.post.submit')}
        </>
      }
      onSubmit={submit}
      submitting={mutation.isPending}
      error={toError(mutation.error)}
    >
      <KeyValueList density='flush'
        items={[
          {
            label: t('warehouse.stocktake.post.shortages'),
            value: (
              <span className='text-status-danger-fg'>
                {`${formatQuantity(totals.shortageQty)} · ${signedMoney(totals.shortageValue, formatMoney)}`}
              </span>
            ),
          },
          {
            label: t('warehouse.stocktake.post.surpluses'),
            value: (
              <span className='text-status-success-fg'>
                {`${formatQuantity(totals.surplusQty)} · ${signedMoney(totals.surplusValue, formatMoney, true)}`}
              </span>
            ),
          },
          {
            label: t('warehouse.stocktake.post.result'),
            value: signedMoney(totals.result, formatMoney, true),
            separated: true,
            total: true,
          },
          {
            label: t('warehouse.stocktake.post.document'),
            value: <span className='type-mono font-normal'>{stocktake.number}</span>,
          },
        ]}
      />
      <Notice tone='warning' title={t('warehouse.stocktake.post.irreversible')}>
        {t('warehouse.stocktake.post.irreversibleText')}
      </Notice>
    </FormDialog>
  );
}
