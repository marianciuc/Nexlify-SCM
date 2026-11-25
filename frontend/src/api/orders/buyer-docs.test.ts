import { beforeEach, describe, expect, it } from 'vitest';

import { disputesFixtures, registerDispute } from '@/api/disputes/fixtures';
import { resetAllFixtures } from '@/api/fixture-store';

import { buildAnalytics, deriveDispute, deriveInvoices } from './buyer-docs-fixtures';
import { applyPayment, buildCheckoutQuote, createOrders, DELIVERY_LOCATIONS, purchaseOrdersFixtures } from './purchase-fixtures';

const LINES = [{ offerId: 'folia-stretch-23--seller-chempol', quantity: 400 }];
const buyerDisputes = () => disputesFixtures.all().filter((d) => d.buyer.companyId === 'cmp-nowak');

describe('buyer documents (SCR-101/109/110/122/123) derived from the purchase store', () => {
  beforeEach(() => resetAllFixtures());

  it('creates GOODS + TRANSPORT invoices for a checkout order and marks them paid after payment', () => {
    const quote = buildCheckoutQuote(LINES);
    const [order] = createOrders('g1', DELIVERY_LOCATIONS[0]!, [
      { sellerId: 'seller-chempol', lines: LINES, window: { start: quote.quotes[0]!.windows[0]!.start, end: quote.quotes[0]!.windows[0]!.end }, deliveryNet: '80.00' },
    ]);
    purchaseOrdersFixtures.update((o) => o.id === order!.id, (o) => ({ ...o, status: 'AWAITING_PAYMENT' }));
    let invoices = deriveInvoices(purchaseOrdersFixtures.all(), [], buyerDisputes()).filter((i) => i.orderId === order!.id);
    expect(invoices.map((i) => i.kind).sort()).toEqual(['GOODS', 'TRANSPORT']);
    expect(invoices.every((i) => i.status === 'ISSUED' && i.payable)).toBe(true);

    applyPayment(order!.id, order!.totalGross);
    invoices = deriveInvoices(purchaseOrdersFixtures.all(), [], buyerDisputes()).filter((i) => i.orderId === order!.id);
    expect(invoices.every((i) => i.status === 'PAID' && i.balance === '0.00' && !i.payable)).toBe(true);
    expect(invoices[0]!.payments).toHaveLength(1);
  });

  it('shows the seeded overdue / partially paid order as OVERDUE and the resolved dispute as an FK correction', () => {
    const invoices = deriveInvoices(purchaseOrdersFixtures.all(), [], buyerDisputes());
    const overdue = invoices.find((i) => i.orderNumber === 'ZAM/2026/11/0112' && i.kind === 'GOODS')!;
    expect(overdue.status).toBe('OVERDUE');
    expect(overdue.paid).toBe('1000.00');
    const fk = invoices.find((i) => i.number === 'FK/2026/11/00003')!;
    expect(fk.kind).toBe('CORRECTION');
    expect(fk.gross).toBe('-86.10');
    expect(invoices.find((i) => i.number === fk.correctsNumber)!.corrections[0]!.number).toBe('FK/2026/11/00003');
  });

  it('lists a DLG-106 dispute from the shared store with its order', () => {
    const order = purchaseOrdersFixtures.find((o) => o.number === 'ZAM/2026/11/0128')!;
    const created = registerDispute({
      orderId: order.id,
      orderNumber: order.number,
      buyer: { companyId: 'cmp-nowak', name: 'Hurtownia Bracia Nowak' },
      seller: { companyId: 'cmp-pakserwis', name: order.seller.name },
      reason: 'damage',
      description: 'Zgniecione kartony',
      quantity: 10,
      claimAmount: '50.00',
    });
    const dispute = deriveDispute(created, order, []);
    expect(dispute.status).toBe('OPEN');
    expect(dispute.orderId).toBe(order.id);
    expect(dispute.messages[0]!.text).toBe('Zgniecione kartony');
    expect(buyerDisputes().some((d) => d.number === created.number)).toBe(true);
  });

  it('reports "no data" analytics as null (S1) and an empty period (E1)', () => {
    const noData = buildAnalytics(purchaseOrdersFixtures.all(), '30', 'noData');
    expect(noData.otifPct).toBeNull();
    expect(noData.savings).toBeNull();
    expect(buildAnalytics([], '30', null).empty).toBe(true);
  });
});
