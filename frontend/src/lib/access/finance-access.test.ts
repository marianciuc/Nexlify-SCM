import { describe, expect, it } from 'vitest';

import { FINANCE_ROUTES } from '@/workspaces/finance-menu';

import { can, canOpenPath, toAccessSubject, type Permission } from '.';

const subject = (role: string, companyCapabilities: string[] = []) => toAccessSubject({ id: 'u1', companyId: 'c1', roles: [role], companyCapabilities });

const FINANCE_KEYS = ['finance.read', 'finance.operate', 'finance.manage', 'finance.reopen', 'payables.read', 'payables.manage', 'finance.audit'] as const satisfies readonly Permission[];
const granted = (role: string, caps: string[] = ['BUY', 'SELL']) => FINANCE_KEYS.filter(key => can(subject(role, caps), key));

describe('finance permissions (billing SettlementRoles)', () => {
  it('keyTablePerRole', () => {
    expect(granted('WAREHOUSE_OPERATOR')).toEqual([]);
    expect(granted('PURCHASER', ['BUY'])).toEqual(['payables.read', 'payables.manage']);
    expect(granted('SALES_MANAGER', ['SELL'])).toEqual(['finance.read', 'finance.operate', 'payables.read']);
    expect(granted('WAREHOUSE_SUPERVISOR')).toEqual(['finance.read', 'finance.operate', 'payables.read', 'payables.manage']);
    expect(granted('COMPANY_FINANCE')).toEqual(['finance.read', 'finance.operate', 'finance.manage', 'payables.read', 'payables.manage', 'finance.audit']);
    expect(granted('COMPANY_ADMIN')).toEqual([...FINANCE_KEYS]);
  });

  it('onlyOwnerReopensAndSalesManagerNeverManages', () => {
    for (const role of ['WAREHOUSE_OPERATOR', 'PURCHASER', 'SALES_MANAGER', 'WAREHOUSE_SUPERVISOR', 'COMPANY_FINANCE']) {
      expect(can(subject(role, ['BUY', 'SELL']), 'finance.reopen'), role).toBe(false);
    }
    expect(can(subject('COMPANY_ADMIN'), 'finance.reopen')).toBe(true);
    expect(can(subject('SALES_MANAGER', ['SELL']), 'finance.manage')).toBe(false);
  });

  it('screensFollowTheSpecTable', () => {
    const open = (role: string, path: string) => canOpenPath(subject(role, ['BUY', 'SELL']), path);
    const sample = {
      cash: FINANCE_ROUTES.cash,
      register: `${FINANCE_ROUTES.cash}/r1`,
      payments: FINANCE_ROUTES.payments,
      payment: `${FINANCE_ROUTES.payments}/p1`,
      settlements: FINANCE_ROUTES.settlements,
      counterparty: `${FINANCE_ROUTES.settlements}/c1`,
      purchase: FINANCE_ROUTES.purchaseInvoices,
      purchaseOne: `${FINANCE_ROUTES.purchaseInvoices}/i1`,
    };
    for (const role of ['COMPANY_ADMIN', 'COMPANY_FINANCE', 'SALES_MANAGER', 'WAREHOUSE_SUPERVISOR']) {
      for (const path of Object.values(sample)) expect(open(role, path), `${role} ${path}`).toBe(true);
    }
    for (const path of Object.values(sample)) expect(open('WAREHOUSE_OPERATOR', path), path).toBe(false);
    for (const path of [sample.cash, sample.register, sample.payments, sample.payment, sample.settlements, sample.counterparty]) {
      expect(open('PURCHASER', path), path).toBe(false);
    }
    expect(open('PURCHASER', sample.purchase)).toBe(true);
    expect(open('PURCHASER', sample.purchaseOne)).toBe(true);
  });
});
