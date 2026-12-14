import { Check, Info, X } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { CatalogMatch, CatalogProduct } from '@/api/catalog';
import { InfoNote } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { DetailSheet } from '@/components/overlays/DetailSheet';
import { Button } from '@/components/ui/button';
import { formatNumber } from '@/lib/format';


import { SimilarityChip } from './FindStep';

/** DRW-201 Podobne produkty (84 DRW-201.01 To ten produkt → SCR-207, .02 To inny produkt → close). */
export function SimilarProductsSheet({
  open,
  onOpenChange,
  matches,
  onSame,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  matches: CatalogMatch[];
  onSame: (product: CatalogProduct) => void;
}) {
  const { t } = useTranslation();
  const label = (m: CatalogMatch) =>
    t(m.similarity >= 0.9 ? 'supplier.sales.find.probable' : 'supplier.sales.find.similar').toLowerCase();
  return (
    <DetailSheet
      open={open}
      onOpenChange={onOpenChange}
      title={t('supplier.sales.similar.title')}
      description={t('supplier.sales.similar.description')}
      footer={
        <Button onClick={() => onOpenChange(false)}>
          <X aria-hidden />
          {t('supplier.sales.similar.other')}
        </Button>
      }
    >
      <div className='flex flex-col gap-4'>
        {matches.length === 0 ? <p className='type-body text-muted-foreground'>{t('supplier.sales.similar.empty')}</p> : null}
        {matches.map((m) => (
          <article key={m.product.id} className='flex flex-col gap-3 rounded-lg border border-border bg-card p-5'>
            <h3 className='type-heading-3 text-foreground'>{m.product.name}</h3>
            <KeyValueList density='flush'
              items={[
                {
                  label: t('supplier.sales.similar.score'),
                  value: t('supplier.sales.similar.scoreValue', {
                    score: formatNumber(m.similarity, { minimumFractionDigits: 2, maximumFractionDigits: 2 }),
                    label: label(m),
                  }),
                },
                { label: t('supplier.sales.similar.gtin'), value: <span className='font-mono font-normal'>{m.product.gtin}</span> },
                ...Object.entries(m.product.attributes).map(([key, value]) => ({
                  key,
                  label: t(`supplier.sales.substitute.attributes.${key}`, { defaultValue: key }),
                  value,
                })),
                { label: t('supplier.sales.similar.sellers'), value: m.product.sellers },
              ]}
            />
            <SimilarityChip match={m} />
            <Button variant='outline' className='w-fit' onClick={() => onSame(m.product)}>
              <Check aria-hidden />
              {t('supplier.sales.similar.same')}
            </Button>
          </article>
        ))}
        <InfoNote icon={Info}>{t('supplier.sales.similar.note')}</InfoNote>
      </div>
    </DetailSheet>
  );
}
