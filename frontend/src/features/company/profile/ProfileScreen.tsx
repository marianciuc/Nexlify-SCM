import { Lock, Pencil, Save } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  bankNameFromIban,
  isValidPlIban,
  useChangeBankAccountMutation,
  useCompanyProfileQuery,
  useUpdateCompanyProfileMutation,
  type BankWhitelistState,
  type CompanyProfile,
  type UpdateCompanyProfileInput,
} from '@/api/company';
import { Field, SwitchField } from '@/components/forms';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip, type StatusTone } from '@/components/status';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { InfoNote, Notice } from '@/features/supplier/common';
import { useAccessSubject } from '@/lib/access';
import { formatIban, formatNip } from '@/lib/format';
import { DetailPage } from '@/patterns';

import { companyError } from '../common';

const PAYMENT_TERMS = [7, 14, 21, 30, 45, 60];
const WHITELIST_TONE: Record<BankWhitelistState, StatusTone> = { MATCH: 'success', CHECKING: 'warning', MISMATCH: 'danger' };

type FormState = UpdateCompanyProfileInput;
type FormErrors = Partial<Record<keyof FormState, string>>;

const toForm = (p: CompanyProfile): FormState => ({
  name: p.name,
  regon: p.regon,
  krs: p.krs,
  legalForm: p.legalForm,
  address: p.address,
  invoiceEmail: p.invoiceEmail,
  paymentTermDays: p.paymentTermDays,
  ksef: p.ksef,
});

