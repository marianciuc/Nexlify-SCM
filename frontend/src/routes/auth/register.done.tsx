import { createFileRoute, Link } from '@tanstack/react-router';
import { ArrowRight, FileText, KeyRound, Mail, ShieldCheck } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { StatusChecklist } from '@/components/shell/StatusChecklist';
import { buttonVariants } from '@/components/ui/button-variants';
import { AuthLayout } from '@/patterns/AuthLayout';

type DoneSearch = { email?: string };

/** SCR-006 Rejestracja przyjęta (PUBLIC): password link sent, onboarding next steps (84 SCR-006.01 → SCR-002). */
export const Route = createFileRoute('/auth/register/done')({
  validateSearch: (search: Record<string, unknown>): DoneSearch => (typeof search.email === 'string' ? { email: search.email } : {}),
  component: RegisteredPage,
});

function RegisteredPage() {
  const { t } = useTranslation();
  const { email } = Route.useSearch();
  return (
    <AuthLayout size='sm' footnote={t('auth.registered.help')} className='max-w-[480px]'>
      <div className='flex flex-col items-center gap-2 text-center'>
        <span aria-hidden className='flex size-10 items-center justify-center rounded-full bg-muted text-muted-foreground'>
          <Mail className='size-5' />
        </span>
        <h1 className='type-heading-3'>{t('auth.registered.title')}</h1>
        <p className='type-body text-muted-foreground'>{t('auth.registered.text', { email: email ?? '—' })}</p>
      </div>
      <StatusChecklist
        variant='inset'
        title={t('auth.registered.next')}
        items={[
          { id: 'password', icon: KeyRound, label: t('auth.registered.setPassword'), caption: t('auth.registered.setPasswordCaption'), chip: { tone: 'success', icon: Mail, label: t('auth.registered.now') } },
          { id: 'profile', icon: FileText, label: t('auth.registered.profile'), caption: t('auth.registered.profileCaption'), chip: { tone: 'neutral', icon: FileText, label: t('auth.registered.minutes') } },
          { id: 'verification', icon: ShieldCheck, label: t('auth.registered.verification'), caption: t('auth.registered.verificationCaption'), chip: { tone: 'neutral', icon: ShieldCheck, label: t('auth.registered.platform') } },
        ]}
      />
      <div className='flex justify-end'>
        <Link to='/auth/login' className={buttonVariants()}>
          <ArrowRight aria-hidden />
          {t('auth.registered.goToLogin')}
        </Link>
      </div>
    </AuthLayout>
  );
}
