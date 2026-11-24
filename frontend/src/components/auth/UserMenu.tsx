import { Link, useNavigate } from '@tanstack/react-router';
import { Bell, EllipsisVertical, LogOut, UserRound } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { displayName, initials, sortRoles } from '@/components/shell/session-helpers';
import { Avatar, AvatarFallback } from '@/components/ui/avatar';
import { Button } from '@/components/ui/button';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { useSidebar } from '@/components/ui/sidebar';
import { useAccessSubject } from '@/lib/access';
import { cn } from '@/lib/utils';
import useAuthStore from '@/service/auth/auth-store';

/** "Kupiec · Administrator" — short role names of the signed-in user. */
export function useRoleSummary(kind: 'short' | 'long' = 'short'): string {
  const { t } = useTranslation();
  const subject = useAccessSubject();
  return sortRoles(subject.roles)
    .map((code) => t(`shell.roles.${kind}.${code}`))
    .join(kind === 'short' ? ' · ' : ', ');
}

function MenuItems() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const user = useAuthStore((state) => state.userData);
  const logout = () => {
    useAuthStore.getState().logout();
    void navigate({ to: '/' });
  };
  return (
    <>
      <DropdownMenuLabel className='grid gap-0.5 font-normal'>
        <span className='type-body-strong truncate'>{displayName(user)}</span>
        {user?.email ? <span className='type-caption truncate text-muted-foreground'>{user.email}</span> : null}
        {user?.companyName ? <span className='type-caption truncate text-muted-foreground'>{user.companyName}</span> : null}
      </DropdownMenuLabel>
      <DropdownMenuSeparator />
      <DropdownMenuItem asChild>
        <Link to='/settings/profile'>
          <UserRound aria-hidden />
          {t('shell.userMenu.profile')}
        </Link>
      </DropdownMenuItem>
      <DropdownMenuItem asChild>
        <Link to='/settings/notifications'>
          <Bell aria-hidden />
          {t('shell.userMenu.notifications')}
        </Link>
      </DropdownMenuItem>
      <DropdownMenuSeparator />
      <DropdownMenuItem variant='destructive' onSelect={logout}>
        <LogOut aria-hidden />
        {t('shell.userMenu.logout')}
      </DropdownMenuItem>
    </>
  );
}

export interface UserMenuProps {
  /** `sidebar` = Figma Sidebar footer (avatar, name, roles, ⋮); `icon` = ⋮ button (MobileHeader). */
  variant?: 'sidebar' | 'icon';
  className?: string;
}

/** User menu (84 SCR-009.04–06): Mój profil → SCR-016, Powiadomienia → SCR-015, Wyloguj → SCR-001. */
export function UserMenu({ variant = 'sidebar', className }: UserMenuProps) {
  const { t } = useTranslation();
  const user = useAuthStore((state) => state.userData);
  const roles = useRoleSummary('short');
  const name = displayName(user);

  if (variant === 'icon') {
    return (
      <DropdownMenu>
        <DropdownMenuTrigger asChild>
          <Button variant='ghost' size='icon-lg' aria-label={t('shell.userMenu.open', { name })} className={className}>
            <EllipsisVertical aria-hidden />
          </Button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align='end' className='w-64'>
          <MenuItems />
        </DropdownMenuContent>
      </DropdownMenu>
    );
  }

  return <SidebarUserButton name={name} roles={roles} initialsText={initials(user)} className={className} />;
}

function SidebarUserButton({ name, roles, initialsText, className }: { name: string; roles: string; initialsText: string; className?: string }) {
  const { t } = useTranslation();
  const { state } = useSidebar();
  const collapsed = state === 'collapsed';
  return (
    <DropdownMenu>
      <DropdownMenuTrigger
        aria-label={t('shell.userMenu.open', { name })}
        className={cn(
          'flex w-full items-center gap-2.5 rounded-md p-1 text-left outline-none hover:bg-sidebar-accent focus-visible:ring-2 focus-visible:ring-sidebar-ring',
          collapsed && 'justify-center',
          className
        )}
      >
        <Avatar className='size-8'>
          <AvatarFallback className='type-caption-strong bg-secondary text-secondary-foreground'>{initialsText}</AvatarFallback>
        </Avatar>
        {!collapsed && (
          <>
            <span className='flex min-w-0 flex-1 flex-col'>
              <span className='type-body-strong truncate text-sidebar-foreground'>{name}</span>
              {roles ? <span className='type-caption truncate text-muted-foreground'>{roles}</span> : null}
            </span>
            <EllipsisVertical aria-hidden className='size-4 shrink-0 text-muted-foreground' />
          </>
        )}
      </DropdownMenuTrigger>
      <DropdownMenuContent align='end' side={collapsed ? 'right' : 'top'} className='w-64'>
        <MenuItems />
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

export default UserMenu;
