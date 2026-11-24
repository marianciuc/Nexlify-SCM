import { Link } from '@tanstack/react-router';
import { Check, ChevronsUpDown, LayoutGrid } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { WORKSPACE_ACCENT } from '@/components/shell/workspace-accent';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { useSidebar } from '@/components/ui/sidebar';
import { WORKSPACES, accessibleWorkspaces, getWorkspaceLanding, useAccessSubject, type WorkspaceId } from '@/lib/access';
import { cn } from '@/lib/utils';

function AccentTile({ workspace, size = 'sm' }: { workspace: WorkspaceId; size?: 'sm' | 'md' }) {
  const Icon = WORKSPACES[workspace].icon;
  return (
    <span
      aria-hidden
      data-workspace-marker={workspace}
      className={cn(
        'flex shrink-0 items-center justify-center rounded-sm text-white',
        size === 'sm' ? 'size-6 [&>svg]:size-3.5' : 'size-8 [&>svg]:size-4',
        WORKSPACE_ACCENT[workspace].bg
      )}
    >
      <Icon />
    </span>
  );
}

export interface WorkspaceSwitcherProps {
  workspace: WorkspaceId;
  /** Second line of the trigger — the company name. */
  companyName?: string;
}

/**
 * Sidebar workspace switcher (Figma Sidebar header, 84 SCR-009.02): accent tile in the `ws-*` colour +
 * workspace + company. Lists the accessible workspaces and "Wszystkie przestrzenie" (SCR-007).
 */
export function WorkspaceSwitcher({ workspace, companyName }: WorkspaceSwitcherProps) {
  const { t } = useTranslation();
  const subject = useAccessSubject();
  const { state } = useSidebar();
  const collapsed = state === 'collapsed';
  const others = accessibleWorkspaces(subject);
  const title = t(`${WORKSPACES[workspace].i18nKey}.title`);

  return (
    <DropdownMenu>
      <DropdownMenuTrigger
        aria-label={t('shell.switcher.label', { title })}
        data-workspace={workspace}
        className={cn(
          'flex w-full items-center gap-2 rounded-md border border-sidebar-border px-2 py-1.5 text-left outline-none',
          'hover:bg-sidebar-accent focus-visible:ring-2 focus-visible:ring-sidebar-ring data-[state=open]:bg-sidebar-accent',
          collapsed && 'size-10 justify-center border-transparent p-0'
        )}
      >
        <AccentTile workspace={workspace} />
        {!collapsed && (
          <>
            <span className='flex min-w-0 flex-1 flex-col'>
              <span className='type-body-strong truncate text-sidebar-foreground'>{title}</span>
              {companyName ? <span className='type-caption truncate text-muted-foreground'>{companyName}</span> : null}
            </span>
            <ChevronsUpDown aria-hidden className='size-4 shrink-0 text-muted-foreground' />
          </>
        )}
      </DropdownMenuTrigger>
      <DropdownMenuContent align='start' side={collapsed ? 'right' : 'bottom'} className='w-60'>
        <DropdownMenuLabel className='type-caption text-muted-foreground'>{t('shell.switcher.heading')}</DropdownMenuLabel>
        {others.map((id) => {
          const landing = getWorkspaceLanding(subject, id);
          if (!landing) return null;
          return (
            <DropdownMenuItem key={id} asChild>
              <Link to={landing} className='gap-2'>
                <AccentTile workspace={id} />
                <span className='flex-1'>{t(`${WORKSPACES[id].i18nKey}.title`)}</span>
                {id === workspace ? <Check aria-hidden className='size-4 text-primary' /> : null}
              </Link>
            </DropdownMenuItem>
          );
        })}
        <DropdownMenuSeparator />
        <DropdownMenuItem asChild>
          <Link to='/workspace' className='gap-2'>
            <LayoutGrid aria-hidden className='size-4' />
            {t('shell.switcher.all')}
          </Link>
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

export { AccentTile as WorkspaceAccentTile };
