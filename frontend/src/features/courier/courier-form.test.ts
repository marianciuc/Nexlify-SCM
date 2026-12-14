import { describe, expect, it } from 'vitest';

import { draftToRequest, EMPTY_DRAFT, kgToGrams, normalisePostCode, phoneDigits, splitName, splitStreet, validateDraft, type CourierDraft } from './courier-form';

const VALID: CourierDraft = {
  ...EMPTY_DRAFT,
  weightKg: '1,5',
  firstName: 'Ewa',
  lastName: 'Lis',
  email: 'ewa@example.pl',
  phone: '+48 600 100 200',
  lockerCode: 'KRA010',
};

describe('courier form', () => {
  it('weightIsConvertedToWholeGrams', () => {
    expect(kgToGrams('1,5')).toBe(1500);
    expect(kgToGrams('1.5')).toBe(1500);
    expect(kgToGrams('0,1')).toBe(100);
    expect(kgToGrams('25')).toBe(25_000);
    expect(kgToGrams('0,333')).toBe(333);
    expect(Number.isNaN(kgToGrams('abc'))).toBe(true);
    expect(Number.isNaN(kgToGrams('1,2345'))).toBe(true);
    expect(Number.isNaN(kgToGrams(''))).toBe(true);
  });

  it('serverLimitsAreMirrored', () => {
    expect(validateDraft(VALID)).toEqual({});
    expect(validateDraft({ ...VALID, weightKg: '0,05' }).weightKg).toBe('weightRange');
    expect(validateDraft({ ...VALID, weightKg: '25,5' }).weightKg).toBe('weightRange');
    expect(validateDraft({ ...VALID, weightKg: '' }).weightKg).toBe('required');
    expect(validateDraft({ ...VALID, email: 'ewa@' }).email).toBe('email');
    expect(validateDraft({ ...VALID, phone: '12345' }).phone).toBe('phone');
    expect(validateDraft({ ...VALID, phone: '48600100200' }).phone).toBeUndefined();
    expect(validateDraft({ ...VALID, lockerCode: 'kra 010' }).lockerCode).toBe('locker');
    expect(validateDraft({ ...VALID, lockerCode: 'KR' }).lockerCode).toBe('locker');
    expect(validateDraft({ ...VALID, reference: 'x'.repeat(101) }).reference).toBe('tooLong100');
    expect(validateDraft({ ...VALID, comments: 'x'.repeat(201) }).comments).toBe('tooLong200');
    expect(validateDraft({ ...VALID, firstName: 'Ewa\u0007' }).firstName).toBe('tooLong60');
    expect(validateDraft({ ...VALID, sourceType: 'SALES_ORDER' }).source).toBe('sourceMissing');
    expect(validateDraft({ ...VALID, sourceType: 'ORDER' }).source).toBe('sourceMissing');
  });

  it('courierServiceNeedsTheAddressNotTheLocker', () => {
    const courier = { ...VALID, service: 'COURIER' as const, lockerCode: '' };
    expect(Object.keys(validateDraft(courier)).sort()).toEqual(['buildingNumber', 'city', 'postCode', 'street']);
    expect(validateDraft({ ...courier, street: 'Floriańska', buildingNumber: '18/4', city: 'Kraków', postCode: '31019' }).postCode).toBe('postCode');
    expect(validateDraft({ ...courier, street: 'Floriańska', buildingNumber: '18/4', city: 'Kraków', postCode: '31-019' })).toEqual({});
  });

  it('requestBodyMatchesTheDto', () => {
    expect(draftToRequest({ ...VALID, parcelSize: 'B', companyName: ' Sklep ', reference: '  ' })).toEqual({
      sourceType: 'MANUAL',
      service: 'LOCKER',
      parcelSize: 'B',
      weightGrams: 1500,
      receiver: { companyName: 'Sklep', firstName: 'Ewa', lastName: 'Lis', email: 'ewa@example.pl', phone: '+48 600 100 200' },
      lockerCode: 'KRA010',
      reference: undefined,
      comments: undefined,
    });
    const courier = draftToRequest({ ...VALID, service: 'COURIER', lockerCode: '', street: 'Floriańska', buildingNumber: '18', city: 'Kraków', postCode: '31-019' });
    expect(courier.address).toEqual({ street: 'Floriańska', buildingNumber: '18', city: 'Kraków', postCode: '31-019' });
    expect(courier.lockerCode).toBeUndefined();
    const sales = draftToRequest({ ...VALID, sourceType: 'SALES_ORDER', salesOrderId: 'so-1', sourceNumber: 'ZS/2026/12/0007' });
    expect(sales).toMatchObject({ sourceType: 'SALES_ORDER', salesOrderId: 'so-1', sourceNumber: 'ZS/2026/12/0007' });
    expect(sales.shipmentId).toBeUndefined();
    expect(draftToRequest({ ...VALID, sourceType: 'ORDER', shipmentId: 'sh-1' })).toMatchObject({ sourceType: 'ORDER', shipmentId: 'sh-1' });
  });

  it('prefillHelpers', () => {
    expect(splitStreet('ul. Floriańska 18/4')).toEqual({ street: 'ul. Floriańska', buildingNumber: '18/4' });
    expect(splitStreet('Rynek')).toEqual({ street: 'Rynek', buildingNumber: '' });
    expect(splitStreet(null)).toEqual({ street: '', buildingNumber: '' });
    expect(normalisePostCode('31019')).toBe('31-019');
    expect(normalisePostCode('31-019')).toBe('31-019');
    expect(phoneDigits('+48 600-100-200')).toBe('600100200');
    expect(splitName('Jan Maria Kowalski')).toEqual({ firstName: 'Jan', lastName: 'Maria Kowalski' });
  });
});
