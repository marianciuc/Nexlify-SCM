import { zodResolver } from '@hookform/resolvers/zod';
import { Link, useNavigate } from '@tanstack/react-router';
import { ArrowLeft, ArrowRight, CircleAlert, CircleCheck, ShoppingCart, Store, Warehouse } from 'lucide-react';
import * as React from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isValidNip, normalizeNip, useRegisterCompanyMutation, useTaxIdLookupMutation, type TaxIdLookup } from '@/api/account';
import { isApiError } from '@/api/http';
import { FormFieldCheckbox, FormFieldInput } from '@/components/forms/common';
import { FormField } from '@/components/forms/FormField';
import { RadioCard, RadioCardGroup } from '@/components/forms/RadioCard';
import { useUnsavedChangesGuard } from '@/components/shell/useUnsavedChangesGuard';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Form } from '@/components/ui/form';
import { WizardStepper, type WizardStep } from '@/components/wizard/WizardStepper';
import { formatNip } from '@/lib/format';

const STEP_IDS = ['nip', 'company', 'capabilities'] as const;

function buildSchema(t: (key: string) => string) {
  const required = z.string().trim().min(1, t('auth.registration.errors.required'));
  return z.object({
    nip: required.refine((value) => isValidNip(value), t('auth.registration.errors.TAX_ID_INVALID')),
    companyName: required,
    address: required,
    adminName: required,
    phone: z.string().trim().optional(),
    email: required.email(t('auth.registration.errors.email')),
    capabilities: z.enum(['WAREHOUSE', 'BUY', 'BUY_SELL']),
    acceptTerms: z.boolean().refine(Boolean, t('auth.registration.errors.consent')),
    acceptPrivacy: z.boolean().refine(Boolean, t('auth.registration.errors.consent')),
  });
}

type Values = z.infer<ReturnType<typeof buildSchema>>;
const STEP_FIELDS: (keyof Values)[][] = [['nip'], ['companyName', 'address', 'adminName', 'phone', 'email'], ['capabilities', 'acceptTerms', 'acceptPrivacy']];

type OperationError = { title: string; text: string } | null;

/**
 * SCR-005 Rejestracja firmy — 3-step wizard (NIP → company + admin → capabilities + RODO consents).
 * Errors: TAX_ID_INVALID / TAX_ID_TAKEN / EMAIL_TAKEN on the field + summary alert (X1), 429 (X2).
 */
