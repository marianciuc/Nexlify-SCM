import { Camera } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { findCatalogProductByGtin, isValidGtin } from '@/api/catalog';
import { ScannerView } from '@/components/domain/driver/ScannerView';
import { InfoNote, Notice } from '@/components/feedback/Notice';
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
import { cn } from '@/lib/utils';


const GTIN_FORMATS = ['ean_13', 'ean_8', 'upc_a', 'upc_e', 'code_128'];

/**
 * DLG-207 Skaner kodów (84 DLG-207.01 Wpisz ręcznie — ScannerView's manual entry, .02 Zamknij).
 * States: X1 no camera permission (ScannerView `permissionDenied`), S1 code read.
 */
export function ScannerDialog({
  open,
  onOpenChange,
  onUse,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onUse: (gtin: string) => void;
}) {
  const { t } = useTranslation();
  const [code, setCode] = React.useState<string | null>(null);

  React.useEffect(() => {
    if (open) setCode(null);
  }, [open]);

  const product = code ? findCatalogProductByGtin(code) : undefined;

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className={cn('gap-5', DIALOG_SIZE_CLASS.md)}>
        <DialogHeader>
          <DialogTitle className='type-heading-2'>{t('supplier.sales.scanner.title')}</DialogTitle>
          <DialogDescription>{t('supplier.sales.scanner.description')}</DialogDescription>
        </DialogHeader>
        {open ? (
          <ScannerView
            isValidFormat={isValidGtin}
            formats={GTIN_FORMATS}
            hint={t('supplier.sales.scanner.hint')}
            validate={(value) => (isValidGtin(value) ? null : t('supplier.sales.scanner.invalid'))}
            onDetected={setCode}
          />
        ) : null}
        {code ? (
          <Notice tone='success' title={t('supplier.sales.scanner.readTitle')}>
            {product
              ? t('supplier.sales.scanner.readInCatalog', { name: product.name })
              : t('supplier.sales.scanner.readNotInCatalog', { gtin: code })}
          </Notice>
        ) : null}
        <InfoNote icon={Camera}>{t('supplier.sales.scanner.permission')}</InfoNote>
        <DialogFooter>
          <Button variant={code ? 'outline' : 'default'} onClick={() => onOpenChange(false)}>
            {t('supplier.sales.common.close')}
          </Button>
          {code ? (
            <Button
              onClick={() => {
                onUse(code);
                onOpenChange(false);
              }}
            >
              {t('supplier.sales.scanner.use')}
            </Button>
          ) : null}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
