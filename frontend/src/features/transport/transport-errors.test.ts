import i18n from 'i18next';
import { beforeAll, describe, expect, it } from 'vitest';

import { ApiError } from '@/api/http';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { TRANSPORT_ERROR_CODES, deliveryAddressFields, transportErrorCopy } from './transport-errors';

beforeAll(() => initTestI18n('pl'));

const err = (code: string, extra: Record<string, unknown> = {}, status = 409) =>
  new ApiError({ status, code, detail: `raw ${code}`, extra });

describe('transportErrorCopy', () => {
  it('everyCodeHasPolishCopy', () => {
    for (const code of TRANSPORT_ERROR_CODES) {
      const copy = transportErrorCopy(i18n.t, err(code, { nextAllowedAt: '2026-12-08T10:02:00+01:00' }));
      expect(copy.code, code).toBe(code);
      expect(copy.title, code).toMatch(/\S/);
      expect(copy.description, code).toMatch(/\S/);
      expect(copy.title, code).not.toContain('transport.errors');
      expect(copy.description, code).not.toContain('transport.errors');
    }
  });

  it('tooSoonShowsTime', () => {
    const copy = transportErrorCopy(i18n.t, err('PLANNING_RUN_TOO_SOON', { nextAllowedAt: '2026-12-08T10:02:00+01:00' }));
    expect(copy.description).toContain('10:02');
  });

  it('downgradeBlockedNamesTheOpenWork', () => {
    const copy = transportErrorCopy(i18n.t, err('PLAN_DOWNGRADE_BLOCKED', { module: 'TRANSPORT', openTrips: 2, openShipments: 3 }));
    expect(copy.description).toContain('(2)');
    expect(copy.description).toContain('(3)');
  });

  it('downgradeBlockedNamesTheAcceptedSellerCarriedOrders', () => {
    const copy = transportErrorCopy(
      i18n.t,
      err('PLAN_DOWNGRADE_BLOCKED', { module: 'TRANSPORT', openTrips: 0, openShipments: 0, openSellerOrders: 4 }),
    );
    expect(copy.description).toContain('(4)');
  });

  it('unknownCodeNeverRaw', () => {
    const copy = transportErrorCopy(i18n.t, err('SOMETHING_NEW', {}, 500));
    expect(copy.title + copy.description).not.toContain('SOMETHING_NEW');
    expect(copy.title + copy.description).not.toContain('raw');
    expect(copy.code).toBe('generic');
    const network = transportErrorCopy(i18n.t, new Error('boom'));
    expect(network.title + network.description).not.toContain('boom');
  });

  it('listsTheFlaggedAddressFields', () => {
    const e = new ApiError({
      status: 422,
      code: 'DELIVERY_ADDRESS_REQUIRED',
      detail: 'x',
      errors: [{ field: 'delivery.street', message: 'x' }, { field: 'delivery.lat', message: 'x' }],
    });
    expect(deliveryAddressFields(e)).toEqual(['street', 'lat']);
  });
});