export function RegistrationWizard() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const [step, setStep] = React.useState(0);
  const [registry, setRegistry] = React.useState<TaxIdLookup | null>(null);
  const [operationError, setOperationError] = React.useState<OperationError>(null);
  const [submitted, setSubmitted] = React.useState(false);
  const lookup = useTaxIdLookupMutation();
  const register = useRegisterCompanyMutation();

  const schema = React.useMemo(() => buildSchema(t), [t]);
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    mode: 'onTouched',
    defaultValues: {
      nip: '',
      companyName: '',
      address: '',
      adminName: '',
      phone: '',
      email: '',
      capabilities: 'WAREHOUSE',
      acceptTerms: false,
      acceptPrivacy: false,
    },
  });
  const nip = useWatch({ control: form.control, name: 'nip' });

  const guard = useUnsavedChangesGuard({ when: form.formState.isDirty && !submitted });

  const handleApiError = (error: unknown) => {
    if (isApiError(error) && error.status === 429) {
      const minutes = Math.max(1, Math.round(Number(error.detail) / 60) || 5);
      setOperationError({ title: t('auth.registration.rateLimitTitle'), text: t('auth.registration.rateLimitText', { minutes }) });
      return;
    }
    if (isApiError(error) && (error.code === 'TAX_ID_TAKEN' || error.code === 'TAX_ID_INVALID')) {
      const text = t(`auth.registration.errors.${error.code}`, { nip: formatNip(normalizeNip(form.getValues('nip'))) });
      form.setError('nip', { message: text });
      setOperationError({ title: t('auth.registration.errorTitle'), text });
      return;
    }
    if (isApiError(error) && error.code === 'EMAIL_TAKEN') {
      const text = t('auth.registration.errors.EMAIL_TAKEN');
      form.setError('email', { message: text });
      setOperationError({ title: t('auth.registration.errorTitle'), text });
      setStep(1);
      return;
    }
    setOperationError({ title: t('auth.registration.genericTitle'), text: t('components.error.errorText') });
  };

  const next = async () => {
    setOperationError(null);
    const valid = await form.trigger(STEP_FIELDS[step]);
    if (!valid) return;
    if (step === 0) {
      try {
        const found = await lookup.mutateAsync(form.getValues('nip'));
        setRegistry(found);
        if (found.name && !form.getValues('companyName')) form.setValue('companyName', found.name, { shouldDirty: true });
        if (found.address && !form.getValues('address')) form.setValue('address', found.address, { shouldDirty: true });
      } catch (error) {
        handleApiError(error);
        return;
      }
    }
    setStep((s) => Math.min(s + 1, STEP_IDS.length - 1));
  };

  const submit = form.handleSubmit(async (values) => {
    setOperationError(null);
    try {
      const result = await register.mutateAsync(values);
      setSubmitted(true);
      // Let the guard see `submitted` before leaving the page.
      window.setTimeout(() => void navigate({ to: '/auth/register/done', search: { email: result.email } }), 0);
    } catch (error) {
      handleApiError(error);
    }
  });

  const steps: WizardStep[] = STEP_IDS.map((id, i) => ({
    id,
    label: t(`auth.registration.steps.${id}`),
    state: i < step ? 'done' : i === step ? (operationError && i === step ? 'error' : 'current') : 'todo',
  }));

  const busy = lookup.isPending || register.isPending;
  const last = step === STEP_IDS.length - 1;

  return (
    <Form {...form}>
      <form
        noValidate
        onSubmit={(event) => {
          event.preventDefault();
          if (last) void submit(event);
          else void next();
        }}
        className='flex flex-col gap-5'
      >
        {operationError ? (
          <Alert tone='danger'>
            <CircleAlert aria-hidden />
            <AlertTitle className='line-clamp-none'>{operationError.title}</AlertTitle>
            <AlertDescription>{operationError.text}</AlertDescription>
          </Alert>
        ) : null}

        <p className='type-body text-muted-foreground'>
          {t('auth.registration.stepOf', { step: step + 1, name: t(`auth.registration.stepNames.${STEP_IDS[step]}`) })}
        </p>
        <WizardStepper steps={steps} onStepSelect={(index) => index < step && setStep(index)} />

        {step === 0 ? (
          <FormFieldInput
            control={form.control}
            name='nip'
            label={t('auth.registration.nip')}
            description={t('auth.registration.nipHint')}
            placeholder={t('auth.registration.nipPlaceholder')}
            inputMode='numeric'
            autoComplete='off'
            required
            className='font-mono'
          />
        ) : null}

        {step === 1 ? (
          <>
            {registry?.name ? (
              <Alert tone='success'>
                <CircleCheck aria-hidden />
                <AlertTitle className='line-clamp-none'>{t('auth.registration.registryFound', { nip: formatNip(nip) })}</AlertTitle>
                <AlertDescription>
                  {t('auth.registration.registryDetails', {
                    name: registry.name,
                    krs: registry.krs ?? '—',
                    vat: registry.vatActive ? t('auth.registration.registryVatActive') : t('auth.registration.registryVatInactive'),
                  })}
                </AlertDescription>
              </Alert>
            ) : registry ? (
              <p className='type-caption text-muted-foreground'>{t('auth.registration.registryEmpty')}</p>
            ) : null}
            <FormFieldInput control={form.control} name='companyName' label={t('auth.registration.companyName')} required autoComplete='organization' />
            <FormFieldInput control={form.control} name='address' label={t('auth.registration.address')} required autoComplete='street-address' />
            <h2 className='type-body-strong pt-1'>{t('auth.registration.admin')}</h2>
            <div className='grid gap-4 sm:grid-cols-2'>
              <FormFieldInput control={form.control} name='adminName' label={t('auth.registration.adminName')} required autoComplete='name' />
              <FormFieldInput control={form.control} name='phone' label={t('auth.registration.phone')} type='tel' autoComplete='tel' />
            </div>
            <FormFieldInput
              control={form.control}
              name='email'
              type='email'
              label={t('auth.registration.email')}
              description={t('auth.registration.emailHint')}
              required
              autoComplete='email'
            />
          </>
        ) : null}

        {step === 2 ? (
          <>
            <FormField
              control={form.control}
              name='capabilities'
              label={t('auth.registration.capabilities')}
              required
              render={({ field }) => (
                <RadioCardGroup value={field.value} onValueChange={field.onChange} className='sm:grid-cols-3'>
                  <RadioCard value='WAREHOUSE' icon={Warehouse} title={t('auth.registration.warehouse')} description={t('auth.registration.warehouseText')} />
                  <RadioCard value='BUY' icon={ShoppingCart} title={t('auth.registration.buy')} description={t('auth.registration.buyText')} />
                  <RadioCard value='BUY_SELL' icon={Store} title={t('auth.registration.buySell')} description={t('auth.registration.buySellText')} />
                </RadioCardGroup>
              )}
            />
            <FormFieldCheckbox control={form.control} name='acceptTerms' label={t('auth.registration.terms')} />
            <FormFieldCheckbox control={form.control} name='acceptPrivacy' label={t('auth.registration.privacy')} />
          </>
        ) : null}

        <div className='flex items-center justify-between gap-2 pt-4'>
          {step > 0 ? (
            <Button type='button' variant='outline' onClick={() => setStep((s) => s - 1)} disabled={busy}>
              <ArrowLeft aria-hidden />
              {t('auth.registration.back')}
            </Button>
          ) : (
            <span />
          )}
          <Button type='submit' loading={busy}>
            <ArrowRight aria-hidden />
            {last ? t('auth.registration.submit') : t('auth.registration.next')}
          </Button>
        </div>
      </form>
      {guard.dialog}
    </Form>
  );
}

/** Footnote: "Masz już konto? Zaloguj się" (84 SCR-005.04). */
export function RegistrationFootnote() {
  const { t } = useTranslation();
  return (
    <>
      {t('auth.registration.haveAccount')}{' '}
      <Link to='/auth/login' className='font-medium text-primary underline-offset-4 hover:underline'>
        {t('auth.registration.login')}
      </Link>
    </>
  );
}
