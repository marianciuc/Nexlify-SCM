import { describe, expect, it } from 'vitest';

import { toAccessSubject } from '@/lib/access';

import { WORKSPACE_MENUS, filterMenu, findActiveItemKey, menuItemKey } from '.';

describe('workspace menus', () => {
  it('longest match wins for the active item', () => {
    const items = [...WORKSPACE_MENUS.logistics];
    expect(findActiveItemKey(items, '/logistics/planner/runs/1188')).toBe('/logistics/planner');
    expect(findActiveItemKey(items, '/logistics/routes/TR-0412')).toBe('/logistics/routes');
  });

  it('query-qualified items only match with their query', () => {
    const items = [...WORKSPACE_MENUS.supplier, ...WORKSPACE_MENUS.warehouse];
    expect(findActiveItemKey(items, '/supplier/orders', { view: 'fulfillment' })).toBe('/supplier/orders?view=fulfillment');
    expect(findActiveItemKey(items, '/supplier/orders', {})).toBe('/supplier/orders');
  });

  it('filters items by role via the screen registry', () => {
    const planner = toAccessSubject({ roles: ['LOGISTICS_PLANNER'], companyCapabilities: ['PLATFORM', 'CARRY'] });
    const dispatcher = toAccessSubject({ roles: ['LOGISTICS_OPERATOR'], companyCapabilities: ['PLATFORM', 'CARRY'] });
    const urls = (s: typeof planner) => filterMenu(WORKSPACE_MENUS.logistics, s).map((i) => i.url);
    expect(urls(planner)).toContain('/logistics/planner');
    expect(urls(dispatcher)).not.toContain('/logistics/planner'); // SCR-402 is PLN only
  });

  it('hides MARKET-only items (Wydania WZ) for a company without the MARKET module', () => {
    const supervisor = toAccessSubject({ roles: ['COMPANY_ADMIN', 'WAREHOUSE_SUPERVISOR'], companyCapabilities: [] });
    const keys = (marketEnabled?: boolean) =>
      filterMenu(WORKSPACE_MENUS.warehouse, supervisor, { marketEnabled }).map((i) => menuItemKey(i));
    expect(keys(false)).not.toContain('/supplier/orders?view=fulfillment');
    expect(keys(false)).toContain('/supplier/inventory/documents');
    expect(keys(true)).toContain('/supplier/orders?view=fulfillment');
    expect(keys(undefined)).toContain('/supplier/orders?view=fulfillment'); // unknown / loading: unchanged
  });

  it('an exact item (platform Pulpit at /admin) does not match sub-paths', () => {
    const items = [...WORKSPACE_MENUS.platform];
    expect(findActiveItemKey(items, '/admin')).toBe('/admin');
    expect(findActiveItemKey(items, '/admin/audit')).toBeNull();
    expect(findActiveItemKey(items, '/admin/catalog/duplicates/p1')).toBe('/admin/catalog/moderation');
  });
});
