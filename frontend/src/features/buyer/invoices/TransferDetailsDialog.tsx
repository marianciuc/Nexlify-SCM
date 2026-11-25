import { Copy } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { BuyerInvoice } from '@/api/orders/buyer-docs-types';
import { Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { DIALOG_SIZE_CLASS } from '@/components/overlays/FormDialog';
import { Button } from '@/components/ui/button';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { formatIban, formatMoney } from '@/lib/format';
import { cn } from '@/lib/utils';


export interface TransferDetailsDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  invoice: BuyerInvoice;
}

type Copied = 'account' | 'title' | 'failed' | null;

/**
 * DLG-109 Dane do przelewu (Figma 92:8575): issuer IBAN, amount, transfer title; copy buttons show "Skopiowano"
 * for 4 s (84 DLG-109.01/.02). The issuer books the transfer — nothing is registered here.
 */
export function TransferDetailsDialog({ open, onOpenChange, invoice }: TransferDetailsDialogProps) {
  const { t } = useTranslation();
  const [copied, setCopied] = React.useState<Copied>(null);
  const title = `${invoice.number} · ${invoice.orderNumber}`;

  React.useEffect(() => {
    if (!copied) return;
    const timer = setTimeout(() => setCopied(null), 4000);
    return () => clearTimeout(timer);
  }, [copied]);
  React.useEffect(() => {
    if (!open) setCopied(null);
  }, [open]);

  const copy = async (what: 'account' | 'title') => {
    try {
      await navigator.clipboard.writeText(what === 'account' ? invoice.issuer.iban : title);
      setCopied(what);
    } catch {
      setCopied('failed');
    }
  };

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className={cn('flex flex-col gap-0 p-0', DIALOG_SIZE_CLASS.md)}>
        <DialogHeader className='gap-1.5 px-6 pt-6 pb-4 pr-12'>
          <DialogTitle className='type-heading-3'>{t('buyer.transfer.title')}</DialogTitle>
          <DialogDescription className='type-body'>{t('buyer.transfer.description')}</DialogDescription>
        </DialogHeader>
        <div className='flex flex-col gap-4 px-6 pb-2'>
          <KeyValueList
            items={[
              { id: 'recipient', label: t('buyer.transfer.recipient'), value: invoice.issuer.name },
              { id: 'account', label: t('buyer.transfer.account'), value: formatIban(invoice.issuer.iban), mono: true },
              { id: 'amount', label: t('buyer.transfer.amount'), value: <span className='type-heading-3'>{formatMoney(invoice.balance)}</span> },
              { id: 'title', label: t('buyer.transfer.transferTitle'), value: title, mono: true },
            ]}
          />
          {Number(invoice.balance) <= 0 ? <Notice align='center' tone='neutral' title={t('buyer.transfer.nothingToPay')} /> : null}
          <div className='flex flex-wrap gap-2'>
            <Button variant='outline' onClick={() => void copy('account')}>
              <Copy aria-hidden />
              {t('buyer.transfer.copyAccount')}
            </Button>
            <Button variant='outline' onClick={() => void copy('title')}>
              <Copy aria-hidden />
              {t('buyer.transfer.copyTitle')}
            </Button>
          </div>
          <div aria-live='polite'>
            {copied === 'failed' ? (
              <Notice align='center' tone='warning' title={t('buyer.transfer.copyFailed')} />
            ) : copied ? (
              <Notice align='center' tone='success' title={t('buyer.transfer.copied')} description={t(copied === 'account' ? 'buyer.transfer.accountCopied' : 'buyer.transfer.titleCopied')} />
            ) : null}
          </div>
        </div>
        <DialogFooter className='px-6 py-6'>
          <Button onClick={() => onOpenChange(false)}>{t('buyer.transfer.close')}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
