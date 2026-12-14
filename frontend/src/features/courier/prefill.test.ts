import { describe, expect, it } from 'vitest';

import { poolRowDraft } from './pool-prefill';
import { prefillFromSalesOrder } from './sales-prefill';

const ORDER = { id: 'so-1', number: 'ZS/2026/12/0007', customerRef: null, counterpartyName: 'Sklep Krakowski Hurt' };
const COUNTERPARTY = { email: 'biuro@sklep.pl', phone: '123456789', street: 'ul. Floriańska 18', postalCode: '31019', city: 'Kraków' };

describe('create-form prefill', () => {
  it('salesOrderUsesTheCounterpartyAddressForAPickupOrder', () => {
    const draft = prefillFromSalesOrder({ ...ORDER, delivery: { mode: 'PICKUP' } as never }, COUNTERPARTY);
    expect(draft).toMatchObject({
      sourceType: 'SALES_ORDER',
      salesOrderId: 'so-1',
      sourceNumber: 'ZS/2026/12/0007',
      companyName: 'Sklep Krakowski Hurt',
      email: 'biuro@sklep.pl',
      phone: '123456789',
      street: 'ul. Floriańska',
      buildingNumber: '18',
      city: 'Kraków',
      postCode: '31-019',
      reference: 'ZS/2026/12/0007',
    });
  });

  it('salesOrderPrefersTheDeliveryAddressOfTheOrder', () => {
    const draft = prefillFromSalesOrder(
      { ...ORDER, delivery: { mode: 'OWN_FLEET', street: 'Rynek 5/2', postalCode: '30-001', city: 'Kraków' } as never },
      COUNTERPARTY
    );
    expect(draft).toMatchObject({ street: 'Rynek', buildingNumber: '5/2', postCode: '30-001' });
  });

  it('salesOrderWithoutCounterpartyDataStillPrefillsTheSource', () => {
    expect(prefillFromSalesOrder({ ...ORDER, delivery: { mode: 'PICKUP' } as never }, null)).toMatchObject({
      salesOrderId: 'so-1',
      email: '',
      street: '',
    });
  });

  it('poolShipmentFixesTheOrderSourceAndKeepsAFittingWeight', () => {
    expect(poolRowDraft({ id: 'sh-1', number: 'DW/2026/12/0003', receiver: 'Sklep Kraków', weightKg: 2.2, orderNumber: 'ZAM/2026/12/0042' })).toEqual({
      sourceType: 'ORDER',
      shipmentId: 'sh-1',
      companyName: 'Sklep Kraków',
      reference: 'ZAM/2026/12/0042',
      weightKg: '2,2',
    });
    // a pallet load does not fit a parcel: the weight is left for the user
    expect(poolRowDraft({ id: 'sh-2', number: 'DW/2026/12/0004', receiver: 'X', weightKg: 480, orderNumber: null })).not.toHaveProperty('weightKg');
  });
});
