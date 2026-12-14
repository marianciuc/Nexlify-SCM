import { Link } from '@tanstack/react-router';
import { ArrowRight, Gavel, ShieldCheck, Truck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { LanguageMenu } from '@/components/navigation/LanguageMenu';
import { ThemeToggleButton } from '@/components/navigation/ThemeToggleButton';
import { BrandLockup } from '@/components/shell/BrandLockup';
import { StatusChip } from '@/components/status/StatusChip';
import { buttonVariants } from '@/components/ui/button-variants';
import { Card } from '@/components/ui/card';
import { cn } from '@/lib/utils';
import useAuthStore from '@/service/auth/auth-store';

import { RouteSchematic } from './RouteSchematic';

const STEPS = [
  { key: 'register', icon: ShieldCheck },
  { key: 'trade', icon: Gavel },
  { key: 'deliver', icon: Truck },
] as const;

/** SCR-001 Strona startowa (62:28): value proposition, "Jak to działa", sign-in / registration (84 SCR-001.01–03). */
export function LandingPage() {
  const { t } = useTranslation();
  const isAuthenticated = useAuthStore((state) => state.isAuthenticated);

  return (
    <div className='flex min-h-dvh flex-col bg-background text-foreground'>
      <a href='#main-content' className='skip-to-content'>
        {t('header.skipToContent')}
      </a>
      <header className='border-b border-border'>
        <div className='mx-auto flex h-18 w-full max-w-[1280px] items-center gap-3 px-4 md:px-8 xl:px-0'>
          <Link to='/' className='rounded-md outline-none focus-visible:ring-2 focus-visible:ring-ring'>
            <BrandLockup />
          </Link>
          <div className='flex-1' />
          <LanguageMenu variant='label' className='max-sm:hidden' />
          <LanguageMenu className='sm:hidden' />
          <ThemeToggleButton />
          {isAuthenticated ? (
            <Link to='/workspace' className={cn(buttonVariants({ variant: 'default' }), 'max-sm:hidden')}>
              {t('shell.landing.openWorkspace')}
            </Link>
          ) : (
            <>
              <Link to='/auth/login' className={cn(buttonVariants({ variant: 'outline' }), 'max-sm:hidden')}>
                {t('shell.landing.login')}
              </Link>
              <Link to='/auth/register' className={cn(buttonVariants({ variant: 'default' }), 'max-sm:hidden')}>
                {t('shell.landing.register')}
              </Link>
            </>
          )}
        </div>
      </header>

      <main id='main-content' tabIndex={-1} className='mx-auto flex w-full max-w-[1280px] flex-1 flex-col gap-10 px-4 py-12 outline-none md:px-8 md:py-18 xl:px-0'>
        <div className='grid items-center gap-6 lg:grid-cols-[minmax(0,1fr)_520px]'>
          <div className='flex flex-col gap-6'>
            <p className='type-caption-strong text-primary'>{t('shell.landing.eyebrow')}</p>
            <h1 className='type-display text-balance'>{t('shell.landing.title')}</h1>
            <p className='type-body-lg text-muted-foreground'>{t('shell.landing.text')}</p>
            <div className='flex flex-wrap gap-2'>
              {isAuthenticated ? (
                <Link to='/workspace' className={buttonVariants({ size: 'lg' })}>
                  <ArrowRight aria-hidden />
                  {t('shell.landing.openWorkspace')}
                </Link>
              ) : (
                <>
                  <Link to='/auth/register' className={buttonVariants({ size: 'lg' })}>
                    <ArrowRight aria-hidden />
                    {t('shell.landing.register')}
                  </Link>
                  <Link to='/auth/login' className={buttonVariants({ size: 'lg', variant: 'outline' })}>
                    {t('shell.landing.login')}
                  </Link>
                </>
              )}
            </div>
          </div>
          <Card className='gap-0 overflow-hidden p-2'>
            <div className='h-80 overflow-hidden rounded-lg border border-border'>
              <RouteSchematic label={t('shell.landing.mapLabel')} />
            </div>
          </Card>
        </div>

        <section aria-labelledby='how-it-works' className='flex flex-col gap-10'>
          <h2 id='how-it-works' className='type-heading-1'>
            {t('shell.landing.howItWorks')}
          </h2>
          <ol className='grid gap-4 md:grid-cols-3'>
            {STEPS.map(({ key, icon }) => (
              <li key={key}>
                <Card className='h-full gap-3 p-5'>
                  <h3 className='type-heading-3'>{t(`shell.landing.steps.${key}.title`)}</h3>
                  <p className='type-body flex-1 text-muted-foreground'>{t(`shell.landing.steps.${key}.text`)}</p>
                  <StatusChip tone='info' icon={icon} label={t(`shell.landing.steps.${key}.chip`)} className='self-start' />
                </Card>
              </li>
            ))}
          </ol>
        </section>
      </main>

      <footer className='bg-muted'>
        <p className='type-caption mx-auto w-full max-w-[1280px] px-4 py-6 text-muted-foreground md:px-8 xl:px-0'>{t('shell.landing.footer')}</p>
      </footer>
    </div>
  );
}
