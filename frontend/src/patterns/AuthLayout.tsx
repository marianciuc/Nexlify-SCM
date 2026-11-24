import { Link } from '@tanstack/react-router';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { LanguageMenu } from '@/components/navigation/LanguageMenu';
import { ThemeToggleButton } from '@/components/navigation/ThemeToggleButton';
import { BrandLockup } from '@/components/shell/BrandLockup';
import { cn } from '@/lib/utils';

const CARD_WIDTH = {
  sm: 'max-w-110', // 440 — SCR-002/004/008
  md: 'max-w-150', // 600 — SCR-005
  lg: 'max-w-240', // 960 — SCR-007
} as const;

export interface AuthLayoutProps {
  /** Card heading (heading/1 or heading/2 depending on the screen). */
  title?: React.ReactNode;
  /** Muted caption under the card ("Masz już konto? Zaloguj się", correlation id). */
  footnote?: React.ReactNode;
  size?: keyof typeof CARD_WIDTH;
  /**
   * `card` (default): logo + centred auth card on the muted background (SCR-002…008).
   * `split`: PAT-07 brand panel 640 + form panel (Keycloak theme reference).
   */
  variant?: 'card' | 'split';
  /** Split: hero headline, description and stats of the brand panel. */
  hero?: { title: React.ReactNode; text?: React.ReactNode; stats?: { value: React.ReactNode; label: React.ReactNode }[] };
  className?: string;
  children: React.ReactNode;
}

function CornerControls() {
  return (
    <div className='absolute top-3 right-3 flex items-center gap-1'>
      <LanguageMenu />
      <ThemeToggleButton />
    </div>
  );
}

/** PAT-07 Auth (27:3127) and the auth-card frames of "00 · Auth & Shell". Composition only. */
export function AuthLayout({ title, footnote, size = 'sm', variant = 'card', hero, className, children }: AuthLayoutProps) {
  const { t } = useTranslation();
  const card = (
    <section
      aria-label={typeof title === 'string' ? title : undefined}
      className={cn('flex w-full flex-col gap-5 rounded-lg border border-border bg-card p-6 text-card-foreground shadow-sm sm:p-8', CARD_WIDTH[size], className)}
    >
      {title ? <h1 className={size === 'lg' ? 'type-heading-1' : 'type-heading-2'}>{title}</h1> : null}
      {children}
    </section>
  );

  if (variant === 'split') {
    return (
      <div className='relative grid min-h-dvh bg-background lg:grid-cols-[640px_1fr]'>
        <aside className='dark hidden flex-col justify-between bg-background p-10 text-foreground lg:flex'>
          <BrandLockup />
          {hero ? (
            <div className='flex flex-col gap-3'>
              <p className='type-display max-w-md'>{hero.title}</p>
              {hero.text ? <p className='type-body max-w-md text-muted-foreground'>{hero.text}</p> : null}
            </div>
          ) : null}
          {hero?.stats ? (
            <dl className='flex gap-8'>
              {hero.stats.map((stat, i) => (
                <div key={i} className='flex flex-col'>
                  <dt className='type-heading-3 order-1'>{stat.value}</dt>
                  <dd className='type-caption order-2 text-muted-foreground'>{stat.label}</dd>
                </div>
              ))}
            </dl>
          ) : null}
        </aside>
        <main className='flex items-center justify-center px-4 py-12'>
          <div className='flex w-full max-w-100 flex-col gap-5'>
            {title ? <h1 className='type-heading-2'>{title}</h1> : null}
            {children}
            {footnote ? <p className='type-caption text-muted-foreground'>{footnote}</p> : null}
          </div>
        </main>
        <CornerControls />
      </div>
    );
  }

  return (
    <div className='relative flex min-h-dvh flex-col items-center justify-center gap-6 bg-muted px-4 py-12'>
      <Link to='/' aria-label={t('shell.sidebar.home')} className='rounded-md outline-none focus-visible:ring-2 focus-visible:ring-ring'>
        <BrandLockup />
      </Link>
      <main className='flex w-full flex-col items-center'>{card}</main>
      {footnote ? <div className='type-caption max-w-150 text-center text-muted-foreground'>{footnote}</div> : null}
      <CornerControls />
    </div>
  );
}
AuthLayout.displayName = 'AuthLayout';
