import { describe, expect, it } from 'vitest';

import { canAccessWorkspace, toAccessSubject } from '@/lib/access';

import { FINANCE_BASE, FINANCE_ROUTES, financeMenuGroup } from './finance-menu';
import { TRADE_ROUTES } from './trade-menu';

import { MenuItemType, WORKSPACE_MENUS, filterMenu, type Item } from '.';

const subject = (roles: string[], companyCapabilities: string[] = []) => toAccessSubject({ id: 'u1', companyId: 'c1', roles, companyCapabilities });
const groups = (items: Item[]) => items.filter(i => i.type === MenuItemType.GROUP);
const financeOf = (items: Item[]) => items.find(i => i.url === FINANCE_BASE);

describe('finance menu group', () => {
  it('groupFollowsTradeInWarehouseAndSupplierWithFourRoutes', () => {
    expect(FINANCE_BASE).toBe('/supplier/inventory/finance');
    expect(FINANCE_ROUTES).toEqual({
      cash: '/supplier/inventory/finance/cash',
      payments: '/supplier/inventory/finance/payments',
      settlements: '/supplier/inventory/finance/settlements',
      purchaseInvoices: '/supplier/inventory/finance/purchase-invoices',
    });
    for (const workspace of ['warehouse', 'supplier'] as const) {
      const [trade, finance] = groups(WORKSPACE_MENUS[workspace]);
      expect(trade?.children?.map(c => c.url)).toEqual(Object.values(TRADE_ROUTES));
      expect(finance?.title).toBe(`${workspace}.nav.finance`);
      expect(finance?.children?.map(c => c.url)).toEqual(Object.values(FINANCE_ROUTES));
      expect(finance?.children?.map(c => c.title)).toEqual([
        `${workspace}.nav.financeCash`,
        `${workspace}.nav.financePayments`,
        `${workspace}.nav.financeSettlements`,
        `${workspace}.nav.financePurchaseInvoices`,
      ]);
      // the finance group is the last item, directly after the trade group
      expect(WORKSPACE_MENUS[workspace].indexOf(finance!)).toBe(WORKSPACE_MENUS[workspace].indexOf(trade!) + 1);
    }
  });

  it('operatorAndPurchaserSeeNoFinanceGroup', () => {
    const operator = subject(['WAREHOUSE_OPERATOR']);
    expect(financeOf(filterMenu(WORKSPACE_MENUS.warehouse, operator))).toBeUndefined();
    expect(financeOf(filterMenu(WORKSPACE_MENUS.supplier, operator))).toBeUndefined();
    const purchaser = subject(['PURCHASER'], ['BUY']);
    // the buyer sidebar has no finance entry, and the purchaser has neither of the workspaces that carry the group
    expect(JSON.stringify(filterMenu(WORKSPACE_MENUS.buyer, purchaser))).not.toContain(FINANCE_BASE);
    expect(canAccessWorkspace(purchaser, 'warehouse')).toBe(false);
    expect(canAccessWorkspace(purchaser, 'supplier')).toBe(false);
  });

  it('salesManagerSeesAllFour', () => {
    const seller = subject(['SALES_MANAGER'], ['SELL']);
    const finance = financeOf(filterMenu(WORKSPACE_MENUS.supplier, seller));
    expect(finance?.children?.map(c => c.url)).toEqual(Object.values(FINANCE_ROUTES));
    const owner = subject(['COMPANY_ADMIN', 'WAREHOUSE_SUPERVISOR']);
    expect(financeOf(filterMenu(WORKSPACE_MENUS.warehouse, owner))?.children).toHaveLength(4);
  });

  it('noMarketModuleRequired', () => {
    const group = financeMenuGroup('warehouse');
    expect([group, ...(group.children ?? [])].map(i => i.module)).toEqual(Array(5).fill(undefined));
    const owner = subject(['COMPANY_ADMIN', 'WAREHOUSE_SUPERVISOR']);
    expect(financeOf(filterMenu(WORKSPACE_MENUS.warehouse, owner, { marketEnabled: false }))?.children).toHaveLength(4);
  });
});
