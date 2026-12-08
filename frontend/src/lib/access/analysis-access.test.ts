import { describe, expect, it } from 'vitest';

import { ANALYSIS_ROUTES } from '@/workspaces/analysis-menu';

import { can, canOpenPath, resolveWorkspace, toAccessSubject, type Permission } from '.';

const subject = (role: string, companyCapabilities: string[] = []) => toAccessSubject({ id: 'u1', companyId: 'c1', roles: [role], companyCapabilities });

const KEYS = ['analysis.read', 'analysis.manage'] as const satisfies readonly Permission[];
const granted = (role: string, caps: string[] = ['BUY', 'SELL']) => KEYS.filter(key => can(subject(role, caps), key));

describe('analysis permissions (analytics ForecastRoles)', () => {
  it('keyTablePerRole', () => {
    expect(granted('WAREHOUSE_OPERATOR')).toEqual([]);
    expect(granted('SALES_MANAGER', ['SELL'])).toEqual(['analysis.read']);
    expect(granted('COMPANY_FINANCE')).toEqual(['analysis.read']);
    expect(granted('PURCHASER', ['BUY'])).toEqual(['analysis.read', 'analysis.manage']);
    expect(granted('WAREHOUSE_SUPERVISOR')).toEqual(['analysis.read', 'analysis.manage']);
    expect(granted('COMPANY_ADMIN')).toEqual(['analysis.read', 'analysis.manage']);
  });

  it('screensFollowTheSpecTable', () => {
    const sample = [ANALYSIS_ROUTES.replenishment, ANALYSIS_ROUTES.product('p1'), ANALYSIS_ROUTES.stockHealth, ANALYSIS_ROUTES.prices];
    const open = (role: string, path: string) => canOpenPath(subject(role, ['BUY', 'SELL']), path);
    for (const role of ['COMPANY_ADMIN', 'WAREHOUSE_SUPERVISOR', 'SALES_MANAGER', 'COMPANY_FINANCE', 'PURCHASER']) {
      for (const path of sample) expect(open(role, path), `${role} ${path}`).toBe(true);
    }
    for (const path of sample) expect(open('WAREHOUSE_OPERATOR', path), path).toBe(false);
  });

  it('analysisBelongsToTheWorkspaceItIsOpenedFrom', () => {
    expect(resolveWorkspace(ANALYSIS_ROUTES.replenishment)).toBe('warehouse');
  });
});
