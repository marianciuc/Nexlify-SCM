import { CircleCheck, Package, Plus } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { CatalogProduct } from '@/api/catalog';
import { FormDialog } from '@/components/overlays/FormDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { formatMoney } from '@/lib/format';

/** DLG-206 Produkt z tym GTIN już istnieje (84 DLG-206.01 Dodaj ofertę → SCR-207, .02 Popraw GTIN → close). */
export function GtinExistsDialog({
  product,
  open,
  onOpenChange,
  onAddOffer,
}: {
  product: CatalogProduct | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onAddOffer: (product: CatalogProduct) => void;
}) {
  const { t } = useTranslation();
  return (
    <FormDialog
      open={open && Boolean(product)}
      onOpenChange={onOpenChange}
      title={t('supplier.sales.gtinExists.title')}
      description={product ? t('supplier.sales.gtinExists.description', { gtin: product.gtin }) : undefined}
      cancelLabel={t('supplier.sales.gtinExists.fix')}
      submitLabel={
        <>
          <Plus aria-hidden />
          {t('supplier.sales.gtinExists.add')}
        </>
      }
      onSubmit={(event) => {
        event.preventDefault();
        if (product) onAddOffer(product);
      }}
    >
      {product ? (
        <div className='flex items-center gap-3 rounded-lg border border-border p-4'>
          <span className='flex size-9 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
            <Package aria-hidden className='size-4' />
          </span>
          <div className='flex min-w-0 flex-1 flex-col'>
            <span className='type-body-strong text-foreground'>{product.name}</span>
            <span className='type-caption text-muted-foreground'>
              {t('supplier.sales.gtinExists.meta', {
                category: product.category,
                sellers: product.sellers,
                price: product.fromPrice ? formatMoney(product.fromPrice) : '—',
              })}
            </span>
          </div>
          <StatusChip tone='success' icon={CircleCheck} label={t('status.masterProduct.ACTIVE')} />
        </div>
      ) : null}
      <p className='type-body text-muted-foreground'>{t('supplier.sales.gtinExists.text')}</p>
    </FormDialog>
  );
}
