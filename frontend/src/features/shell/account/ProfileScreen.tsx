import { Download, ExternalLink, Monitor, Smartphone } from 'lucide-react';
import { useTheme } from 'next-themes';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { keycloakAccountUrl, useSessionsQuery } from '@/api/account';
import { useRoleSummary } from '@/components/auth/UserMenu';
import { Field } from '@/components/forms/FormField';
import { DetailLayout } from '@/components/layout/DetailLayout';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { GdprExportDialog } from '@/components/shell/GdprExportDialog';
import { displayName } from '@/components/shell/session-helpers';
import { StatusChecklist } from '@/components/shell/StatusChecklist';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { useLocale } from '@/hooks/useLocale';
import { StateFrame } from '@/patterns/StateFrame';
import useAuthStore from '@/service/auth/auth-store';
import { LOCALE_NAMES, SUPPORTED_LOCALES, type Locale } from '@/types/generated-locale';

function Row({ label, value }: { label: React.ReactNode; value: React.ReactNode }) {
  return (
    <div className='flex flex-wrap items-baseline justify-between gap-x-4 gap-y-0.5 py-1'>
      <dt className='type-body text-muted-foreground'>{label}</dt>
      <dd className='type-body-strong text-right text-foreground'>{value || '—'}</dd>
    </div>
  );
}

/** SCR-016 Mój profil (84 SCR-016.01 język, .02 DLG-002, .03 Keycloak account). */
export function ProfileScreen() {
  const { t } = useTranslation();
  const user = useAuthStore((state) => state.userData);
  const roles = useRoleSummary('long');
  const { locale, setLocale } = useLocale();
  const { theme, setTheme } = useTheme();
  const sessions = useSessionsQuery();
  const exportDialog = useUrlDialog('DLG-002');
  const name = displayName(user);

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <PageHeader title={t('shell.profile.title')} subtitle={t('shell.profile.subtitle')} />
      <DetailLayout
        asideLabel={t('shell.profile.privacy')}
        aside={
          <>
            <Section title={t('shell.profile.privacy')}>
              <div className='flex flex-col items-start gap-3'>
                <p className='type-body text-muted-foreground'>{t('shell.profile.privacyText')}</p>
                <Button variant='outline' onClick={exportDialog.openDialog}>
                  <Download aria-hidden />
                  {t('shell.profile.download')}
                </Button>
              </div>
            </Section>
            <Section title={t('shell.profile.sessions')}>
              {sessions.isLoading ? (
                <StateFrame type='loading' size='section' loadingPreset='text' loadingCount={2} />
              ) : sessions.isError ? (
                <StateFrame type='error' size='section' onRetry={() => void sessions.refetch()} />
              ) : (
                <StatusChecklist
                  items={(sessions.data ?? []).map((s) => ({
                    id: s.id,
                    icon: s.kind === 'mobile' ? Smartphone : Monitor,
                    label: s.device,
                    caption: s.detail,
                    chip: s.current ? { tone: 'success', label: t('shell.profile.active') } : undefined,
                  }))}
                />
              )}
            </Section>
          </>
        }
      >
        <Section title={t('shell.profile.account')}>
          <dl className='flex flex-col'>
            <Row label={t('shell.profile.name')} value={name} />
            <Row label={t('shell.profile.email')} value={user?.email} />
            <Row label={t('shell.profile.company')} value={user?.companyName} />
            <Row label={t('shell.profile.roles')} value={roles} />
          </dl>
          <a href={keycloakAccountUrl()} target='_blank' rel='noreferrer' className={buttonVariants({ variant: 'outline', className: 'mt-3' })}>
            <ExternalLink aria-hidden />
            {t('shell.profile.changePassword')}
          </a>
        </Section>
        <Section title={t('shell.profile.preferences')}>
          <div className='grid gap-4 sm:grid-cols-2'>
            <Field label={t('shell.profile.language')}>
              <Select value={locale} onValueChange={(value) => setLocale(value as Locale)}>
                <SelectTrigger className='w-full'>
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  {SUPPORTED_LOCALES.map((code) => (
                    <SelectItem key={code} value={code}>
                      {LOCALE_NAMES[code]}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </Field>
            <Field label={t('shell.profile.theme')}>
              <Select value={theme ?? 'system'} onValueChange={setTheme}>
                <SelectTrigger className='w-full'>
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  {(['light', 'dark', 'system'] as const).map((mode) => (
                    <SelectItem key={mode} value={mode}>
                      {t(`shell.profile.themes.${mode}`)}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </Field>
          </div>
        </Section>
      </DetailLayout>
      <GdprExportDialog
        open={exportDialog.open}
        onOpenChange={exportDialog.onOpenChange}
        subject={[name, user?.email].filter(Boolean).join(' · ')}
      />
    </div>
  );
}
