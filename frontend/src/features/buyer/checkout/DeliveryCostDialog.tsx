import { SlidersHorizontal, TriangleAlert } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { SellerDeliveryQuote } from '@/api/orders/purchase-types';
import { InfoNote } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { DIALOG_SIZE_CLASS } from '@/components/overlays/FormDialog';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { Separator } from '@/components/ui/separator';
import { formatMoney, formatTime } from '@/lib/format';
import { cn } from '@/lib/utils';

import { TotalsList } from '../shared/TotalsList';

export interface DeliveryCostDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  quote: SellerDeliveryQuote | null;
  buyerName: string;
}

/** DLG-102 Koszt dostawy — szczegóły: HU, vehicle, route, C_solo, share in the consolidated trip (S: FALLBACK). */
export function DeliveryCostDialog({ open, onOpenChange, quote, buyerName }: DeliveryCostDialogProps) {
  const { t } = useTranslation();
  if (!quote) return null;
  const d = quote.details;
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className={cn('flex max-h-[calc(100dvh-2rem)] flex-col gap-0 p-0', DIALOG_SIZE_CLASS.md)}>
        <DialogHeader className='gap-1.5 px-6 pt-6 pb-4 pr-12'>
          <DialogTitle className='type-heading-3'>{t('buyer.costDialog.title')}</DialogTitle>
          <DialogDescription className='type-body'>
            {t('buyer.costDialog.subtitle', { seller: quote.sellerName, buyer: buyerName, time: formatTime(quote.validUntil) })}
          </DialogDescription>
        </DialogHeader>
        <div className='grid min-h-0 gap-3 overflow-y-auto px-6 pb-2'>
          {quote.fallback ? (
            <Alert tone='warning' layout='inline'>
              <TriangleAlert aria-hidden />
              <AlertTitle className='line-clamp-none'>{t('buyer.costDialog.fallback.title')}</AlertTitle>
              <AlertDescription>{t('buyer.costDialog.fallback.description')}</AlertDescription>
            </Alert>
          ) : null}
          <KeyValueList
            items={[
              { id: 'hu', label: t('buyer.costDialog.hu'), value: d.handlingUnits },
              { id: 'vehicle', label: t('buyer.costDialog.vehicle'), value: d.vehicle },
              { id: 'route', label: t('buyer.costDialog.route'), value: d.route },
              { id: 'source', label: t('buyer.costDialog.distanceSource'), value: d.distanceSource },
            ]}
          />
          <Separator />
          <KeyValueList
            items={[
              { id: 'solo', label: t('buyer.costDialog.solo'), value: formatMoney(d.soloCost) },
              { id: 'split', label: t('buyer.costDialog.soloSplit'), value: d.soloSplit },
              { id: 'share', label: t('buyer.costDialog.share'), value: d.share },
              { id: 'coef', label: t('buyer.costDialog.coefficient'), value: d.coefficient },
            ]}
          />
          <Separator />
          <TotalsList
            rows={[]}
            totals={[
              { id: 'price', label: t('buyer.costDialog.price'), value: formatMoney(quote.price) },
              {
                id: 'savings',
                label: t('buyer.costDialog.savings'),
                value: (
                  <span className='text-status-success-fg'>
                    {formatMoney(d.savings)} ({d.savingsPercent} %)
                  </span>
                ),
              },
            ]}
          />
          <InfoNote icon={SlidersHorizontal}>{t('buyer.costDialog.hint')}</InfoNote>
        </div>
        <DialogFooter className='px-6 py-6'>
          <DialogClose asChild>
            <Button variant='outline'>{t('dialog.close')}</Button>
          </DialogClose>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
