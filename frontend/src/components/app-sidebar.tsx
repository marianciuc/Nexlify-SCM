import { Link, useRouterState } from '@tanstack/react-router';
import { ChevronRight } from 'lucide-react';
import * as React from 'react';

import { NexlifyIcon } from '@/components/brand/NexlifyLogo';
import { WorkspaceViewSwitcher } from '@/components/navigation/WorkspaceViewSwitcher';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible';
import {
  Sidebar,
  SidebarContent,
  SidebarGroup,
  SidebarGroupContent,
  SidebarGroupLabel,
  SidebarHeader,
  SidebarMenu,
  SidebarMenuButton,
  SidebarMenuItem,
  SidebarRail,
} from '@/components/ui/sidebar';
import { useLocale } from '@/hooks/useLocale';
import { WORKSPACES, useAccessSubject, type WorkspaceId } from '@/lib/access';
import { WORKSPACE_MENUS, filterMenu, findActiveItemKey, menuItemKey, MenuItemType } from '@/workspaces';

export function AppSidebar({
  workspace,
  ...props
}: React.ComponentProps<typeof Sidebar> & { workspace: WorkspaceId }) {
  const { t } = useLocale();
  const location = useRouterState({ select: (state) => state.location });
  const currentPath = location.pathname;
  const subject = useAccessSubject();
  const definition = WORKSPACES[workspace];
  const menu = React.useMemo(() => filterMenu(WORKSPACE_MENUS[workspace], subject), [workspace, subject]);
  const activeKey = findActiveItemKey(menu, currentPath, location.search as Record<string, unknown>);

  const renderLabel = (raw: string) => t(raw as Parameters<typeof t>[0]);

  return (
    <Sidebar {...props} className="border-r border-sidebar-border">
      {/* Sidebar Branding Header */}
      <SidebarHeader className="border-b border-sidebar-border p-3.5 space-y-3">
        <Link to="/" className="flex items-center gap-2.5">
          <NexlifyIcon size={32} />
          <div className="flex flex-col">
            <span className="font-bold text-sm tracking-tight text-sidebar-foreground">
              Nexlify-SCM
            </span>
            <span
              className="text-[10px] text-muted-foreground font-medium truncate max-w-[150px] border-l-[3px] pl-1.5"
              style={{ borderColor: `var(--${definition.marker})` }}
              data-workspace={workspace}
            >
              {renderLabel(`${definition.i18nKey}.subtitle`)}
            </span>
          </div>
        </Link>

        {/* Interactive Workspace View Switcher */}
        <WorkspaceViewSwitcher variant="sidebar" />
      </SidebarHeader>

      <SidebarContent className="gap-0 py-2">
        <SidebarGroup className="pb-2">
          <SidebarGroupLabel className="text-[11px] font-bold text-muted-foreground uppercase tracking-wider px-3 py-1.5">
            {t('nav.sections')}
          </SidebarGroupLabel>
          <SidebarGroupContent>
            <SidebarMenu>
              {menu.map((item) => {
                if (item.type === MenuItemType.ITEM) {
                  const isActive = activeKey === menuItemKey(item);
                  return (
                    <SidebarMenuItem key={menuItemKey(item)}>
                      <SidebarMenuButton
                        asChild
                        isActive={isActive}
                        className={`transition-colors ${
                          isActive
                            ? 'bg-primary text-primary-foreground font-semibold shadow-xs hover:bg-primary hover:text-primary-foreground'
                            : 'text-sidebar-foreground/80 hover:bg-sidebar-accent hover:text-sidebar-accent-foreground'
                        }`}
                      >
                        <Link
                          to={item.url}
                          search={item.search}
                          aria-current={isActive ? 'page' : undefined}
                          className="flex items-center gap-2.5 px-3 py-2"
                        >
                          {item.icon}
                          <span>{renderLabel(item.title)}</span>
                        </Link>
                      </SidebarMenuButton>
                    </SidebarMenuItem>
                  );
                }

                if (item.type === MenuItemType.GROUP) {
                  return (
                    <Collapsible
                      key={item.title}
                      title={renderLabel(item.title)}
                      defaultOpen={item.children?.some((child) => activeKey === menuItemKey(child)) ?? false}
                      className="group/collapsible"
                    >
                      <SidebarGroup className="p-0">
                        <SidebarGroupLabel
                          asChild
                          className="group/label text-sidebar-foreground hover:bg-sidebar-accent hover:text-sidebar-accent-foreground text-xs py-1.5 px-3"
                        >
                          <CollapsibleTrigger>
                            <div className="flex items-center gap-2">
                              {item.icon} {renderLabel(item.title)}
                            </div>
                            <ChevronRight className="ml-auto transition-transform group-data-[state=open]/collapsible:rotate-90" />
                          </CollapsibleTrigger>
                        </SidebarGroupLabel>
                        <CollapsibleContent>
                          <SidebarGroupContent>
                            <SidebarMenu className="pl-3">
                              {item.children?.map((_child) => {
                                const isChildActive = activeKey === menuItemKey(_child);
                                return (
                                  <SidebarMenuItem key={menuItemKey(_child)}>
                                    <SidebarMenuButton
                                      asChild
                                      isActive={isChildActive}
                                      className="text-xs py-1.5 text-sidebar-foreground/80 hover:bg-sidebar-accent hover:text-sidebar-accent-foreground"
                                    >
                                      <Link to={_child.url} search={_child.search} aria-current={isChildActive ? 'page' : undefined}>
                                        {_child.icon}
                                        <span>{renderLabel(_child.title)}</span>
                                      </Link>
                                    </SidebarMenuButton>
                                  </SidebarMenuItem>
                                );
                              })}
                            </SidebarMenu>
                          </SidebarGroupContent>
                        </CollapsibleContent>
                      </SidebarGroup>
                    </Collapsible>
                  );
                }
                return null;
              })}
            </SidebarMenu>
          </SidebarGroupContent>
        </SidebarGroup>
      </SidebarContent>

      <SidebarRail />
    </Sidebar>
  );
}

export default AppSidebar;