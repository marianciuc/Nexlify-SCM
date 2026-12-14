import { zodResolver } from '@hookform/resolvers/zod';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { useInviteEmployeeMutation } from '@/api/company';
import { isApiError } from '@/api/http';
import { useWaitForDriver } from '@/api/logistics';
import { isPlanRestriction } from '@/components/domain/plan/plan-upgrade-store';
import { FormFieldInput } from '@/components/forms/common';
import { FormDialog, toast, type OperationError } from '@/components/overlays';
import { Form } from '@/components/ui/form';
import { companyError } from '@/features/company/common';

const PHONE = /^\+?[\d\s-]{9,16}$/;

const makeSchema = (t: (key: string) => string) =>
  z.object({
    name: z.string().trim().min(3, t('transport.addDriver.nameRequired')),
    email: z.string().trim().email(t('transport.addDriver.emailInvalid')),
    phone: z.string().trim().regex(PHONE, t('transport.addDriver.phoneInvalid')),
  });
type Values = z.infer<ReturnType<typeof makeSchema>>;
const EMPTY: Values = { name: '', email: '', phone: '+48 ' };

export interface AddDriverDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Polling of the drivers list after the invitation (defaults: every 2 s for at most 30 s). */
  pollIntervalMs?: number;
  pollTimeoutMs?: number;
}

/**
 * "Dodaj kierowcę" of a partner fleet (WS-6 §5.7): invites an employee with the role FLEET_DRIVER through the users
 * service, then waits until the driver profile built from the user event appears in the fleet's drivers list.
 */
export function AddDriverDialog({ open, onOpenChange, pollIntervalMs, pollTimeoutMs }: AddDriverDialogProps) {
  const { t } = useTranslation();
  const invite = useInviteEmployeeMutation();
  const waitForDriver = useWaitForDriver();
  const [error, setError] = React.useState<OperationError | null>(null);
  const [waiting, setWaiting] = React.useState(false);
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
      await invite.mutateAsync({
        email: values.email,
        name: values.name,
        phone: values.phone,
        roles: ['FLEET_DRIVER'],
      });
    } catch (e) {
      if (isApiError(e) && e.code === 'EMAIL_TAKEN') {
        form.setError('email', { message: t('transport.addDriver.emailTaken') });
        setError({ title: t('transport.addDriver.emailTaken'), description: t('transport.addDriver.emailTakenBody', { email: values.email }) });
      } else if (!isPlanRestriction(e)) {
        setError(companyError(t, e) ?? { title: t('dialog.operationError') });
      }
      return;
    }
    setWaiting(true);
    try {
      const driver = await waitForDriver(values.email, { intervalMs: pollIntervalMs, timeoutMs: pollTimeoutMs });
      onOpenChange(false);
      if (driver) toast.success(t('transport.addDriver.added', { name: driver.name }), { description: values.email });
      else toast.info(t('transport.addDriver.pending'), { description: values.email });
    } catch {
      // the list could not be read: the invitation itself went out
      onOpenChange(false);
      toast.info(t('transport.addDriver.pending'), { description: values.email });
    } finally {
      setWaiting(false);
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('transport.addDriver.title')}
      description={t('transport.addDriver.description')}
      submitLabel={waiting ? t('transport.addDriver.waiting') : t('transport.addDriver.submit')}
      onSubmit={() => void submit()}
      submitting={invite.isPending || waiting}
      error={error}
    >
      <Form {...form}>
        <FormFieldInput control={form.control} name='name' required label={t('transport.addDriver.name')} autoComplete='name' />
        <FormFieldInput control={form.control} name='email' required type='email' label={t('transport.addDriver.email')} autoComplete='email' />
        <FormFieldInput control={form.control} name='phone' required type='tel' label={t('transport.addDriver.phone')} autoComplete='tel' />
      </Form>
    </FormDialog>
  );
}
AddDriverDialog.displayName = 'AddDriverDialog';
