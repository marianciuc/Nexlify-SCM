import { renderHook } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';

import useAuthStore from '@/service/auth/auth-store';

import { useDocTypeAccess } from './doc-meta';

const as = (role: string) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u', email: 'u@example.com', firstName: 'U', lastName: 'U', companyId: 'c', roles: [role] },
  });
const access = (type: string) => renderHook(() => useDocTypeAccess()).result.current(type);

beforeEach(() => as('COMPANY_ADMIN'));

describe('useDocTypeAccess (mirrors Roles.STOCK_DOC_WRITE / STOCK_DOC_APPROVE)', () => {
  it('the company admin may write no stock document', () => {
    for (const type of ['PZ', 'RW', 'PW', 'MM', 'PZK']) expect(access(type)).toBe(false);
  });

  it('an operator writes PZ and MM but not RW, PW or PZK', () => {
    as('WAREHOUSE_OPERATOR');
    expect(access('PZ')).toBe(true);
    expect(access('MM')).toBe(true);
    expect(access('RW')).toBe(false);
    expect(access('PW')).toBe(false);
    expect(access('PZK')).toBe(false);
  });

  it('a supervisor writes all of them', () => {
    as('WAREHOUSE_SUPERVISOR');
    for (const type of ['PZ', 'RW', 'PW', 'MM', 'PZK']) expect(access(type)).toBe(true);
  });
});
