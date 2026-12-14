import { describe, expect, it } from 'vitest';

import { toAccessSubject } from '@/lib/access';

import { ANALYSIS_BASE, ANALYSIS_ROUTES, analysisMenuGroup } from './analysis-menu';
import { FINANCE_BASE } from './finance-menu';

import { MenuItemType, WORKSPACE_MENUS, filterMenu, type Item } from '.';

const subject = (roles: string[], companyCapabilities: string[] = []) => toAccessSubject({ id: 'u1', companyId: 'c1', roles, companyCapabilities });
const groups = (items: Item[]) => items.filter(i => i.type === MenuItemType.GROUP);
const analysisOf = (items: Item[]) => items.find(i => i.url === ANALYSIS_BASE);

describe('analysis menu group', () => {
  it('routesAreTheScreensOfTheSpec', () => {
    expect(ANALYSIS_BASE).toBe('/supplier/inventory/analysis');
    expect(ANALYSIS_ROUTES.replenishment).toBe('/supplier/inventory/analysis/replenishment');
    expect(ANALYSIS_ROUTES.stockHealth).toBe('/supplier/inventory/analysis/stock-health');
    expect(ANALYSIS_ROUTES.prices).toBe('/supplier/inventory/analysis/prices');
    expect(ANALYSIS_ROUTES.product('p1')).toBe('/supplier/inventory/analysis/products/p1');
  });

  it('groupFollowsFinanceInBothWorkspacesWithThreeItems', () => {
    for (const workspace of ['warehouse', 'supplier'] as const) {
      const menu = WORKSPACE_MENUS[workspace];
      const analysis = analysisOf(menu)!;
      expect(analysis.type).toBe(MenuItemType.GROUP);
      expect(analysis.title).toBe(`${workspace}.nav.analysis`);
      expect(analysis.children?.map(c => c.url)).toEqual([ANALYSIS_ROUTES.replenishment, ANALYSIS_ROUTES.stockHealth, ANALYSIS_ROUTES.prices]);
      expect(analysis.children?.map(c => c.title)).toEqual([
        `${workspace}.nav.analysisReplenishment`,
        `${workspace}.nav.analysisStockHealth`,
        `${workspace}.nav.analysisPrices`,
      ]);
      expect(menu.indexOf(analysis)).toBe(menu.findIndex(i => i.url === FINANCE_BASE) + 1);
      expect(groups(menu).at(-1)).toBe(analysis);
    }
  });

  it('operatorSeesNoAnalysisGroup', () => {
    const operator = subject(['WAREHOUSE_OPERATOR']);
    expect(analysisOf(filterMenu(WORKSPACE_MENUS.warehouse, operator))).toBeUndefined();
    expect(analysisOf(filterMenu(WORKSPACE_MENUS.supplier, operator))).toBeUndefined();
  });

  it('salesManagerAndFinanceSeeIt', () => {
    const seller = subject(['SALES_MANAGER'], ['SELL']);
    expect(analysisOf(filterMenu(WORKSPACE_MENUS.supplier, seller))?.children).toHaveLength(3);
    const finance = subject(['COMPANY_FINANCE'], ['SELL']);
    expect(analysisOf(filterMenu(WORKSPACE_MENUS.supplier, finance))?.children).toHaveLength(3);
    const supervisor = subject(['WAREHOUSE_SUPERVISOR']);
    expect(analysisOf(filterMenu(WORKSPACE_MENUS.warehouse, supervisor))?.children).toHaveLength(3);
  });

  it('noMarketModuleRequired', () => {
    const group = analysisMenuGroup('warehouse');
    expect([group, ...(group.children ?? [])].map(i => i.module)).toEqual(Array(4).fill(undefined));
    const owner = subject(['COMPANY_ADMIN', 'WAREHOUSE_SUPERVISOR']);
    expect(analysisOf(filterMenu(WORKSPACE_MENUS.warehouse, owner, { marketEnabled: false }))?.children).toHaveLength(3);
  });

  it('theOldForecastStubIsNoLongerAReportsEntry', () => {
    const reports = WORKSPACE_MENUS.supplier.find(i => i.title === 'supplier.sales.menu.reports')!;
    expect(reports.activeFor).not.toContain('/supplier/inventory/forecast');
  });
});
