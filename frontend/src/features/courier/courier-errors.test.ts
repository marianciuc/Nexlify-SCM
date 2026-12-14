import i18n from 'i18next';
import { beforeAll, describe, expect, it } from 'vitest';

import { ApiError } from '@/api/http';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { COURIER_ERROR_CODES, courierErrorCopy, courierFieldErrors } from './courier-errors';

beforeAll(() => initTestI18n('pl'));

const err = (code: string, detail = 'x', extra: Partial<ConstructorParameters<typeof ApiError>[0]> = {}) =>
  new ApiError({ status: 422, code, detail, ...extra });

describe('courier error copy', () => {
  it.each(COURIER_ERROR_CODES)('%s has Polish copy and never shows the raw code', code => {
    const copy = courierErrorCopy(i18n.t.bind(i18n), err(code, 'raw server text'));
    expect(copy.code).toBe(code);
    expect(copy.title.length).toBeGreaterThan(5);
    expect(copy.title).not.toContain(code);
    expect(copy.description).not.toContain(code);
    expect(copy.title).not.toContain('courier.errors');
  });

  it('theCarriersTextIsAppendedToARejection', () => {
    const copy = courierErrorCopy(i18n.t.bind(i18n), err('COURIER_PROVIDER_REJECTED', 'receiver.phone: invalid'));
    expect(copy.title).toBe('Przewoźnik odrzucił przesyłkę');
    expect(copy.description).toContain('Odpowiedź przewoźnika: receiver.phone: invalid');
    // other codes never echo the server's detail
    expect(courierErrorCopy(i18n.t.bind(i18n), err('COURIER_INVALID_STATE', 'secret detail')).description).not.toContain('secret detail');
  });

  it('anUnknownCodeGetsTheGenericTextWithTheCorrelationId', () => {
    const copy = courierErrorCopy(i18n.t.bind(i18n), err('SOMETHING_ELSE', 'boom', { correlationId: 'abc-123', status: 500 }));
    expect(copy.title).toBe('Nie udało się wykonać operacji');
    expect(copy.description).toContain('abc-123');
    expect(copy.description).not.toContain('SOMETHING_ELSE');
  });

  it('fieldErrorsAreKeyedByPath', () => {
    const error = err('VALIDATION_FAILED', 'x', { errors: [{ field: 'receiver.email', message: 'zły e-mail' }, { field: 'weightGrams', message: 'za mało' }] });
    expect(courierFieldErrors(error)).toEqual({ 'receiver.email': 'zły e-mail', weightGrams: 'za mało' });
    expect(courierFieldErrors(new Error('x'))).toEqual({});
  });
});
