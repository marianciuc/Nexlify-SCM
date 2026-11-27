import { zodResolver } from '@hookform/resolvers/zod';
import { createFileRoute, useNavigate } from '@tanstack/react-router';
import { CircleAlert, Check, KeyRound, Lock } from 'lucide-react';
import * as React from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { useInvitationQuery, useSetPasswordMutation } from '@/api/account';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { isApiError } from '@/api/http';
import { FormFieldInput } from '@/components/forms/common';
import { toast } from '@/components/overlays/toast';
import { StatusChecklist } from '@/components/shell/StatusChecklist';
import { Alert, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Form } from '@/components/ui/form';
import { AuthLayout } from '@/patterns/AuthLayout';
import { StateFrame } from '@/patterns/StateFrame';

type InviteSearch = { token?: string };

/**
 * SCR-008 Ustaw hasło (zaproszenie) — Keycloak required action UPDATE_PASSWORD, link valid 72 h.
 * Production uses the Keycloak theme; the SPA screen serves the invitation flow in demo mode (`?token=`).
 */
export const Route = createFileRoute('/auth/set-password')({
  validateSearch: (search: Record<string, unknown>): InviteSearch => (typeof search.token === 'string' ? { token: search.token } : {}),
  component: SetPasswordPage,
});

const RULES = [
  { id: 'length', test: (v: string) => v.length >= 12 },
  { id: 'case', test: (v: string) => /[a-z]/.test(v) && /[A-Z]/.test(v) },
  { id: 'digit', test: (v: string) => /[\d\W_]/.test(v) },
] as const;

function SetPasswordPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  // The fixture demo opens without a link; live, a missing `?token=` is an invalid link (no request is made).
  const { token = fixturesEnabled() ? 'demo' : '' } = Route.useSearch();
  const invitation = useInvitationQuery(token);
  const setPassword = useSetPasswordMutation();
  const [expired, setExpired] = React.useState(false);

  const schema = React.useMemo(
    () =>
      z
        .object({ password: z.string(), repeat: z.string() })
        .refine((v) => RULES.every((rule) => rule.test(v.password)), { path: ['password'], message: t('auth.invitation.rules.length') })
        .refine((v) => v.password === v.repeat, { path: ['repeat'], message: t('auth.invitation.mismatch') }),
    [t]
  );
  const form = useForm<{ password: string; repeat: string }>({ resolver: zodResolver(schema), defaultValues: { password: '', repeat: '' } });
  const password = useWatch({ control: form.control, name: 'password' });

  const submit = form.handleSubmit(async ({ password: value }) => {
    try {
      await setPassword.mutateAsync({ token, password: value });
      toast.success(t('auth.invitation.saved'));
      void navigate({ to: '/auth/login' });
    } catch (error) {
      if (isApiError(error) && error.status === 410) setExpired(true);
    }
  });

  const info = invitation.data;
  const linkExpired = expired || info?.expired;

  return (
    <AuthLayout title={t('auth.invitation.title')} footnote={t('auth.invitation.help')}>
      {invitation.isLoading ? <StateFrame type='loading' loadingPreset='text' loadingCount={2} size='section' /> : null}
      {!token ? (
        <Alert tone='danger'>
          <CircleAlert aria-hidden />
          <AlertTitle className='line-clamp-none'>{t('auth.invitation.expired')}</AlertTitle>
        </Alert>
      ) : null}
      {invitation.isError ? <StateFrame type='error' size='section' onRetry={() => void invitation.refetch()} /> : null}
      {info ? (
        <Form {...form}>
          <form noValidate onSubmit={(e) => void submit(e)} className='flex flex-col gap-4'>
            {linkExpired ? (
              <Alert tone='danger'>
                <CircleAlert aria-hidden />
                <AlertTitle className='line-clamp-none'>{t('auth.invitation.expired')}</AlertTitle>
              </Alert>
            ) : null}
            <p className='type-body text-muted-foreground'>
              {t('auth.invitation.invitedBy', { name: info.name, email: info.email, inviter: info.invitedBy, company: info.companyName })}
            </p>
            <FormFieldInput control={form.control} name='password' type='password' icon={<Lock aria-hidden />} label={t('auth.invitation.password')} required autoComplete='new-password' />
            <FormFieldInput control={form.control} name='repeat' type='password' icon={<Lock aria-hidden />} label={t('auth.invitation.repeat')} required autoComplete='new-password' />
            <StatusChecklist
              variant='inset'
              live
              items={RULES.map((rule) => ({
                id: rule.id,
                icon: Check,
                label: t(`auth.invitation.rules.${rule.id}`),
                state: rule.test(password) ? 'ok' : 'todo',
              }))}
            />
            <div className='flex justify-end'>
              <Button type='submit' loading={setPassword.isPending} disabled={Boolean(linkExpired)}>
                <KeyRound aria-hidden />
                {t('auth.invitation.submit')}
              </Button>
            </div>
          </form>
        </Form>
      ) : null}
    </AuthLayout>
  );
}
