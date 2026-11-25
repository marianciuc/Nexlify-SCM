import { Link, useNavigate } from '@tanstack/react-router';
import { ArrowLeft, Check, Layers, Merge, Package, Pencil, Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import {
  useCategoryAttributesQuery,
  useDiscontinueMasterProductMutation,
  useMasterProductQuery,
  useUpdateMasterProductMutation,
} from '@/api/platform/catalog-admin-queries';
import type { MasterProductAdmin, ProductHistoryKind } from '@/api/platform/catalog-admin-types';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatDate, formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DetailPage } from '@/patterns';

import { IconList, IconListItem } from '../../finance/common';

import { ProductLifecycleChip } from './common';

const HISTORY_ICON: Record<ProductHistoryKind, typeof Merge> = {
  MERGED: Merge,
  CATEGORY: Layers,
  CREATED: Plus,
  EDITED: Pencil,
  DISCONTINUED: Package,
};

interface Draft {
  name: string;
  brand: string;
  volumeL: number | undefined;
  application: string;
}

const draftOf = (p: MasterProductAdmin): Draft => ({
  name: p.name,
  brand: p.brand,
  volumeL: p.volumeL ?? undefined,
  application: p.application ?? '',
});

function ProductForm({ product }: { product: MasterProductAdmin }) {
  const { t } = useTranslation();
  const update = useUpdateMasterProductMutation();
  const discontinue = useDiscontinueMasterProductMutation();
  const confirm = useUrlDialog('DLG-011');
  const [draft, setDraft] = React.useState<Draft>(() => draftOf(product));
  const [touched, setTouched] = React.useState(false);
  const editable = product.status === 'ACTIVE' || product.status === 'PROVISIONAL';
  // "Zastosowanie" is the category's LIST attribute; its allowed values feed the select.
  const attributes = useCategoryAttributesQuery(product.categoryId);
  const applicationValues = attributes.data?.find((a) => a.type === 'LIST' && a.name === 'Zastosowanie')?.values ?? [];

  React.useEffect(() => {
    setDraft(draftOf(product));
    setTouched(false);
  }, [product]);

  const errors = {
    name: draft.name.trim() ? undefined : t('admin.catalogAdmin.product.nameRequired'),
    brand: draft.brand.trim() ? undefined : t('admin.catalogAdmin.product.brandRequired'),
  };
  const invalid = Boolean(errors.name || errors.brand);
  const set = (patch: Partial<Draft>) => setDraft((d) => ({ ...d, ...patch }));

  const save = () => {
    setTouched(true);
    if (invalid) return;
    update.mutate(
      {
        productId: product.id,
        name: draft.name.trim(),
        brand: draft.brand.trim(),
        volumeL: product.volumeL === null && draft.volumeL === undefined ? null : (draft.volumeL ?? null),
        application: draft.application || null,
      },
      {
        onSuccess: () => toast.success(t('admin.catalogAdmin.toasts.productSaved'), { description: draft.name.trim() }),
        onError: (error) =>
          toast.error(t('admin.platform.errors.saveTitle'), {
            description:
              isApiError(error) && error.correlationId
                ? t('admin.platform.errors.saveDescription', { id: error.correlationId })
                : t('admin.platform.errors.saveDescriptionNoId'),
          }),
      }
    );
  };

  const back = (
    <Link
      to='/admin/catalog/products'
      search={{}}
      className={cn(buttonVariants({ variant: 'ghost', size: 'sm' }), '-ml-3 w-fit text-primary hover:text-primary')}
    >
      <ArrowLeft aria-hidden />
      {t('admin.catalogAdmin.product.back')}
    </Link>
  );

  const showVolume = product.volumeL !== null;
  const showApplication = applicationValues.length > 0 || product.application !== null;

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: product.name,
          status: <ProductLifecycleChip product={product} size='md' />,
          meta: t('admin.catalogAdmin.product.meta', { gtin: product.gtin, category: product.categoryName }),
          actions: (
            <>
              <Button variant='outline' disabled={!editable} onClick={confirm.openDialog}>
                <Package aria-hidden />
                {t('admin.catalogAdmin.product.discontinue')}
              </Button>
              <Button disabled={!editable || update.isPending} onClick={save}>
                <Check aria-hidden />
                {t('admin.catalogAdmin.product.save')}
              </Button>
            </>
          ),
        }}
        aside={
          <Section title={t('admin.catalogAdmin.product.history')}>
            <IconList label={t('admin.catalogAdmin.product.history')}>
              {product.history.map((h) => (
                <IconListItem
                  key={h.id}
                  icon={HISTORY_ICON[h.kind]}
                  title={t(`admin.catalogAdmin.product.historyKind.${h.kind}`, { name: h.subject })}
                  description={t('admin.catalogAdmin.product.historyMeta', { date: formatDate(h.at), actor: h.actor })}
                />
              ))}
            </IconList>
          </Section>
        }
        asideLabel={t('admin.catalogAdmin.product.history')}
      >
        <Section title={t('admin.catalogAdmin.product.attributes')}>
          <div className='grid gap-x-4 gap-y-5 sm:grid-cols-2'>
            <Field label={t('admin.catalogAdmin.product.name')} required error={touched ? errors.name : undefined} disabled={!editable}>
              <Input value={draft.name} maxLength={200} disabled={!editable} onChange={(e) => set({ name: e.target.value })} />
            </Field>
            <Field label={t('admin.catalogAdmin.product.brand')} required error={touched ? errors.brand : undefined} disabled={!editable}>
              <Input value={draft.brand} maxLength={80} disabled={!editable} onChange={(e) => set({ brand: e.target.value })} />
            </Field>
            {showVolume ? (
              <Field label={t('admin.catalogAdmin.product.volume')} disabled={!editable}>
                <NumberStepper
                  value={draft.volumeL}
                  onValueChange={(volumeL) => set({ volumeL })}
                  min={0}
                  step={1}
                  unit='l'
                  hint={null}
                  disabled={!editable}
                  className='w-[148px]'
                />
              </Field>
            ) : null}
            {showApplication ? (
              <Field label={t('admin.catalogAdmin.product.application')} disabled={!editable}>
                <Select value={draft.application || undefined} onValueChange={(application) => set({ application })} disabled={!editable}>
                  <SelectTrigger className='w-full sm:w-60'>
                    <SelectValue placeholder={t('admin.catalogAdmin.product.applicationPlaceholder')} />
                  </SelectTrigger>
                  <SelectContent>
                    {[...new Set([...applicationValues, ...(product.application ? [product.application] : [])])].map((v) => (
                      <SelectItem key={v} value={v}>
                        {v}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </Field>
            ) : null}
          </div>
        </Section>
        <Section title={t('admin.catalogAdmin.product.synonyms')}>
          {product.brandSynonyms.length > 0 ? (
            <KeyValueList items={product.brandSynonyms.map((s) => ({ id: s.brand, label: s.brand, value: s.aliases.join(', ') }))} />
          ) : (
            <p className='type-body text-muted-foreground'>{t('admin.catalogAdmin.product.noSynonyms')}</p>
          )}
        </Section>
      </DetailPage>
      <ConfirmDialog
        open={confirm.open && editable}
        onOpenChange={confirm.onOpenChange}
        type='destructive'
        title={t('admin.catalogAdmin.discontinue.title', { name: product.name })}
        description={
          product.offers > 0
            ? t('admin.catalogAdmin.discontinue.descriptionOffers', { count: product.offers, offers: formatNumber(product.offers) })
            : t('admin.catalogAdmin.discontinue.description')
        }
        confirmLabel={t('admin.catalogAdmin.discontinue.confirm')}
        cancelLabel={t('admin.catalogAdmin.discontinue.cancel')}
        onConfirm={() =>
          discontinue.mutateAsync(product.id).then(
            () => toast.success(t('admin.catalogAdmin.toasts.discontinued'), { description: product.name }),
            (error: unknown) => {
              toast.error(t('admin.platform.errors.saveTitle'));
              throw error;
            }
          )
        }
      />
    </>
  );
}

/** SCR-707 Produkt — edycja (Figma 110:9375): attributes, brand synonyms, history; DLG-011 "Wycofaj z katalogu". */
export function ProductEditScreen({ productId }: { productId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useMasterProductQuery(productId);
  if (query.data) return <ProductForm product={query.data} />;
  const notFound = query.isError && isApiError(query.error) && query.error.status === 404;
  return (
    <DetailPage
      header={{
        title: productId,
        eyebrow: (
          <Link
            to='/admin/catalog/products'
            search={{}}
            className={cn(buttonVariants({ variant: 'ghost', size: 'sm' }), '-ml-3 w-fit text-primary hover:text-primary')}
          >
            <ArrowLeft aria-hidden />
            {t('admin.catalogAdmin.product.back')}
          </Link>
        ),
      }}
      state={
        query.isError
          ? notFound
            ? {
                type: 'notFound',
                title: t('admin.catalogAdmin.product.notFoundTitle'),
                description: t('admin.catalogAdmin.product.notFoundDescription', { id: productId }),
                onBack: () => void navigate({ to: '/admin/catalog/products', search: {} }),
              }
            : {
                type: 'error',
                title: t('admin.catalogAdmin.product.loadError'),
                correlationId: isApiError(query.error) ? query.error.correlationId : null,
                onRetry: () => void query.refetch(),
              }
          : { type: 'loading' }
      }
    >
      {null}
    </DetailPage>
  );
}
