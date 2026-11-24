import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Separator } from '@/components/ui/separator';
import { SidebarTrigger } from '@/components/ui/sidebar';
import type { WorkspaceId } from '@/lib/access';

import { GlobalSearch } from './GlobalSearch';
import { LanguageMenu } from './LanguageMenu';
import { NotificationBell } from './NotificationBell';
import { ShellBreadcrumbs } from './ShellBreadcrumbs';
import { ThemeToggleButton } from './ThemeToggleButton';

export interface TopbarProps {
  workspace: WorkspaceId;
  /** Accessible name of the banner landmark ("Panel zakupów (Zakupy)"). */
  ariaLabel?: string;
}

/**
 * Figma Topbar (17:2594), 56 px: sidebar toggle (84 SCR-009.07), breadcrumbs, global search (⌘K),
 * bell → DRW-001, theme, language. Width = viewport − sidebar.
 */
export function Topbar({ workspace, ariaLabel }: TopbarProps) {
  const { t } = useTranslation();
  return (
    <header
      aria-label={ariaLabel}
      className='sticky top-0 z-30 flex h-14 shrink-0 items-center gap-3 border-b border-border bg-background px-4'
    >
      <SidebarTrigger aria-label={t('shell.topbar.toggleSidebar')} className='size-8 shrink-0' />
      <Separator orientation='vertical' className='h-5!' />
      <div className='min-w-0 flex-1'>
        <ShellBreadcrumbs workspace={workspace} />
      </div>
      <div className='flex shrink-0 items-center gap-1'>
        <GlobalSearch className='mr-2' />
        <NotificationBell />
        <ThemeToggleButton />
        <LanguageMenu />
      </div>
    </header>
  );
}
