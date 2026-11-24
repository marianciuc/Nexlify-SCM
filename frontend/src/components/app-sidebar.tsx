import { Link, useRouterState } from '@tanstack/react-router';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { UserMenu } from '@/components/auth/UserMenu';
import { WorkspaceSwitcher } from '@/components/navigation/WorkspaceSwitcher';
import { BrandLockup } from '@/components/shell/BrandLockup';
import {
  Sidebar,
  SidebarContent,
  SidebarFooter,
  SidebarGroup,
  SidebarGroupContent,
  SidebarGroupLabel,
  SidebarHeader,
  SidebarMenu,
  SidebarMenuButton,
  SidebarMenuItem,
  SidebarRail,
  useSidebar,
} from '@/components/ui/sidebar';
import { WORKSPACES, useAccessSubject, type WorkspaceId } from '@/lib/access';
import useAuthStore from '@/service/auth/auth-store';
import { WORKSPACE_MENUS, filterMenu, findActiveItemKey, menuItemKey, MenuItemType, type Item } from '@/workspaces';

function flatten(items: Item[]): Item[] {
  return items.flatMap((item) => (item.type === MenuItemType.GROUP ? flatten(item.children ?? []) : [item]));
}

/**
 * Figma Sidebar (17:2462): Expanded 256 / Collapsed 64 (Ctrl+B). Header = Brand/Logo + workspace switcher
 * (accent tile in the `ws-*` colour), role-filtered menu (`src/workspaces/<ws>/menu.ts`), user footer.
 * Sidebar/Item (17:1260): 36 px, icon 18, Active = sidebar-accent bg + sidebar-primary icon + aria-current.
 */
export function AppSidebar({ workspace, ...props }: React.ComponentProps<typeof Sidebar> & { workspace: WorkspaceId }) {
  const { t } = useTranslation();
  const location = useRouterState({ select: (state) => state.location });
  const subject = useAccessSubject();
  const companyName = useAuthStore((state) => state.userData?.companyName);
  const { state } = useSidebar();
  const collapsed = state === 'collapsed';
  const menu = React.useMemo(() => flatten(filterMenu(WORKSPACE_MENUS[workspace], subject)), [workspace, subject]);
  const activeKey = findActiveItemKey(menu, location.pathname, location.search as Record<string, unknown>);

  return (
    <Sidebar collapsible='icon' data-workspace={workspace} {...props}>
      <SidebarHeader className='gap-3 px-3 py-4 group-data-[collapsible=icon]:items-center group-data-[collapsible=icon]:px-3'>
        <Link to='/' aria-label={t('shell.sidebar.home')} className='rounded-md outline-none focus-visible:ring-2 focus-visible:ring-sidebar-ring'>
          <BrandLockup compact={collapsed} />
        </Link>
        <WorkspaceSwitcher workspace={workspace} companyName={companyName} />
      </SidebarHeader>

      <SidebarContent>
        <SidebarGroup className='px-3 py-2'>
          <SidebarGroupLabel className='type-caption-strong h-6 px-2.5 text-muted-foreground'>{t('shell.sidebar.navigation')}</SidebarGroupLabel>
          <SidebarGroupContent>
            <SidebarMenu aria-label={t(`${WORKSPACES[workspace].i18nKey}.title`)} className='gap-0.5'>
              {menu.map((item) => {
                const key = menuItemKey(item);
                const active = activeKey === key;
                const label = t(item.title);
                return (
                  <SidebarMenuItem key={key}>
                    <SidebarMenuButton
                      asChild
                      isActive={active}
                      tooltip={label}
                      className='h-9 gap-2.5 rounded-md px-2.5 text-sm font-normal text-sidebar-foreground data-[active=true]:font-medium data-[active=true]:[&>svg]:text-sidebar-primary [&>svg]:size-4.5! group-data-[collapsible=icon]:size-10! group-data-[collapsible=icon]:justify-center'
                    >
                      <Link to={item.url} search={item.search} aria-current={active ? 'page' : undefined}>
                        {item.icon}
                        <span>{label}</span>
                      </Link>
                    </SidebarMenuButton>
                  </SidebarMenuItem>
                );
              })}
            </SidebarMenu>
          </SidebarGroupContent>
        </SidebarGroup>
      </SidebarContent>

      <SidebarFooter className='border-t border-sidebar-border p-3'>
        <UserMenu variant='sidebar' />
      </SidebarFooter>
      <SidebarRail />
    </Sidebar>
  );
}

export default AppSidebar;
