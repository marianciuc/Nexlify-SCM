import { Link } from '@tanstack/react-router';
import * as React from 'react';

import { PageHeader, type PageHeaderProps } from '@/components/layout/PageHeader';
import { cn } from '@/lib/utils';

export interface SettingsNavItem {
  id: string;
  label: React.ReactNode;
  /** Route of the section; omit and use `onSelect` for in-page sections. */
  to?: string;
  onSelect?: () => void;
}

export interface SettingsPageProps {
  header: Omit<PageHeaderProps, 'type'>;
  /** Left settings navigation (220 px). Omit for a single-section page. */
  nav?: SettingsNavItem[];
  activeId?: string;
  navLabel?: string;
  /** Section cards (Section / Card with SwitchField rows). */
  children: React.ReactNode;
  /** Footer actions, right-aligned: Anuluj / Zapisz zmiany. */
  footer?: React.ReactNode;
  className?: string;
}

/** PAT-06 Settings (26:3024): settings nav 220 + card sections + footer actions. */
export function SettingsPage({ header, nav, activeId, navLabel, children, footer, className }: SettingsPageProps) {
  return (
    <div data-slot='settings-page' className={cn('flex min-w-0 flex-col gap-5', className)}>
      <PageHeader type='list' {...header} />
      <div className={cn('grid min-w-0 gap-6', nav && 'lg:grid-cols-[220px_minmax(0,1fr)]')}>
        {nav ? (
          <nav aria-label={navLabel} className='flex gap-1 overflow-x-auto lg:flex-col'>
            {nav.map((item) => {
              const active = item.id === activeId;
              const cls = cn(
                'type-body shrink-0 rounded-sm px-3 py-2 text-left whitespace-nowrap outline-none transition-colors duration-[140ms] hover:bg-accent/40 hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2',
                active ? 'bg-accent font-medium text-foreground' : 'text-muted-foreground'
              );
              return item.to ? (
                <Link key={item.id} to={item.to} aria-current={active ? 'page' : undefined} className={cls}>
                  {item.label}
                </Link>
              ) : (
                <button key={item.id} type='button' aria-current={active ? 'true' : undefined} onClick={item.onSelect} className={cls}>
                  {item.label}
                </button>
              );
            })}
          </nav>
        ) : null}
        <div className='flex min-w-0 flex-col gap-6'>
          {children}
          {footer ? <div className='flex flex-wrap items-center justify-end gap-2'>{footer}</div> : null}
        </div>
      </div>
    </div>
  );
}
