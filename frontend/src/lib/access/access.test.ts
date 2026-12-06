import { describe, expect, it } from 'vitest';

import {
  can,
  canAccessWorkspace,
  canOpenPath,
  getDefaultLandingPath,
  normalizeRoles,
  resolveWorkspace,
  toAccessSubject,
} from '.';

const subject = (roles: string[], companyCapabilities?: string[], companyId = 'c1') =>
  toAccessSubject({ id: 'u1', companyId, roles, companyCapabilities });

describe('roles', () => {
  it('normalises prefixes, case and short codes and drops legacy roles', () => {
    expect(normalizeRoles(['ROLE_purchaser', 'SAL', 'ADMIN', 'BUYER', 'SUPPLIER', 'CUSTOMER'])).toEqual(['BUY', 'SAL']);
  });

  it('drops roles whose company capability is missing', () => {
    expect(subject(['SALES_MANAGER', 'PURCHASER'], ['BUY']).roles).toEqual(['BUY']);
    expect(subject(['DRIVER'], ['PLATFORM']).roles).toEqual([]);
  });
});

describe('labels.print', () => {
  it('is allowed to the owner, supervisor and operator only (LabelController: PRODUCT_READ, widened to sales and finance)', () => {
    for (const role of ['COMPANY_ADMIN', 'WAREHOUSE_SUPERVISOR', 'WAREHOUSE_OPERATOR', 'SALES_MANAGER', 'COMPANY_FINANCE']) {
      expect(can(subject([role]), 'labels.print'), role).toBe(true);
    }
    for (const role of ['LOGISTICS_PLANNER', 'PURCHASER']) {
      expect(can(subject([role]), 'labels.print'), role).toBe(false);
    }
  });
});

describe('product permissions follow Roles.PRODUCT_CREATE / PRODUCT_WRITE / BATCH_MOVE', () => {
  it('the operator creates products and moves batches but does not manage them; sales and finance only read', () => {
    expect(can(subject(['WAREHOUSE_OPERATOR']), 'product.create')).toBe(true);
    expect(can(subject(['WAREHOUSE_OPERATOR']), 'batch.move')).toBe(true);
    expect(can(subject(['WAREHOUSE_OPERATOR']), 'product.manage')).toBe(false);
    for (const role of ['SALES_MANAGER', 'COMPANY_FINANCE']) {
      expect(can(subject([role]), 'product.create'), role).toBe(false);
      expect(can(subject([role]), 'product.manage'), role).toBe(false);
      expect(canOpenPath(subject([role]), '/supplier/inventory/products'), role).toBe(true);
      expect(canOpenPath(subject([role]), '/supplier/inventory/products/p1'), role).toBe(true);
    }
  });
});

