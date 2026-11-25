import { zodResolver } from '@hookform/resolvers/zod';
import { Check, Info } from 'lucide-react';
import * as React from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { useSaveCategoryAttributeMutation } from '@/api/platform/catalog-admin-queries';
import type { CatalogAdminCategory, CategoryAttribute, CategoryAttributeType } from '@/api/platform/catalog-admin-types';
import { FormFieldCheckbox, FormFieldInput, FormFieldSelect, FormFieldTextarea } from '@/components/forms/common';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Form } from '@/components/ui/form';
import { formatNumber } from '@/lib/format';

import { catalogError } from './common';

export const ATTRIBUTE_TYPES: CategoryAttributeType[] = ['TEXT', 'NUMBER', 'NUMBER_UNIT', 'LIST', 'FILE', 'BOOLEAN'];

const NO_UNIT = 'none';
/** Units offered per attribute type ("—" = none). */
const UNITS: Record<CategoryAttributeType, string[]> = {
  TEXT: [],
  NUMBER: ['%', 'l', 'ml', 'kg', 'g', 'mm', 'µm', 'm', 'szt.', 'g/m²'],
  NUMBER_UNIT: ['l, ml', 'kg, g', 'm, mm'],
  LIST: [],
  FILE: ['PDF'],
  BOOLEAN: [],
};

const NAME_MAX = 80;

/** DLG-705 Atrybut: name, type, unit, required / filterable, list values (vault 82); 409 ATTRIBUTE_EXISTS. */
export function AttributeDialog({
  category,
  attribute,
  open,
  onOpenChange,
}: {
  category: CatalogAdminCategory;
  /** Edit mode when given. */
  attribute?: CategoryAttribute;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const { t } = useTranslation();
  const save = useSaveCategoryAttributeMutation();
  const schema = React.useMemo(
    () =>
      z
        .object({
          name: z.string().trim().min(1, t('admin.catalogAdmin.attributeDialog.nameRequired')).max(NAME_MAX),
          type: z.enum(['TEXT', 'NUMBER', 'NUMBER_UNIT', 'LIST', 'FILE', 'BOOLEAN']),
          unit: z.string(),
          values: z.string(),
          required: z.boolean(),
          filterable: z.boolean(),
        })
        .refine((v) => v.type !== 'LIST' || v.values.split(',').some((s) => s.trim()), {
          path: ['values'],
          message: t('admin.catalogAdmin.attributeDialog.valuesRequired'),
        }),
    [t]
  );
  type Values = z.infer<typeof schema>;
  const defaults = React.useCallback(
    (): Values => ({
      name: attribute?.name ?? '',
      type: attribute?.type ?? 'NUMBER',
      unit: attribute?.unit ?? NO_UNIT,
      values: attribute?.values.join(', ') ?? '',
      required: attribute?.required ?? false,
      filterable: attribute?.filterable ?? true,
    }),
    [attribute]
  );
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults() });
  const type = useWatch({ control: form.control, name: 'type' });
  const units = UNITS[type];

  React.useEffect(() => {
    if (open) {
      form.reset(defaults());
      save.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, attribute?.id]);

  React.useEffect(() => {
    // A unit that the new type does not offer is cleared.
    const unit = form.getValues('unit');
    if (unit !== NO_UNIT && !UNITS[type].includes(unit)) form.setValue('unit', NO_UNIT);
  }, [form, type]);

  const submit = form.handleSubmit(async (values) => {
    try {
      await save.mutateAsync({
        categoryId: category.id,
        attributeId: attribute?.id,
        name: values.name.trim(),
        type: values.type,
        unit: values.unit === NO_UNIT ? null : values.unit,
        required: values.required,
        filterable: values.filterable,
        values: values.type === 'LIST' ? values.values.split(',').map((s) => s.trim()).filter(Boolean) : [],
      });
      toast.success(t('admin.catalogAdmin.toasts.attributeSaved'), { description: values.name.trim() });
      onOpenChange(false);
    } catch {
      // shown in the dialog Alert
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={attribute ? t('admin.catalogAdmin.attributeDialog.editTitle') : t('admin.catalogAdmin.attributeDialog.title')}
      description={t('admin.catalogAdmin.attributeDialog.description', { category: category.name })}
      submitLabel={
        <>
          <Check aria-hidden />
          {t('admin.catalogAdmin.attributeDialog.submit')}
        </>
      }
      onSubmit={submit}
      submitting={save.isPending}
      error={catalogError(t, save.error)}
    >
      <Form {...form}>
        <FormFieldInput control={form.control} name='name' label={t('admin.catalogAdmin.attributeDialog.name')} required maxLength={NAME_MAX} />
        <FormFieldSelect
          control={form.control}
          name='type'
          label={t('admin.catalogAdmin.attributeDialog.type')}
          required
          className='sm:w-60'
          options={ATTRIBUTE_TYPES.map((value) => ({ value, label: t(`admin.catalogAdmin.attributeTypes.${value}`) }))}
        />
        <FormFieldSelect
          control={form.control}
          name='unit'
          label={t('admin.catalogAdmin.attributeDialog.unit')}
          className='sm:w-60'
          disabled={units.length === 0}
          options={[{ value: NO_UNIT, label: t('admin.catalogAdmin.attributeDialog.noUnit') }, ...units.map((u) => ({ value: u, label: u }))]}
        />
        {type === 'LIST' ? (
          <FormFieldTextarea
            control={form.control}
            name='values'
            label={t('admin.catalogAdmin.attributeDialog.values')}
            description={t('admin.catalogAdmin.attributeDialog.valuesHint')}
            required
          />
        ) : null}
        <FormFieldCheckbox control={form.control} name='required' label={t('admin.catalogAdmin.attributeDialog.required')} />
        <FormFieldCheckbox control={form.control} name='filterable' label={t('admin.catalogAdmin.attributeDialog.filterable')} />
        <p className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
          <Info aria-hidden className='mt-px size-4 shrink-0' />
          {t('admin.catalogAdmin.attributeDialog.note', { count: category.productCount, products: formatNumber(category.productCount) })}
        </p>
      </Form>
    </FormDialog>
  );
}
