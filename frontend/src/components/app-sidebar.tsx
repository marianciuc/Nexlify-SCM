import { useGSAP } from '@gsap/react';
import { Link, useRouterState } from '@tanstack/react-router';
import gsap from 'gsap';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCouriersEnabled, useMarketEnabled, useTransportEnabled } from '@/api/company';
import { useNewMixupCount } from '@/api/warehouse/mixups';
import { WorkspaceSwitcher } from '@/components/navigation/WorkspaceSwitcher';
import { BrandLockup } from '@/components/shell/BrandLockup';
import {
  Sidebar,
  SidebarContent,
  SidebarFooter,
  SidebarGroup,
  SidebarGroupContent,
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

gsap.registerPlugin(useGSAP);

function flatten(items: Item[]): Item[] {
  return items.flatMap((item) => (item.type === MenuItemType.GROUP ? flatten(item.children ?? []) : [item]));
}

function prefersReducedMotion(): boolean {
  return typeof window !== 'undefined' && typeof window.matchMedia === 'function' && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
}

/**
 * Selection marker: one signal-yellow bar flush with the rail's left edge. It travels between items
 * (200 ms expo-out + one damped settle of its height); reduced motion = instant.
 */
function useSelectionMarker(listRef: React.RefObject<HTMLElement | null>, markerRef: React.RefObject<HTMLSpanElement | null>, deps: unknown[]) {
  const placed = React.useRef(false);
  useGSAP(
    () => {
      const list = listRef.current;
      const marker = markerRef.current;
      if (!list || !marker) return;
      const active = list.querySelector<HTMLElement>('[data-sidebar=menu-button][data-active=true]');
      if (!active) {
        gsap.set(marker, { autoAlpha: 0 });
        placed.current = false;
        return;
      }
      const item = active.closest<HTMLElement>('[data-sidebar=menu-item]') ?? active;
      const y = item.offsetTop;
      const height = item.offsetHeight;
      if (!placed.current || prefersReducedMotion()) {
        gsap.set(marker, { y, height, autoAlpha: 1, scaleY: 1 });
        placed.current = true;
        return;
      }
      gsap
        .timeline({ defaults: { overwrite: 'auto' } })
        .to(marker, { y, height, autoAlpha: 1, duration: 0.2, ease: 'expo.out' }, 0)
        .fromTo(marker, { scaleY: 1.18 }, { scaleY: 1, duration: 0.26, ease: 'power3.out' }, 0);
    },
    { dependencies: deps, scope: listRef }
  );
  // Rows animate their own height when the rail collapses / expands: re-seat the marker once they settle.
  React.useEffect(() => {
    const list = listRef.current;
    const marker = markerRef.current;
    if (!list || !marker) return;
    const reseat = (event: TransitionEvent) => {
      if (event.propertyName !== 'height' && event.propertyName !== 'width') return;
      const active = list.querySelector<HTMLElement>('[data-sidebar=menu-button][data-active=true]');
      const item = active?.closest<HTMLElement>('[data-sidebar=menu-item]');
      if (item) gsap.set(marker, { y: item.offsetTop, height: item.offsetHeight });
    };
    list.addEventListener('transitionend', reseat);
    return () => list.removeEventListener('transitionend', reseat);
  }, [listRef, markerRef]);
}

const groupLabelId = (item: Item) => `rail-group-${item.title.replace(/[^a-z0-9]+/gi, '-')}`;

/** Header of a menu group ("Sprzedaż i zakupy"): a small caps label; collapsed rail shows a hairline instead. */
function GroupLabel({ id, label }: { id: string; label: string }) {
  return (
    <div
      id={id}
      data-slot='rail-group-label'
      className='px-5 pt-4 pb-1 text-[0.6875rem] leading-4 font-semibold tracking-wide text-sidebar-foreground/60 uppercase group-data-[collapsible=icon]:mx-3 group-data-[collapsible=icon]:mt-2 group-data-[collapsible=icon]:h-px group-data-[collapsible=icon]:overflow-hidden group-data-[collapsible=icon]:bg-sidebar-border group-data-[collapsible=icon]:p-0 group-data-[collapsible=icon]:text-transparent'
    >
      {label}
    </div>
  );
}

/** Number of mix-up hints waiting for a decision (WS-1); nothing while there is none or it is unknown. */
function NewMixupsBadge() {
  const { t } = useTranslation();
  const count = useNewMixupCount();
  if (!count) return null;
  return (
    <span
      data-testid='mixups-badge'
      aria-label={t('warehouse.mixups.badge', { count })}
      className='ml-auto rounded-full bg-sidebar-primary px-1.5 text-[0.6875rem] leading-5 font-semibold text-sidebar-primary-foreground tabular-nums group-data-[collapsible=icon]:hidden'
    >
      {count > 99 ? '99+' : count}
    </span>
  );
}

/**
 * Rail (RAL 5010, 256 / collapsed 64, Ctrl+B). Header = brand lockup + workspace fan deck (signature),
 * role-filtered menu (`src/workspaces/<ws>/menu.ts`), RAL label in the footer.
 * Item: 36 px square row flush with the rail edge; Active = full-height signal-yellow marker +
 * `sidebar-accent` fill + white semibold label + aria-current.
 */
export function AppSidebar({ workspace, ...props }: React.ComponentProps<typeof Sidebar> & { workspace: WorkspaceId }) {
  const { t } = useTranslation();
  const location = useRouterState({ select: (state) => state.location });
  const subject = useAccessSubject();
  const companyName = useAuthStore((state) => state.userData?.companyName);
  const { state } = useSidebar();
  const collapsed = state === 'collapsed';
  const marketEnabled = useMarketEnabled();
  const transportEnabled = useTransportEnabled();
  const couriersEnabled = useCouriersEnabled();
  const tree = React.useMemo(
    () => filterMenu(WORKSPACE_MENUS[workspace], subject, { marketEnabled, transportEnabled, couriersEnabled }),
    [workspace, subject, marketEnabled, transportEnabled, couriersEnabled]
  );
  const menu = React.useMemo(() => flatten(tree), [tree]);
  const activeKey = findActiveItemKey(menu, location.pathname, location.search as Record<string, unknown>);
  const listRef = React.useRef<HTMLDivElement>(null);
  const markerRef = React.useRef<HTMLSpanElement>(null);
  useSelectionMarker(listRef, markerRef, [activeKey, collapsed, menu.length]);

  const renderItem = (item: Item) => {
    const key = menuItemKey(item);
    const active = activeKey === key;
    const label = t(item.title);
    return (
      <SidebarMenuItem key={key}>
        <SidebarMenuButton
          asChild
          isActive={active}
          tooltip={label}
          className={
            'h-9 gap-3 rounded-none px-5 text-sm font-medium text-sidebar-foreground ' +
            'hover:bg-sidebar-accent/60 hover:text-sidebar-accent-foreground ' +
            'focus-visible:ring-inset ' +
            'data-[active=true]:bg-sidebar-accent data-[active=true]:font-semibold data-[active=true]:text-sidebar-accent-foreground ' +
            '[&>svg]:size-4.5! [&>svg]:text-sidebar-foreground/70 data-[active=true]:[&>svg]:text-sidebar-accent-foreground ' +
            'group-data-[collapsible=icon]:size-10! group-data-[collapsible=icon]:justify-center group-data-[collapsible=icon]:rounded-sm'
          }
        >
          <Link to={item.url} search={item.search} aria-current={active ? 'page' : undefined}>
            {item.icon}
            <span>{label}</span>
            {item.badge === 'newMixups' ? <NewMixupsBadge /> : null}
          </Link>
        </SidebarMenuButton>
      </SidebarMenuItem>
    );
  };

  return (
    <Sidebar collapsible='icon' data-workspace={workspace} {...props}>
      <SidebarHeader className='gap-5 px-4 pt-5 pb-2 group-data-[collapsible=icon]:items-center group-data-[collapsible=icon]:px-3'>
        <Link
          to='/'
          aria-label={t('shell.sidebar.home')}
          className='flex h-7 items-center rounded-sm outline-none focus-visible:ring-2 focus-visible:ring-sidebar-ring focus-visible:ring-offset-2 focus-visible:ring-offset-sidebar'
        >
          <BrandLockup compact={collapsed} tone='rail' />
        </Link>
        <WorkspaceSwitcher workspace={workspace} companyName={companyName} />
      </SidebarHeader>

      <SidebarContent>
        <SidebarGroup className='px-0 pt-3 pb-2'>
          <SidebarGroupContent ref={listRef} className='relative'>
            <span
              ref={markerRef}
              aria-hidden
              data-slot='rail-marker'
              className='pointer-events-none invisible absolute top-0 left-0 z-10 w-[3px] origin-center bg-sidebar-primary'
            />
            <SidebarMenu aria-label={t(`${WORKSPACES[workspace].i18nKey}.title`)} className='gap-0 group-data-[collapsible=icon]:items-center'>
              {tree.map((entry) =>
                entry.type === MenuItemType.GROUP ? (
                  <li key={entry.title} role='none' data-slot='rail-group' className='group-data-[collapsible=icon]:w-full'>
                    <GroupLabel id={groupLabelId(entry)} label={t(entry.title)} />
                    <ul
                      role='group'
                      aria-labelledby={groupLabelId(entry)}
                      className='flex min-w-0 flex-col gap-0 group-data-[collapsible=icon]:items-center'
                    >
                      {(entry.children ?? []).map(renderItem)}
                    </ul>
                  </li>
                ) : (
                  renderItem(entry)
                )
              )}
            </SidebarMenu>
          </SidebarGroupContent>
        </SidebarGroup>
      </SidebarContent>

      <SidebarFooter className='border-t border-sidebar-border px-5 py-3 group-data-[collapsible=icon]:items-center group-data-[collapsible=icon]:px-3'>
        <span aria-hidden className='flex items-center gap-2 font-mono text-[0.625rem] leading-4 text-sidebar-foreground/70'>
          <span className='size-3 shrink-0 rounded-[1px] border border-sidebar-accent-foreground bg-sidebar' />
          <span className='truncate group-data-[collapsible=icon]:hidden'>RAL 5010 · Enzianblau</span>
        </span>
      </SidebarFooter>
      <SidebarRail />
    </Sidebar>
  );
}

export default AppSidebar;
