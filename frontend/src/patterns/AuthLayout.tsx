import { Link } from '@tanstack/react-router';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { LanguageMenu } from '@/components/navigation/LanguageMenu';
import { ThemeToggleButton } from '@/components/navigation/ThemeToggleButton';
import { BrandLockup } from '@/components/shell/BrandLockup';
import { WORKSPACE_ACCENT, WORKSPACE_ORDER } from '@/components/shell/workspace-accent';
import { WORKSPACES } from '@/lib/access';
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
   * `card` (default): gentian brand panel + white form panel (sm / md); the wide `lg` card (SCR-007) stays
   * centred on the traffic-white ground.
   * `split`: PAT-07 brand panel 640 + form panel with the hero copy (Keycloak theme reference).
   */
  variant?: 'card' | 'split';
  /** Split: hero headline, description and stats of the brand panel. */
  hero?: { title: React.ReactNode; text?: React.ReactNode; stats?: { value: React.ReactNode; label: React.ReactNode }[] };
  className?: string;
  children: React.ReactNode;
}

function CornerControls({ className }: { className?: string }) {
  return (
    <div className={cn('absolute top-3 right-3 flex items-center gap-1', className)}>
      <LanguageMenu />
      <ThemeToggleButton />
    </div>
  );
}

/** Static RAL fan deck: one enamel swatch per workspace of the chain, fanned from a common rivet. */
function WorkspaceFanDeck() {
  const { t } = useTranslation();
  const count = WORKSPACE_ORDER.length;
  return (
    <div aria-hidden data-slot='auth-fan-deck' className='relative h-80 w-full max-w-110'>
      {WORKSPACE_ORDER.map((id, i) => {
        const accent = WORKSPACE_ACCENT[id];
        const Icon = WORKSPACES[id].icon;
        const angle = -(count - 1 - i) * 6;
        return (
          <div
            key={id}
            className={cn(
              'absolute bottom-6 left-0 flex h-14 w-[92%] items-start gap-2.5 rounded-md border border-sidebar/40 px-4 pt-2.5',
              accent.bg,
              accent.fg
            )}
            style={{ transform: `rotate(${angle}deg)`, transformOrigin: '28px 50%' }}
          >
            <span className='mt-0.5 mr-auto size-2.5 shrink-0 rounded-full border border-current/40 bg-sidebar' />
            <Icon className='size-4 shrink-0' />
            <span className='font-label truncate text-sm leading-4 font-semibold tracking-[0.05em] uppercase'>{t(`${WORKSPACES[id].i18nKey}.title`)}</span>
            <span className='w-16 shrink-0 text-right font-mono text-[0.6875rem] leading-4 font-medium opacity-85'>RAL {accent.ral}</span>
          </div>
        );
      })}
    </div>
  );
}

/** Gentian brand panel: logo, the workspace fan deck, optional hero copy and stats. */
function BrandPanel({ hero }: { hero?: AuthLayoutProps['hero'] }) {
  const { t } = useTranslation();
  return (
    <aside className='hidden min-h-dvh flex-col justify-between gap-10 bg-sidebar p-10 text-sidebar-accent-foreground lg:flex'>
      <Link
        to='/'
        aria-label={t('shell.sidebar.home')}
        className='self-start rounded-sm outline-none focus-visible:ring-2 focus-visible:ring-sidebar-ring focus-visible:ring-offset-2 focus-visible:ring-offset-sidebar'
      >
        <BrandLockup tone='rail' />
      </Link>
      <div className='flex flex-col gap-8'>
        {hero ? (
          <div className='flex flex-col gap-3'>
            <p className='type-display max-w-md text-sidebar-accent-foreground'>{hero.title}</p>
            {hero.text ? <p className='type-body max-w-md text-sidebar-foreground/80'>{hero.text}</p> : null}
          </div>
        ) : null}
        <WorkspaceFanDeck />
      </div>
      {hero?.stats ? (
        <dl className='flex gap-8 border-t border-sidebar-border pt-6'>
          {hero.stats.map((stat, i) => (
            <div key={i} className='flex flex-col'>
              <dt className='type-heading-3 order-1 font-mono tabular-nums'>{stat.value}</dt>
              <dd className='type-label order-2 text-sidebar-foreground/70'>{stat.label}</dd>
            </div>
          ))}
        </dl>
      ) : (
        <span className='flex items-center gap-2 font-mono text-[0.625rem] leading-4 text-sidebar-foreground/70'>
          <span className='size-3 rounded-[1px] border border-sidebar-accent-foreground bg-sidebar' />
          RAL 5010 · Enzianblau
        </span>
      )}
    </aside>
  );
}

/** PAT-07 Auth (27:3127) and the auth-card frames of "00 · Auth & Shell". Composition only. */
export function AuthLayout({ title, footnote, size = 'sm', variant = 'card', hero, className, children }: AuthLayoutProps) {
  const { t } = useTranslation();

  if (variant === 'split') {
    return (
      <div className='relative grid min-h-dvh bg-card lg:grid-cols-[640px_1fr]'>
        <BrandPanel hero={hero} />
        <main className='flex items-center justify-center px-4 py-12'>
          <div className='flex w-full max-w-100 flex-col gap-5'>
            <BrandLockup className='lg:hidden' />
            {title ? <h1 className='type-heading-2'>{title}</h1> : null}
            {children}
            {footnote ? <p className='type-caption text-muted-foreground'>{footnote}</p> : null}
          </div>
        </main>
        <CornerControls />
      </div>
    );
  }

  const card = (
    <section
      aria-label={typeof title === 'string' ? title : undefined}
      className={cn('flex w-full flex-col gap-5 rounded-lg border border-border bg-card p-6 text-card-foreground sm:p-8', CARD_WIDTH[size], className)}
    >
      {title ? <h1 className={size === 'lg' ? 'type-heading-1' : 'type-heading-2'}>{title}</h1> : null}
      {children}
    </section>
  );

  // SCR-007 workspace picker: a wide card of workspace swatches on the traffic-white ground.
  if (size === 'lg') {
    return (
      <div className='relative flex min-h-dvh flex-col items-center justify-center gap-6 bg-background px-4 py-12'>
        <Link to='/' aria-label={t('shell.sidebar.home')} className='rounded-sm outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2'>
          <BrandLockup />
        </Link>
        <main className='flex w-full flex-col items-center'>{card}</main>
        {footnote ? <div className='type-caption max-w-150 text-center text-muted-foreground'>{footnote}</div> : null}
        <CornerControls />
      </div>
    );
  }

  return (
    <div className='relative grid min-h-dvh bg-background lg:grid-cols-[minmax(0,5fr)_minmax(0,7fr)] lg:bg-card'>
      <BrandPanel />
      <div className='flex flex-col items-center justify-center gap-6 px-4 py-12'>
        <Link to='/' aria-label={t('shell.sidebar.home')} className='rounded-sm outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 lg:hidden'>
          <BrandLockup />
        </Link>
        <main className='flex w-full flex-col items-center'>{card}</main>
        {footnote ? <div className='type-caption max-w-150 text-center text-muted-foreground'>{footnote}</div> : null}
      </div>
      <CornerControls />
    </div>
  );
}
AuthLayout.displayName = 'AuthLayout';
