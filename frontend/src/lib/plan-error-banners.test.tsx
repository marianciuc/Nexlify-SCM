import { renderHook } from '@testing-library/react';
import i18n from 'i18next';
import { beforeAll, describe, expect, it } from 'vitest';

import { ApiError } from '@/api/http';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import { companyError } from '@/features/company/common';
import { sellerErrorCopy } from '@/features/supplier/common/sales';
import { useDocumentError } from '@/features/warehouse/documents/doc-meta';
import { useWarehouseError } from '@/features/warehouse/shared/errors';

/** A 402 plan restriction is answered by the global PlanUpgradeDialog: no second banner in any form dialog. */
const plan402 = () => new ApiError({ status: 402, code: 'PLAN_LIMIT_EXCEEDED', detail: 'x', extra: { limit: 'WAREHOUSES', max: 1 } });
const other = () => new ApiError({ status: 409, code: 'SOMETHING_ELSE', detail: 'x' });

beforeAll(() => initTestI18n('pl'));

describe('no duplicate error banner on a plan 402', () => {
  it('companyError (employee invite, API connections)', () => {
    expect(companyError(i18n.t.bind(i18n) as never, plan402())).toBeNull();
    expect(companyError(i18n.t.bind(i18n) as never, other())).not.toBeNull();
  });

  it('sellerErrorCopy (offers and price dialogs)', () => {
    expect(sellerErrorCopy(i18n.t.bind(i18n) as never, plan402())).toBeNull();
    expect(sellerErrorCopy(i18n.t.bind(i18n) as never, other())).not.toBeNull();
  });

  it('useDocumentError (stock documents)', () => {
    const { result } = renderHook(() => useDocumentError());
    expect(result.current(plan402())).toBeNull();
    expect(result.current(other())).not.toBeNull();
  });

  it('useWarehouseError (warehouse dialog)', () => {
    const { result } = renderHook(() => useWarehouseError());
    expect(result.current(plan402())).toBeNull();
    expect(result.current(other())).not.toBeNull();
  });
});
