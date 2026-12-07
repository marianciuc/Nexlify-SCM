import { describe, expect, it } from 'vitest';

import { WORKSPACE_MENUS, filterMenu } from '@/workspaces';
import { TRADE_BASE, TRADE_ROUTES } from '@/workspaces/trade-menu';

import { can, canAccessWorkspace, canOpenPath, resolveWorkspace, toAccessSubject, type Permission } from '.';

const subject = (roles: string[], companyCapabilities?: string[]) =>
  toAccessSubject({ id: 'u1', companyId: 'c1', roles, companyCapabilities });

const BACKEND_KEYS: Permission[] = ['trade.read', 'counterparty.manage', 'purchase.manage', 'trade.report', 'trade.price.view'];
const tradeUrls = (items: ReturnType<typeof filterMenu>) =>
  items.flatMap(i => (i.children ?? [i])).map(i => i.url).filter(url => url.startsWith(TRADE_BASE));

describe('trade permissions (WS-2 roles of the backend)', () => {
  it('operatorHasTradeReadButNotPriceView', () => {
    const operator = subject(['WAREHOUSE_OPERATOR']);
    expect(can(operator, 'trade.read')).toBe(true);
    for (const key of ['trade.price.view', 'trade.report', 'counterparty.manage', 'sales.manage', 'purchase.manage'] as Permission[]) {
      expect(can(operator, key), key).toBe(false);
    }
    // The operator still opens the counterparty card and the order screens, but not the price lists.
    expect(canOpenPath(operator, `${TRADE_ROUTES.counterparties}/cp-1`)).toBe(true);
    expect(canOpenPath(operator, TRADE_ROUTES.priceLists)).toBe(false);
    expect(canOpenPath(operator, TRADE_ROUTES.reports)).toBe(false);
  });

  it('purchaserHasNoMenuEntryButBackendKeys', () => {
    const purchaser = subject(['PURCHASER'], ['BUY']);
    for (const key of BACKEND_KEYS) expect(can(purchaser, key), key).toBe(true);
    expect(can(purchaser, 'sales.manage')).toBe(false);
    // The buyer sidebar has no trade entry, and the purchaser has neither of the workspaces that carry the group.
    expect(JSON.stringify(filterMenu(WORKSPACE_MENUS.buyer, purchaser))).not.toContain(TRADE_BASE);
    expect(canAccessWorkspace(purchaser, 'warehouse')).toBe(false);
    expect(canAccessWorkspace(purchaser, 'supplier')).toBe(false);
  });

  it('warehouseOnlyOwnerSeesTradeMenu', () => {
    const owner = subject(['COMPANY_ADMIN', 'WAREHOUSE_SUPERVISOR'], []);
    expect(tradeUrls(filterMenu(WORKSPACE_MENUS.warehouse, owner))).toEqual(Object.values(TRADE_ROUTES));
  });

  it('the operator menu has no price lists and no reports', () => {
    const urls = tradeUrls(filterMenu(WORKSPACE_MENUS.warehouse, subject(['WAREHOUSE_OPERATOR'], [])));
    expect(urls).toEqual([TRADE_ROUTES.counterparties, TRADE_ROUTES.salesOrders, TRADE_ROUTES.purchaseOrders]);
  });

  it('only the owner, supervisor, seller and purchaser write counterparties; finance reads', () => {
    for (const role of ['COMPANY_ADMIN', 'WAREHOUSE_SUPERVISOR', 'SALES_MANAGER', 'PURCHASER']) {
      expect(can(subject([role]), 'counterparty.manage'), role).toBe(true);
    }
    expect(can(subject(['COMPANY_FINANCE']), 'counterparty.manage')).toBe(false);
    expect(can(subject(['COMPANY_FINANCE']), 'trade.price.view')).toBe(true);
  });
});

describe('trade routes are not redirected for the seller and finance roles', () => {
  it('lives in the warehouse workspace by path, but SAL and CFN open it and get the Sprzedaż sidebar', () => {
    expect(resolveWorkspace(TRADE_ROUTES.counterparties)).toBe('warehouse');
    for (const role of ['SALES_MANAGER', 'COMPANY_FINANCE']) {
      const s = subject([role], ['SELL', 'BUY']);
      expect(canAccessWorkspace(s, 'warehouse'), role).toBe(false);
      // requireWorkspaceAccess lets the user in when canOpenPath holds.
      expect(canOpenPath(s, TRADE_ROUTES.counterparties), role).toBe(true);
      expect(canOpenPath(s, `${TRADE_ROUTES.priceLists}/pl-1`), role).toBe(true);
      // The /supplier layout then picks the Sprzedaż workspace (routes/supplier/route.tsx), whose menu has the group.
      expect(canAccessWorkspace(s, 'supplier'), role).toBe(true);
      expect(tradeUrls(filterMenu(WORKSPACE_MENUS.supplier, s)).length, role).toBeGreaterThanOrEqual(4);
    }
  });
});
