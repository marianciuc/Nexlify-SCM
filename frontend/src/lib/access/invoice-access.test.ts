import { describe, expect, it } from 'vitest';

import { WORKSPACE_MENUS, filterMenu } from '@/workspaces';

import { can, canOpenPath, toAccessSubject, type Permission } from '.';

const subject = (roles: string[], companyCapabilities: string[] = ['SELL']) =>
  toAccessSubject({ id: 'u1', companyId: 'c1', roles, companyCapabilities });

const KEYS: Permission[] = ['invoice.read', 'invoice.manage', 'invoice.settings', 'ksef.manage'];

describe('invoice permissions (WS-3 roles of the backend)', () => {
  it('operatorAndPurchaserHaveNoInvoiceKeys', () => {
    for (const roles of [['WAREHOUSE_OPERATOR'], ['PURCHASER']]) {
      for (const key of KEYS) expect(can(subject(roles, ['BUY']), key), `${roles[0]} ${key}`).toBe(false);
    }
    expect(canOpenPath(subject(['WAREHOUSE_OPERATOR'], []), '/company/invoicing')).toBe(false);
  });

  it('supervisorReadsOnly', () => {
    const wsv = subject(['WAREHOUSE_SUPERVISOR'], []);
    expect(can(wsv, 'invoice.read')).toBe(true);
    for (const key of ['invoice.manage', 'invoice.settings', 'ksef.manage'] as Permission[]) expect(can(wsv, key), key).toBe(false);
  });

  it('onlyOwnerManagesKsef', () => {
    expect(can(subject(['COMPANY_ADMIN'], []), 'ksef.manage')).toBe(true);
    for (const role of ['SALES_MANAGER', 'COMPANY_FINANCE', 'WAREHOUSE_SUPERVISOR']) {
      expect(can(subject([role]), 'ksef.manage'), role).toBe(false);
    }
  });

  it('the issuers manage invoices, the settings are for the owner and finance', () => {
    for (const role of ['COMPANY_ADMIN', 'SALES_MANAGER', 'COMPANY_FINANCE']) {
      expect(can(subject([role]), 'invoice.manage'), role).toBe(true);
    }
    expect(can(subject(['SALES_MANAGER']), 'invoice.settings')).toBe(false);
    expect(can(subject(['COMPANY_FINANCE']), 'invoice.settings')).toBe(true);
    expect(can(subject(['COMPANY_ADMIN'], []), 'invoice.settings')).toBe(true);
  });

  it('SCR-814 opens for the owner and finance and sits in the company menu', () => {
    expect(canOpenPath(subject(['COMPANY_ADMIN'], []), '/company/invoicing')).toBe(true);
    expect(canOpenPath(subject(['COMPANY_FINANCE']), '/company/invoicing')).toBe(true);
    expect(canOpenPath(subject(['SALES_MANAGER']), '/company/invoicing')).toBe(false);
    const urls = filterMenu(WORKSPACE_MENUS.company, subject(['COMPANY_ADMIN'], [])).map(i => i.url);
    expect(urls).toContain('/company/invoicing');
  });
});
