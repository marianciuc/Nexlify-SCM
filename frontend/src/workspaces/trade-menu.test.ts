import { describe, expect, it } from 'vitest';

import { toAccessSubject } from '@/lib/access';

import { TRADE_ROUTES, tradeMenuGroup } from './trade-menu';

import { MenuItemType, WORKSPACE_MENUS, filterMenu, type Item } from '.';

const groupOf = (items: Item[]) => items.find(i => i.type === MenuItemType.GROUP);

describe('trade menu group', () => {
  it('groupExistsInWarehouseAndSupplierMenusWithSameSixRoutes', () => {
    const warehouse = groupOf(WORKSPACE_MENUS.warehouse);
    const supplier = groupOf(WORKSPACE_MENUS.supplier);
    expect(warehouse?.title).toBe('warehouse.nav.trade');
    expect(supplier?.title).toBe('supplier.nav.trade');
    const urls = (g?: Item) => g?.children?.map(c => c.url);
    expect(urls(warehouse)).toEqual(Object.values(TRADE_ROUTES));
    expect(urls(supplier)).toEqual(urls(warehouse));
    expect(urls(warehouse)).toHaveLength(6);
    expect(warehouse?.children?.map(c => c.title)).toEqual([
      'warehouse.nav.tradeCounterparties',
      'warehouse.nav.tradeSalesOrders',
      'warehouse.nav.tradePurchaseOrders',
      'warehouse.nav.tradePriceLists',
      'warehouse.nav.tradeReports',
      'warehouse.nav.tradeInvoices',
    ]);
  });

  it('noMarketModuleRequired', () => {
    const group = tradeMenuGroup('warehouse');
    expect([group, ...(group.children ?? [])].map(i => i.module)).toEqual(Array(7).fill(undefined));
    // A company without the MARKET module still gets the group.
    const owner = toAccessSubject({ roles: ['COMPANY_ADMIN', 'WAREHOUSE_SUPERVISOR'], companyCapabilities: [] });
    const filtered = filterMenu(WORKSPACE_MENUS.warehouse, owner, { marketEnabled: false });
    expect(groupOf(filtered)?.children).toHaveLength(6);
  });
});
