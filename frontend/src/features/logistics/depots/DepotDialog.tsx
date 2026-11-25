import { zodResolver } from '@hookform/resolvers/zod';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/http';
import { useSaveDepotMutation, type Depot } from '@/api/logistics';
import { FormFieldInput } from '@/components/forms/common';
import { FormDialog, toast, type OperationError } from '@/components/overlays';
import { Form } from '@/components/ui/form';

const COORDS = /^\s*$|^\s*-?\d+(?:[.,]\d+)?\s*[,;]\s*-?\d+(?:[.,]\d+)?\s*$/;

const makeSchema = (t: (key: string) => string) =>
  z.object({
    name: z.string().trim().min(2, t('logistics.depotDialog.nameRequired')),
    address: z.string().trim().min(5, t('logistics.depotDialog.addressRequired')),
    coordinates: z.string().regex(COORDS, t('logistics.depotDialog.coordinatesInvalid')),
  });
type Values = z.infer<ReturnType<typeof makeSchema>>;

export interface DepotDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Edit mode; omitted = new depot (SCR-412.01). */
  depot?: Depot | null;
}

/** DLG-409 Baza: name, address, coordinates (82); "Zapisano bazę" (84 DLG-409.01). */
export function DepotDialog({ open, onOpenChange, depot }: DepotDialogProps) {
  const { t } = useTranslation();
  const save = useSaveDepotMutation();
  const [error, setError] = React.useState<OperationError | null>(null);
  const schema = React.useMemo(() => makeSchema(t), [t]);
  const defaults = React.useMemo<Values>(
    () => ({
      name: depot?.name ?? '',
      address: depot?.address ?? '',
      coordinates: depot ? `${depot.lat}, ${depot.lng}` : '',
    }),
    [depot]
  );
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults });

  React.useEffect(() => {
    if (open) {
      setError(null);
      form.reset(defaults);
    }
  }, [open, form, defaults]);

  const submit = form.handleSubmit(async values => {
    setError(null);
    try {
      await save.mutateAsync({ ...values, code: depot?.code });
      onOpenChange(false);
      toast.success(t('logistics.depotDialog.toast'));
    } catch (e) {
      if (isApiError(e) && e.code === 'DEPOT_CODE_TAKEN') {
        form.setError('name', { message: t('logistics.depotDialog.codeTaken', { code: e.detail }) });
      } else if (isApiError(e) && e.code === 'INVALID_COORDINATES') {
        form.setError('coordinates', { message: t('logistics.depotDialog.coordinatesInvalid') });
      } else {
        setError({ title: t('dialog.operationError') });
      }
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={depot ? t('logistics.depotDialog.titleEdit', { code: depot.code }) : t('logistics.depotDialog.title')}
      description={depot ? t('logistics.depotDialog.descriptionEdit') : t('logistics.depotDialog.description')}
      submitLabel={t('logistics.depotDialog.submit')}
      onSubmit={() => void submit()}
      submitting={save.isPending}
      error={error}
    >
      <Form {...form}>
        <FormFieldInput
          control={form.control}
          name='name'
          required
          label={t('logistics.depotDialog.name')}
          placeholder={t('logistics.depotDialog.namePlaceholder')}
        />
        <FormFieldInput
          control={form.control}
          name='address'
          required
          label={t('logistics.depotDialog.address')}
          placeholder={t('logistics.depotDialog.addressPlaceholder')}
          autoComplete='street-address'
        />
        <FormFieldInput
          control={form.control}
          name='coordinates'
          label={t('logistics.depotDialog.coordinates')}
          description={t('logistics.depotDialog.coordinatesHint')}
          inputMode='decimal'
        />
      </Form>
    </FormDialog>
  );
}
