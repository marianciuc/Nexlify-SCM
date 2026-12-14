import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { UserMenu } from '@/components/auth/UserMenu';
import { WORKSPACE_ACCENT } from '@/components/shell/workspace-accent';
import { Separator } from '@/components/ui/separator';
import { SidebarTrigger } from '@/components/ui/sidebar';
import type { WorkspaceId } from '@/lib/access';
import { cn } from '@/lib/utils';
import useAuthStore from '@/service/auth/auth-store';

import { GlobalSearch } from './GlobalSearch';
import { LanguageMenu } from './LanguageMenu';
import { NotificationBell } from './NotificationBell';
import { ShellBreadcrumbs } from './ShellBreadcrumbs';
import { ThemeToggleButton } from './ThemeToggleButton';

export interface TopbarProps {
  workspace: WorkspaceId;
  /** Accessible name of the banner landmark ("Panel zakupów (Zakupy)"). */
  ariaLabel?: string;
  /** Company NIP shown in mono on the company plate (when known). */
  companyNip?: string | null;
}

function companyInitials(name: string): string {
  const words = name
    .replace(/["„”«»]/g, '')
    .split(/\s+/)
    .filter(word => /^[\p{L}\d]/u.test(word) && !/^(sp\.?|s\.a\.?|z|o\.o\.?|sa)$/i.test(word));
  const [first = name, second] = words;
  return (second ? first.charAt(0) + second.charAt(0) : first.slice(0, 2)).toUpperCase();
}

/** Company plate: initials tile in the workspace enamel + name + NIP (mono). */
function CompanyPlate({
  workspace,
  name,
  nip,
}: {
  workspace: WorkspaceId;
  name: string;
  nip?: string | null;
}) {
  const accent = WORKSPACE_ACCENT[workspace];
  return (
    <span
      data-slot='company-plate'
      title={name}
      className='hidden h-9 min-w-0 max-w-80 items-center gap-2 rounded-md border border-border bg-card pr-3 pl-1.5 md:flex'
    >
      <span
        aria-hidden
        className={cn(
          'font-label flex size-6 shrink-0 items-center justify-center rounded-sm text-[0.6875rem] font-semibold',
          accent.bg,
          accent.fg
        )}
      >
        {companyInitials(name)}
      </span>
      <span className='type-body-strong truncate text-foreground'>{name}</span>
      {nip ? (
        <span className='shrink-0 font-mono text-[0.6875rem] text-muted-foreground tabular-nums max-xl:hidden'>
          NIP {nip}
        </span>
      ) : null}
    </span>
  );
}

/**
 * Topbar, 56 px white bar with a bottom rule: sidebar toggle (84 SCR-009.07), breadcrumbs led by the
 * workspace swatch, global search (⌘K), company plate, bell → DRW-001, theme, language, avatar menu.
 */
export function Topbar({ workspace, ariaLabel, companyNip }: TopbarProps) {
  const { t } = useTranslation();
  const companyName = useAuthStore(state => state.userData?.companyName);
  return (
    <header
      aria-label={ariaLabel}
      className='sticky top-0 z-30 flex h-14 shrink-0 items-center gap-2 border-b border-border bg-card px-3 sm:gap-3 sm:px-4 md:px-6'
    >
      <SidebarTrigger aria-label={t('shell.topbar.toggleSidebar')} className='size-8 shrink-0' />
      <Separator orientation='vertical' className='h-5!' />
      {/* Crumbs take the leftover width and ellipsise; everything to their right is shrink-0 so it never squeezes them into overlap. */}
      <div className='min-w-0 flex-1 overflow-hidden lg:max-w-[40%] lg:flex-none'>
        <ShellBreadcrumbs workspace={workspace} />
      </div>
      <GlobalSearch className='shrink-0 lg:ml-4 lg:min-w-44 lg:shrink' />
      <div className='ml-auto flex min-w-0 shrink-0 items-center gap-1'>
        {companyName ? (
          <CompanyPlate workspace={workspace} name={companyName} nip={companyNip} />
        ) : null}
        <div className='flex items-center gap-0.5 md:ml-2'>
          <NotificationBell />
          <ThemeToggleButton />
          <LanguageMenu />
        </div>
        <UserMenu variant='avatar' className='ml-1.5' />
      </div>
    </header>
  );
}
