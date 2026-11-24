import { describe, expect, it } from 'vitest';

import { toAccessSubject } from '@/lib/access';

import { WORKSPACE_MENUS, filterMenu, findActiveItemKey } from '.';

describe('workspace menus', () => {
  it('longest match wins for the active item', () => {
    const items = [...WORKSPACE_MENUS.logistics];
    expect(findActiveItemKey(items, '/logistics/routes/planner')).toBe('/logistics/routes/planner');
    expect(findActiveItemKey(items, '/logistics/routes/rot-01')).toBe('/logistics/routes');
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
    expect(urls(planner)).toContain('/logistics/settings');
    expect(urls(dispatcher)).not.toContain('/logistics/settings'); // SCR-418 is PLN only
  });
});
