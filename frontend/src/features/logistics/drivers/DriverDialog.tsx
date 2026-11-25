import { zodResolver } from '@hookform/resolvers/zod';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/http';
import { useDepotsQuery, useInviteDriverMutation } from '@/api/logistics';
import { FormFieldInput, FormFieldSelect } from '@/components/forms/common';
import { FormDialog, toast, type OperationError } from '@/components/overlays';
import { Form } from '@/components/ui/form';

const PHONE = /^\+?[\d\s-]{9,16}$/;

const makeSchema = (t: (key: string) => string) =>
  z.object({
    name: z.string().trim().min(3, t('logistics.driverDialog.nameRequired')),
    phone: z.string().trim().regex(PHONE, t('logistics.driverDialog.phoneInvalid')),
    email: z.string().trim().email(t('logistics.driverDialog.emailInvalid')),
    depot: z.string(),
  });
type Values = z.infer<ReturnType<typeof makeSchema>>;
const EMPTY: Values = { name: '', phone: '+48 ', email: '', depot: '' };

/** DLG-408 Kierowca: name, phone, e-mail (Keycloak invitation), depot (82); "Wysłano zaproszenie" (84 DLG-408.01). */
export function DriverDialog({ open, onOpenChange }: { open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const invite = useInviteDriverMutation();
  const depots = useDepotsQuery();
  const [error, setError] = React.useState<OperationError | null>(null);
  const schema = React.useMemo(() => makeSchema(t), [t]);
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: EMPTY });

  React.useEffect(() => {
    if (open) {
      setError(null);
      form.reset(EMPTY);
    }
  }, [open, form]);

  const submit = form.handleSubmit(async values => {
    setError(null);
    try {
      const driver = await invite.mutateAsync({ ...values, depot: values.depot || null });
      onOpenChange(false);
      toast.success(t('logistics.driverDialog.toast'), { description: driver.email });
    } catch (e) {
      if (isApiError(e) && e.code === 'EMAIL_TAKEN') {
        form.setError('email', { message: t('logistics.driverDialog.emailTaken') });
        setError({
          title: t('logistics.driverDialog.emailTaken'),
          description: t('logistics.driverDialog.emailTakenBody', { email: e.detail }),
        });
      } else {
        setError({ title: t('dialog.operationError') });
      }
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('logistics.driverDialog.title')}
      description={t('logistics.driverDialog.description')}
      submitLabel={t('logistics.driverDialog.submit')}
      onSubmit={() => void submit()}
      submitting={invite.isPending}
      error={error}
    >
      <Form {...form}>
        <FormFieldInput
          control={form.control}
          name='name'
          required
          label={t('logistics.driverDialog.name')}
          autoComplete='name'
        />
        <FormFieldInput
          control={form.control}
          name='phone'
          required
          type='tel'
          label={t('logistics.driverDialog.phone')}
          autoComplete='tel'
        />
        <FormFieldInput
          control={form.control}
          name='email'
          required
          type='email'
          label={t('logistics.driverDialog.email')}
          autoComplete='email'
        />
        <FormFieldSelect
          control={form.control}
          name='depot'
          label={t('logistics.driverDialog.depot')}
          placeholder={t('logistics.driverDialog.depotPlaceholder')}
          options={(depots.data ?? []).map(d => ({ value: d.code, label: d.name }))}
          className='sm:w-60'
        />
      </Form>
    </FormDialog>
  );
}