describe('workspaces', () => {
  it('resolves Magazyn inside /supplier', () => {
    expect(resolveWorkspace('/supplier/dashboard')).toBe('supplier');
    expect(resolveWorkspace('/supplier/inventory/map')).toBe('warehouse');
    expect(resolveWorkspace('/supplier/inventory/abc-xyz')).toBe('supplier');
    expect(resolveWorkspace('/supplier/loading/7')).toBe('warehouse');
    expect(resolveWorkspace('/supplier/orders', { view: 'fulfillment' })).toBe('warehouse');
    expect(resolveWorkspace('/supplier/orders')).toBe('supplier');
    expect(resolveWorkspace('/supplier/orders/1/fulfillment')).toBe('warehouse');
    expect(resolveWorkspace('/admin/finance')).toBe('platform');
    expect(resolveWorkspace('/')).toBeNull();
  });

  it('maps role sets from note 82', () => {
    expect(canAccessWorkspace(subject(['PURCHASER'], ['BUY']), 'buyer')).toBe(true);
    expect(canAccessWorkspace(subject(['PURCHASER'], ['BUY']), 'platform')).toBe(false);
    expect(canAccessWorkspace(subject(['COMPANY_FINANCE'], ['BUY']), 'company')).toBe(true);
    expect(canAccessWorkspace(subject(['HUB_OPERATOR'], ['PLATFORM', 'CARRY']), 'logistics')).toBe(true);
    expect(canAccessWorkspace(subject(['FINANCE_OFFICER'], ['PLATFORM']), 'platform')).toBe(true);
    expect(canAccessWorkspace(subject(['COMPANY_ADMIN'], ['BUY']), 'supplier')).toBe(false);
  });

  it('warehouse workspace is available to WSV without capabilities', () => {
    expect(canAccessWorkspace(subject(['WAREHOUSE_SUPERVISOR'], []), 'warehouse')).toBe(true);
    expect(canAccessWorkspace(subject(['WAREHOUSE_OPERATOR'], []), 'warehouse')).toBe(true);
    expect(getDefaultLandingPath(subject(['WAREHOUSE_SUPERVISOR'], []))).toBe('/supplier/inventory/stock');
  });

  it('supplier workspace is not available without SELL', () => {
    expect(canAccessWorkspace(subject(['SALES_MANAGER'], []), 'supplier')).toBe(false);
    expect(canAccessWorkspace(subject(['SALES_MANAGER'], ['BUY']), 'supplier')).toBe(false);
    expect(canAccessWorkspace(subject(['SALES_MANAGER'], ['SELL']), 'supplier')).toBe(true);
  });

  it('lands each role on a route it may open', () => {
    expect(getDefaultLandingPath(subject(['PURCHASER'], ['BUY']))).toBe('/buyer/dashboard');
    expect(getDefaultLandingPath(subject(['COMPANY_FINANCE'], ['BUY']))).toBe('/buyer/dashboard');
    expect(getDefaultLandingPath(subject(['SALES_MANAGER'], ['SELL']))).toBe('/supplier/dashboard');
    expect(getDefaultLandingPath(subject(['WAREHOUSE_OPERATOR'], ['SELL']))).toBe('/supplier/inventory/stock');
    expect(getDefaultLandingPath(subject(['LOGISTICS_OPERATOR'], ['PLATFORM', 'CARRY']))).toBe('/logistics/map');
    expect(getDefaultLandingPath(subject(['DRIVER'], ['PLATFORM', 'CARRY']))).toBe('/driver/today');
    expect(getDefaultLandingPath(subject(['CATALOG_MODERATOR'], ['PLATFORM']))).toBe('/admin');
    expect(getDefaultLandingPath(subject(['COMPANY_ADMIN'], ['BUY']))).toBe('/company/onboarding');
    expect(getDefaultLandingPath(subject(['ADMIN']))).toBe('/');
  });
});

describe('can', () => {
  it('uses the screen registry for registered routes', () => {
    const seller = subject(['SALES_MANAGER'], ['SELL']);
    const operator = subject(['WAREHOUSE_OPERATOR'], ['SELL']);
    expect(canOpenPath(seller, '/supplier/inventory/stock')).toBe(true); // SCR-302 includes SAL
    expect(canOpenPath(seller, '/supplier/loading')).toBe(false); // SCR-318 WOP WSV OWN
    expect(canOpenPath(operator, '/supplier/dashboard')).toBe(false); // SCR-201
    expect(canOpenPath(operator, '/supplier/orders?view=fulfillment')).toBe(true); // SCR-316
    expect(canOpenPath(seller, '/admin')).toBe(false);
  });

  it('applies matrix rules, read-only access and ownership', () => {
    const buyer = subject(['PURCHASER'], ['BUY']);
    const moderator = subject(['PLATFORM_MODERATOR'], ['PLATFORM'], 'platform');
    expect(can(buyer, 'checkout')).toBe(true);
    expect(can(buyer, 'checkout', { companyId: 'c2' })).toBe(false);
    expect(can(buyer, 'order.view', { partyCompanyIds: ['c1', 'c9'] })).toBe(true);
    expect(can(moderator, 'rfq.manage')).toBe(false);
    expect(can(moderator, 'rfq.manage:read')).toBe(true);
    const driver = toAccessSubject({ id: 'd1', roles: ['DRIVER'], companyCapabilities: ['PLATFORM', 'CARRY'] });
    expect(can(driver, 'trip.execute', { assigneeId: 'd1' })).toBe(true);
    expect(can(driver, 'trip.execute', { assigneeId: 'd2' })).toBe(false);
    expect(can(buyer, 'workspace:buyer')).toBe(true);
    expect(can(buyer, 'route:/admin/analytics')).toBe(false);
  });
});
