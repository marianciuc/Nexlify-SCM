import { Link, useMatches, useRouterState } from '@tanstack/react-router';
import { Slash } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { WORKSPACE_ACCENT } from '@/components/shell/workspace-accent';
import {
  Breadcrumb,
  BreadcrumbItem,
  BreadcrumbLink,
  BreadcrumbList,
  BreadcrumbPage,
  BreadcrumbSeparator,
} from '@/components/ui/breadcrumb';
import { WORKSPACES, getWorkspaceLanding, useAccessSubject, type WorkspaceId } from '@/lib/access';
import { cn } from '@/lib/utils';
import {
  WORKSPACE_MENUS,
  filterMenu,
  findActiveItemKey,
  menuItemKey,
  MenuItemType,
  type Item,
} from '@/workspaces';

import { normalizeCrumbPath, useCrumbLabelStore } from './crumb-label';

export interface Crumb {
  label: string;
  href?: string;
}

const KEY_LIKE = /^[a-z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+$/;

function flatten(items: Item[]): Item[] {
  return items.flatMap(item =>
    item.type === MenuItemType.GROUP ? flatten(item.children ?? []) : [item]
  );
}

/**
 * Builds "przestrzeń › sekcja › rekord" (Figma Breadcrumb 17:2488). The first crumb is the workspace that
 * owns the shell — so `/supplier/inventory/*` reads "Magazyn", not "Sprzedaż". The section comes from the
 * active menu item; deeper levels from `staticData.crumb` translation keys, and a record crumb (the last
 * route param, e.g. ZAM/2026/11/0142) on detail routes.
 */
export function useShellCrumbs(workspace: WorkspaceId): Crumb[] {
  const { t, i18n } = useTranslation();
  const subject = useAccessSubject();
  const location = useRouterState({ select: s => s.location });
  const matches = useMatches();
  const labels = useCrumbLabelStore(s => s.labels);

  return React.useMemo(() => {
    const def = WORKSPACES[workspace];
    const crumbs: Crumb[] = [
      {
        label: t(`${def.i18nKey}.title`),
        href: getWorkspaceLanding(subject, workspace) ?? undefined,
      },
    ];

    const menu = flatten(filterMenu(WORKSPACE_MENUS[workspace], subject));
    const activeKey = findActiveItemKey(
      menu,
      location.pathname,
      location.search as Record<string, unknown>
    );
    const active = menu.find(item => menuItemKey(item) === activeKey);
    if (active) crumbs.push({ label: t(active.title), href: active.url });

    const prefix = active?.url ?? def.prefix;
    // Sub-screens reached through `activeFor` (e.g. /admin/catalog/duplicates under "Katalog master") keep their crumb.
    const prefixes = [prefix, ...(active?.activeFor ?? [])];
    for (const match of matches) {
      const label = match.staticData?.crumb?.label;
      if (!label || !KEY_LIKE.test(label) || !i18n.exists(label)) continue;
      // Only routes below the section (the section itself is already the menu item).
      if (
        active &&
        (match.pathname.replace(/\/$/, '') === active.url ||
          !prefixes.some(p => match.pathname.startsWith(p)))
      )
        continue;
      if (!active && match.pathname.replace(/\/$/, '') === def.prefix) continue;
      crumbs.push({ label: t(label), href: match.pathname });
    }

    const deepest = matches[matches.length - 1];
    const params = deepest ? Object.values(deepest.params as Record<string, string>) : [];
    const record = params[params.length - 1];
    if (record && (!active || location.pathname.replace(/\/$/, '') !== active.url)) {
      const decoded = decodeURIComponent(record);
      if (crumbs.length && crumbs[crumbs.length - 1]!.href === deepest!.pathname) crumbs.pop();
      crumbs.push({
        label: labels[normalizeCrumbPath(deepest!.pathname)] ?? decoded,
        href: deepest!.pathname,
      });
    }

    const deduped = crumbs.filter((crumb, i) => i === 0 || crumb.label !== crumbs[i - 1]!.label);
    return deduped.map((crumb, i) => (i === deduped.length - 1 ? { label: crumb.label } : crumb));
  }, [i18n, labels, location.pathname, location.search, matches, subject, t, workspace]);
}

/**
 * Topbar breadcrumbs led by the workspace swatch; the last item is the current page (no link).
 * Below `sm` only the current crumb shows (ellipsised, led by the workspace swatch) — ancestors and their
 * separators are hidden so the crumbs never overlap the topbar icons on a 390 px phone.
 */
export function ShellBreadcrumbs({ workspace }: { workspace: WorkspaceId }) {
  const { t } = useTranslation();
  const crumbs = useShellCrumbs(workspace);
  const last = crumbs.length - 1;
  const swatch = cn('size-2.5 shrink-0 rounded-[1px]', WORKSPACE_ACCENT[workspace].bg);
  return (
    <Breadcrumb aria-label={t('shell.topbar.breadcrumbs')} className='min-w-0 overflow-hidden'>
      <BreadcrumbList className='type-body min-w-0 flex-nowrap gap-2 text-muted-foreground sm:gap-2'>
        {crumbs.map((crumb, i) => (
          <React.Fragment key={`${crumb.label}-${i}`}>
            {i > 0 && (
              <BreadcrumbSeparator
                className={cn(
                  'shrink-0 text-muted-foreground/60',
                  i < last ? 'max-md:hidden' : 'max-sm:hidden'
                )}
              >
                <Slash aria-hidden />
              </BreadcrumbSeparator>
            )}
            <BreadcrumbItem
              className={cn(
                'min-w-0 gap-2',
                i < last && 'shrink-0',
                i > 0 && i < last && 'max-md:hidden',
                i === 0 && i < last && 'max-sm:hidden'
              )}
            >
              {i === 0 ? (
                <span aria-hidden data-workspace-marker={workspace} className={swatch} />
              ) : null}
              {/* Phone: the ancestors are hidden, so the current crumb carries the workspace swatch itself. */}
              {i > 0 && i === last ? (
                <span aria-hidden className={cn(swatch, 'sm:hidden')} />
              ) : null}
              {crumb.href ? (
                <BreadcrumbLink asChild>
                  <Link to={crumb.href} className='truncate'>
                    {crumb.label}
                  </Link>
                </BreadcrumbLink>
              ) : (
                <BreadcrumbPage className='min-w-0 truncate font-semibold text-foreground'>
                  {crumb.label}
                </BreadcrumbPage>
              )}
            </BreadcrumbItem>
          </React.Fragment>
        ))}
      </BreadcrumbList>
    </Breadcrumb>
  );
}
