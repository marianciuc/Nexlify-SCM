import { can, readSearchParam, type AccessSubject } from '@/lib/access';

import { MenuItemType, type Item } from './types';

function itemPermitted(subject: AccessSubject, item: Item): boolean {
  if (item.permission) return can(subject, item.permission);
  const query = item.search ? `?${new URLSearchParams(item.search).toString()}` : '';
  return can(subject, `route:${item.url}${query}`);
}

export interface MenuContext {
  /** MARKET module of the company; `false` hides items with `module: 'MARKET'` (unknown / loading = shown). */
  marketEnabled?: boolean;
  /** TRANSPORT module of the company; `false` hides items with `module: 'TRANSPORT'` (unknown / loading = shown). */
  transportEnabled?: boolean;
  /** COURIERS module of the company; `false` hides items with `module: 'COURIERS'` (unknown / loading = shown). */
  couriersEnabled?: boolean;
}

/** Drop items the subject may not open (or whose plan module is off); drop groups left empty. */
export function filterMenu(items: Item[], subject: AccessSubject, context: MenuContext = {}): Item[] {
  return items.flatMap((item) => {
    if (item.type === MenuItemType.GROUP) {
      const children = filterMenu(item.children ?? [], subject, context);
      return children.length > 0 ? [{ ...item, children }] : [];
    }
    if (item.module === 'MARKET' && context.marketEnabled === false) return [];
    if (item.module === 'TRANSPORT' && context.transportEnabled === false) return [];
    if (item.module === 'COURIERS' && context.couriersEnabled === false) return [];
    return itemPermitted(subject, item) ? [item] : [];
  });
}

function matchScore(item: Item, pathname: string, search: Record<string, unknown> | string | undefined): number {
  const url = item.url.length > 1 ? item.url.replace(/\/$/, '') : item.url;
  const pathMatches = pathname === url || (!item.exact && url !== '/' && pathname.startsWith(`${url}/`));
  if (!pathMatches) {
    const alias = (item.activeFor ?? []).find((prefix) => pathname === prefix || pathname.startsWith(`${prefix}/`));
    return alias ? alias.length * 10 : -1;
  }
  const required = Object.entries(item.search ?? {});
  if (required.some(([key, value]) => readSearchParam(search, key) !== value)) return -1;
  // Longest path wins; a satisfied query qualifier beats the bare path of the same length.
  return url.length * 10 + required.length;
}

/**
 * Key (`url?query`) of the single active item: longest matching url wins, so `/supplier/orders`
 * is not highlighted together with `/supplier/orders/123/fulfillment`'s own entry.
 */
export function findActiveItemKey(
  items: Item[],
  pathname: string,
  search?: Record<string, unknown> | string,
): string | null {
  let best: { key: string; score: number } | null = null;
  const visit = (list: Item[]) => {
    for (const item of list) {
      if (item.type === MenuItemType.GROUP) {
        visit(item.children ?? []);
        continue;
      }
      const score = matchScore(item, pathname, search);
      if (score >= 0 && (!best || score > best.score)) best = { key: menuItemKey(item), score };
    }
  };
  visit(items);
  return (best as { key: string } | null)?.key ?? null;
}

export function menuItemKey(item: Item): string {
  return item.search ? `${item.url}?${new URLSearchParams(item.search).toString()}` : item.url;
}
