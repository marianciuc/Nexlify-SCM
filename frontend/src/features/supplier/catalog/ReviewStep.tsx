import { Eye, Hourglass, Merge } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import {
  proposalOutcome,
  useSellerWarehousesQuery,
  useSubmitNewProductMutation,
  type SubmitNewProductResult,
} from '@/api/catalog';
import { Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { StatusChip } from '@/components/status/StatusChip';
import { apiErrorCode } from '@/lib/api-error-copy';
import { EMPTY_VALUE, formatMoney, formatQuantity } from '@/lib/format';
import { cn } from '@/lib/utils';


import { CatalogWizardPage, useCatalogWizard } from './wizard-context';

type Outcome = SubmitNewProductResult['outcome'];
const OUTCOMES: { id: Outcome; icon: typeof Eye; tone: 'success' | 'info' | 'warning' }[] = [
  { id: 'AUTO_LINKED', icon: Merge, tone: 'success' },
  { id: 'IN_REVIEW', icon: Eye, tone: 'info' },
  { id: 'PROVISIONAL_CREATED', icon: Hourglass, tone: 'warning' },
];

/** SCR-211 Nowy produkt — podsumowanie (84 SCR-211.01 Wyślij → SCR-212, .02 Wstecz). S1 AUTO_LINKED, S2 IN_REVIEW, S3 PROVISIONAL_CREATED. */
export function ReviewStep({ onSubmitted }: { onSubmitted: (result: SubmitNewProductResult) => void }) {
  const { t } = useTranslation();
  const { draft, go } = useCatalogWizard();
  const submit = useSubmitNewProductMutation();
  const warehouses = useSellerWarehousesQuery();
  const outcome = proposalOutcome(draft);
  const master = draft.mode === 'offer' ? draft.masterProduct : null;
  const warehouse = warehouses.data?.find((w) => w.id === draft.stock.warehouseId);
  const code = apiErrorCode(submit.error);

  return (
    <CatalogWizardPage
      title={t('supplier.sales.review.title')}
      subtitle={t('supplier.sales.review.subtitle')}
      back={t('supplier.sales.wizard.backToStock')}
      backTo='stock'
      notice={
        code ? (
          <Notice tone='danger' layout='banner' title={t(`supplier.sales.errors.${code}.title`, { defaultValue: t('supplier.sales.common.errorTitle') })}>
            {t(`supplier.sales.errors.${code}.text`, { defaultValue: t('supplier.sales.errors.generic') })}
          </Notice>
        ) : null
      }
      footer={{
        onBack: () => go('stock'),
        onNext: () => submit.mutate(draft, { onSuccess: onSubmitted }),
        nextLoading: submit.isPending,
        nextLabel: t('supplier.sales.wizard.send'),
      }}
      summary={
        <Section title={t('supplier.sales.review.outcomes')}>
          <ul className='flex flex-col gap-1'>
            {OUTCOMES.map(({ id, icon: Icon, tone }) => (
              <li
                key={id}
                aria-current={id === outcome || undefined}
                className={cn('flex items-center gap-3 rounded-md px-2 py-3', id === outcome ? 'bg-accent' : 'opacity-80')}
              >
                <span className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
                  <Icon aria-hidden className='size-4' />
                </span>
                <div className='flex min-w-0 flex-1 flex-col'>
                  <span className='type-body-strong text-foreground'>{t(`supplier.sales.review.outcome.${id}`)}</span>
                  <span className='type-caption text-muted-foreground'>{t(`supplier.sales.review.outcome.${id}_text`)}</span>
                </div>
                <StatusChip tone={tone} label={t(`supplier.sales.review.chip.${id}`)} className='font-mono' />
              </li>
            ))}
          </ul>
        </Section>
      }
    >
      <Section title={t('supplier.sales.review.product')}>
        <KeyValueList density='flush'
          items={[
            { label: t('supplier.sales.review.name'), value: master?.name ?? draft.product.name },
            { label: t('supplier.sales.review.gtin'), value: <span className='font-mono font-normal'>{master?.gtin ?? draft.product.gtin}</span> },
            { label: t('supplier.sales.review.category'), value: master?.category ?? draft.product.category },
            {
              label: t('supplier.sales.review.logistics'),
              value: master
                ? master.pallet
                : t('supplier.sales.review.logisticsValue', {
                    weight: draft.product.grossWeightKg,
                    dims: draft.product.dimensionsMm.replace(/\s/g, ''),
                    perPallet: draft.product.perPallet,
                  }),
            },
            {
              label: t('supplier.sales.review.net'),
              value: t('supplier.sales.review.netValue', { price: formatMoney(draft.price.netPrice), count: draft.price.tiers.length }),
              separated: true,
            },
            {
              label: t('supplier.sales.review.stock'),
              value: draft.stock.later
                ? t('supplier.sales.review.stockLater')
                : `${formatQuantity(draft.stock.quantity, 'szt.')} · ${warehouse?.code ?? EMPTY_VALUE}`,
            },
          ]}
        />
      </Section>
      <Notice tone='info' title={t('supplier.sales.review.whatNext')}>
        {t(`supplier.sales.review.next.${outcome}`)}
      </Notice>
    </CatalogWizardPage>
  );
}