/** SCR-802 Profil firmy (`/company/profile`, OWN + CFN read-only) with DLG-801 Zmień rachunek bankowy. */
export function ProfileScreen() {
  const { t } = useTranslation();
  const profileQuery = useCompanyProfileQuery();
  const save = useUpdateCompanyProfileMutation();
  const bankDialog = useUrlDialog('DLG-801');
  // 82: DLG-801 and the registry data are OWN only; CFN reads the billing data.
  const canEdit = useAccessSubject().roles.includes('OWN');
  const profile = profileQuery.data;

  const [form, setForm] = React.useState<FormState | null>(null);
  const [errors, setErrors] = React.useState<FormErrors>({});
  React.useEffect(() => {
    if (profile && !form) setForm(toForm(profile));
  }, [profile, form]);

  const set = <K extends keyof FormState>(key: K, value: FormState[K]) => {
    setForm((prev) => (prev ? { ...prev, [key]: value } : prev));
    setErrors((prev) => ({ ...prev, [key]: undefined }));
    if (save.isError) save.reset();
  };

  const submit = (event?: React.FormEvent) => {
    event?.preventDefault();
    if (!form || save.isPending) return;
    const next: FormErrors = {};
    const required = t('company.profile.validation.required');
    if (!form.name.trim()) next.name = required;
    if (!form.legalForm.trim()) next.legalForm = required;
    if (!/^(\d{9}|\d{14})$/.test(form.regon.trim())) next.regon = t('company.profile.validation.regon');
    if (form.krs.trim() && !/^\d{10}$/.test(form.krs.trim())) next.krs = t('company.profile.validation.krs');
    // Address and invoice e-mail are checked by the API too (422 BILLING_PROFILE_INCOMPLETE).
    if (form.invoiceEmail.trim() && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(form.invoiceEmail.trim())) next.invoiceEmail = t('company.profile.validation.email');
    setErrors(next);
    if (Object.values(next).some(Boolean)) return;
    save.mutate(form, { onSuccess: () => toast.success(t('company.profile.saved')) });
  };

  const header = {
    title: t('company.profile.title'),
    subtitle: t('company.profile.subtitle'),
    actions: canEdit ? (
      <Button onClick={() => submit()} loading={save.isPending} disabled={!form}>
        <Save aria-hidden />
        {t('company.profile.save')}
      </Button>
    ) : undefined,
  };

  if (profileQuery.isError || !profile || !form) {
    return (
      <DetailPage
        header={header}
        state={profileQuery.isError ? { type: 'error', title: t('company.profile.loadError'), onRetry: () => void profileQuery.refetch() } : { type: 'loading' }}
      >
        {null}
      </DetailPage>
    );
  }

  const saveError = companyError(t, save.error);
  const disabled = !canEdit || save.isPending;

  return (
    <>
      <DetailPage
        header={header}
        above={
          saveError ? (
            <Notice tone='danger' layout='banner' title={saveError.title}>
              {saveError.description}
            </Notice>
          ) : !canEdit ? (
            <InfoNote icon={Lock}>{t('company.profile.readOnly')}</InfoNote>
          ) : null
        }
        aside={
          <>
            <Section title={t('company.profile.bank.title')} contentClassName='flex flex-col items-start gap-3 pt-2'>
              <KeyValueList
                className='w-full'
                items={[
                  { id: 'iban', label: t('company.profile.bank.iban'), value: <span className='inline-block max-w-[200px]'>{formatIban(profile.bank.iban)}</span>, mono: true },
                  { id: 'bank', label: t('company.profile.bank.bank'), value: profile.bank.bankName },
                  {
                    id: 'whitelist',
                    label: t('company.profile.bank.whitelist'),
                    value: (
                      <StatusChip tone={WHITELIST_TONE[profile.bank.whitelist]} label={t(`company.profile.bank.state.${profile.bank.whitelist}`)} data-whitelist={profile.bank.whitelist} />
                    ),
                  },
                ]}
              />
              {canEdit ? (
                <Button variant='outline' onClick={bankDialog.openDialog}>
                  <Pencil aria-hidden />
                  {t('company.profile.bank.change')}
                </Button>
              ) : null}
            </Section>
            <InfoNote icon={Lock}>{t(profile.bank.whitelist === 'CHECKING' ? 'company.profile.bank.checking' : 'company.profile.bank.note')}</InfoNote>
          </>
        }
      >
        <form onSubmit={submit} noValidate className='flex flex-col gap-6'>
          <Section title={t('company.profile.registry.title')} contentClassName='grid gap-4 pt-3 sm:grid-cols-2'>
            <Field label={t('company.profile.registry.name')} error={errors.name} className='sm:col-span-2'>
              <Input value={form.name} disabled={disabled} onChange={(e) => set('name', e.target.value)} autoComplete='organization' />
            </Field>
            <Field label={t('company.profile.registry.nip')} hint={t('company.profile.registry.nipHint')} disabled>
              <Input value={formatNip(profile.nip)} disabled readOnly />
            </Field>
            <Field label={t('company.profile.registry.regon')} error={errors.regon}>
              <Input value={form.regon} disabled={disabled} inputMode='numeric' onChange={(e) => set('regon', e.target.value)} />
            </Field>
            <Field label={t('company.profile.registry.krs')} error={errors.krs}>
              <Input value={form.krs} disabled={disabled} inputMode='numeric' onChange={(e) => set('krs', e.target.value)} />
            </Field>
            <Field label={t('company.profile.registry.legalForm')} error={errors.legalForm}>
              <Input value={form.legalForm} disabled={disabled} onChange={(e) => set('legalForm', e.target.value)} />
            </Field>
            <Field label={t('company.profile.registry.address')} error={errors.address} className='sm:col-span-2'>
              <Input value={form.address} disabled={disabled} onChange={(e) => set('address', e.target.value)} autoComplete='street-address' />
            </Field>
          </Section>
          <Section title={t('company.profile.billing.title')} contentClassName='grid gap-4 pt-3 sm:grid-cols-2'>
            <Field label={t('company.profile.billing.email')} error={errors.invoiceEmail}>
              <Input type='email' value={form.invoiceEmail} disabled={disabled} onChange={(e) => set('invoiceEmail', e.target.value)} autoComplete='email' />
            </Field>
            <Field label={t('company.profile.billing.paymentTerm')}>
              <Select value={String(form.paymentTermDays)} disabled={disabled} onValueChange={(value) => set('paymentTermDays', Number(value))}>
                <SelectTrigger className='w-full sm:w-60'>
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  {PAYMENT_TERMS.map((days) => (
                    <SelectItem key={days} value={String(days)}>
                      {t('company.profile.billing.days', { count: days })}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </Field>
            <SwitchField
              className='sm:col-span-2'
              label={t('company.profile.billing.ksef')}
              description={t('company.profile.billing.ksefHint')}
              checked={form.ksef}
              disabled={disabled}
              onCheckedChange={(checked) => set('ksef', checked)}
            />
          </Section>
          {/* Enter in a field saves, like the header button. */}
          <button type='submit' hidden tabIndex={-1} aria-hidden />
        </form>
      </DetailPage>
      {canEdit ? <BankAccountDialog open={bankDialog.open} onOpenChange={bankDialog.onOpenChange} /> : null}
    </>
  );
}

/** DLG-801 Zmień rachunek bankowy — IBAN goes to the VAT white-list check; sales are paused until it passes. */
function BankAccountDialog({ open, onOpenChange }: { open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const change = useChangeBankAccountMutation();
  const [iban, setIban] = React.useState('');
  const [bankName, setBankName] = React.useState('');
  const [bankTouched, setBankTouched] = React.useState(false);
  const { reset } = change;

  React.useEffect(() => {
    if (open) {
      setIban('');
      setBankName('');
      setBankTouched(false);
      reset();
    }
  }, [open, reset]);

  const valid = isValidPlIban(iban);
  const detectedBank = valid ? bankNameFromIban(iban) : null;
  React.useEffect(() => {
    if (!bankTouched && detectedBank) setBankName(detectedBank);
  }, [detectedBank, bankTouched]);

  const hint = valid
    ? detectedBank
      ? t('company.profile.bankDialog.formatOk', { bank: detectedBank })
      : t('company.profile.bankDialog.formatOkNoBank')
    : t('company.profile.bankDialog.formatHint');

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('company.profile.bankDialog.title')}
      description={t('company.profile.bankDialog.description')}
      submitLabel={
        <>
          <Save aria-hidden />
          {t('company.profile.bankDialog.submit')}
        </>
      }
      submitting={change.isPending}
      submitDisabled={!iban.trim()}
      error={companyError(t, change.error)}
      onSubmit={() =>
        change.mutate(
          { iban, bankName },
          {
            onSuccess: () => {
              toast.success(t('company.profile.bankDialog.saved'));
              onOpenChange(false);
            },
          }
        )
      }
    >
      <Field label={t('company.profile.bankDialog.iban')} required hint={hint}>
        <Input
          value={iban}
          className='font-mono'
          autoComplete='off'
          spellCheck={false}
          placeholder='PL00 0000 0000 0000 0000 0000 0000'
          onChange={(e) => {
            setIban(e.target.value);
            if (change.isError) reset();
          }}
          onBlur={() => valid && setIban(formatIban(iban))}
        />
      </Field>
      <Field label={t('company.profile.bankDialog.bankName')}>
        <Input
          value={bankName}
          onChange={(e) => {
            setBankName(e.target.value);
            setBankTouched(true);
          }}
        />
      </Field>
      <Notice tone='warning' title={t('company.profile.bankDialog.warningTitle')}>
        {t('company.profile.bankDialog.warningText')}
      </Notice>
    </FormDialog>
  );
}
