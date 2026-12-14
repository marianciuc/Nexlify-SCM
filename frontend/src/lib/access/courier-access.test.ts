import { describe, expect, it } from 'vitest';

import { COURIER_ROLES } from '@/features/courier/access';
import { filterMenu } from '@/workspaces';
import { supplierMenu } from '@/workspaces/supplier/menu';
import { warehouseMenu } from '@/workspaces/warehouse/menu';

import { canOpenPath, resolveWorkspace, toAccessSubject } from '.';

const subject = (roles: string[], caps = ['BUY', 'SELL']) => toAccessSubject({ id: 'u1', companyId: 'c1', roles, companyCapabilities: caps });
const titles = (menu: ReturnType<typeof filterMenu>) => menu.map(item => item.title);

describe('Kurierzy access (WS-7)', () => {
  it('theRoutesOpenInTheWarehouseShell', () => {
    expect(resolveWorkspace('/supplier/couriers')).toBe('warehouse');
    expect(resolveWorkspace('/supplier/couriers/cr-1')).toBe('warehouse');
  });

  it('sellerRolesAndWarehouseRolesMayOpenIt', () => {
    expect(COURIER_ROLES).toEqual(['OWN', 'SAL', 'WOP', 'WSV', 'FLM']);
    for (const role of ['COMPANY_ADMIN', 'SALES_MANAGER', 'WAREHOUSE_OPERATOR', 'WAREHOUSE_SUPERVISOR']) {
      expect(canOpenPath(subject([role]), '/supplier/couriers'), role).toBe(true);
      expect(canOpenPath(subject([role]), '/supplier/couriers/cr-1'), role).toBe(true);
    }
    expect(canOpenPath(subject(['FLEET_MANAGER'], ['SELL', 'CARRY']), '/supplier/couriers')).toBe(true);
  });

  it('otherRolesMayNot', () => {
    expect(canOpenPath(subject(['PURCHASER']), '/supplier/couriers')).toBe(false);
    expect(canOpenPath(subject(['COMPANY_FINANCE']), '/supplier/couriers')).toBe(false);
    expect(canOpenPath(subject(['DRIVER'], ['PLATFORM', 'CARRY']), '/supplier/couriers')).toBe(false);
  });

  it('aCourierOnlyCompanyWithoutSellOrTransportStillSeesTheEntry', () => {
    // no SELL, no CARRY: only the warehouse base product plus the COURIERS module
    const owner = subject(['COMPANY_ADMIN'], []);
    expect(titles(filterMenu(warehouseMenu, owner, { couriersEnabled: true }))).toContain('courier.nav.title');
    const operator = subject(['WAREHOUSE_OPERATOR'], []);
    expect(titles(filterMenu(warehouseMenu, operator, { couriersEnabled: true }))).toContain('courier.nav.title');
  });

  it('theEntryIsHiddenWithoutTheModule', () => {
    const seller = subject(['SALES_MANAGER']);
    expect(titles(filterMenu(supplierMenu, seller, { couriersEnabled: true }))).toContain('courier.nav.title');
    expect(titles(filterMenu(supplierMenu, seller, { couriersEnabled: false }))).not.toContain('courier.nav.title');
    expect(titles(filterMenu(warehouseMenu, seller, { couriersEnabled: false }))).not.toContain('courier.nav.title');
    // loading (unknown) shows it, like the other module entries
    expect(titles(filterMenu(supplierMenu, seller, {}))).toContain('courier.nav.title');
  });
});
