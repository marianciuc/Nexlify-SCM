import { createFixtureCollection } from '@/api/fixture-store';

import type {
  CorrectionProposal,
  DirectInvoiceSummary,
  DirectInvoiceView,
  InvoiceSettingsView,
  KsefConnectionResult,
  KsefSettingsView,
  Party,
} from './direct-invoices-types';

// Fixture mode only (dev, `VITE_FIXTURES=true`): in-memory billing with the shapes of the DTOs. Demo data for the
// seeded sales orders `so-2` (closed, 150 of 200 issued, 100 invoiced) and `so-1` (confirmed).

export const FIXTURE_SELLER: Party = {
  name: 'Nowak Sp. z o.o.',
  nip: '5260250274',
  street: 'ul. Prosta 1',
  postalCode: '00-838',
  city: 'Warszawa',
  country: 'PL',
};

export const FIXTURE_BUYER: Party = {
  name: 'Elektro-Hurt Kraków S.A.',
  nip: '6770065406',
  street: 'ul. Długa 7',
  postalCode: '31-147',
  city: 'Kraków',
  country: 'PL',
};

export const NO_ACTIONS = { canCancel: false, canCorrect: false, canRetryKsef: false };

export const directInvoiceFixtures = createFixtureCollection<DirectInvoiceView>(() => [
  {
    id: 'inv-fv-1',
    number: 'FV/2026/11/00101',
    kind: 'DIRECT',
    faKind: 'VAT',
    status: 'ISSUED',
    salesOrderId: 'so-2',
    salesOrderNumber: 'ZS/2026/11/0001',
    counterpartyId: 'cp-elektro',
    seller: FIXTURE_SELLER,
    buyer: FIXTURE_BUYER,
    issuedAt: '2026-11-10T09:00:00Z',
    saleDate: '2026-11-10',
    saleDateFrom: null,
    dueDate: '2026-11-24',
    paymentMethod: 'PRZELEW',
    splitPayment: false,
    bankAccount: 'PL61109010140000071219812874',
    exemptionBasisKind: null,
    exemptionBasisText: null,
    net: '1620.00',
    vat: '372.60',
    gross: '1992.60',
    advanceDeductedGross: '0.00',
    ksefStatus: 'ACCEPTED',
    ksefNumber: '5260250274-20261110-AAAAAAAAAAAA-01',
    ksefErrorCode: null,
    ksefErrorText: null,
    ksefAcceptedAt: '2026-11-10T09:01:00Z',
    correctsInvoiceId: null,
    correctsNumber: null,
    reason: null,
    lines: [
      {
        id: 'inv-fv-1-l1',
        lineNo: 1,
        salesOrderLineId: 'sol-prd-folia-1',
        sku: 'FOL-STR-23',
        name: 'Folia stretch 23 µm',
        quantity: '100',
        unit: 'szt',
        unitPriceNet: '16.2000',
        vatCode: '23',
        net: '1620.00',
        vat: '372.60',
        gross: '1992.60',
        beforeQuantity: null,
        beforeUnitPriceNet: null,
        beforeVatCode: null,
        beforeNet: null,
      },
    ],
    totals: [{ vatCode: '23', net: '1620.00', vat: '372.60', gross: '1992.60' }],
    corrections: [],
    advances: [],
    hasXml: true,
    hasUpo: true,
    actions: { canCancel: false, canCorrect: true, canRetryKsef: false },
  },
  {
    id: 'inv-zal-1',
    number: 'FZ/2026/11/0001',
    kind: 'ADVANCE',
    faKind: 'ZAL',
    status: 'ISSUED',
    salesOrderId: 'so-1',
    salesOrderNumber: 'ZS/2026/11/0003',
    counterpartyId: 'cp-elektro',
    seller: FIXTURE_SELLER,
    buyer: FIXTURE_BUYER,
    issuedAt: '2026-11-21T10:00:00Z',
    saleDate: '2026-11-21',
    saleDateFrom: null,
    dueDate: null,
    paymentMethod: 'PRZELEW',
    splitPayment: false,
    bankAccount: null,
    exemptionBasisKind: null,
    exemptionBasisText: null,
    net: '500.00',
    vat: '115.00',
    gross: '615.00',
    advanceDeductedGross: '0.00',
    ksefStatus: 'REJECTED',
    ksefNumber: null,
    ksefErrorCode: 'KSEF_UNREACHABLE',
    ksefErrorText: 'KSeF nie odpowiedział w ciągu 24 godzin',
    ksefAcceptedAt: null,
    correctsInvoiceId: null,
    correctsNumber: null,
    reason: null,
    lines: [],
    totals: [{ vatCode: '23', net: '500.00', vat: '115.00', gross: '615.00' }],
    corrections: [],
    advances: [],
    hasXml: true,
    hasUpo: false,
    actions: { canCancel: true, canCorrect: false, canRetryKsef: true },
  },
]);

/** The summary row of a view (what the list endpoints return). */
export function summaryOfView(view: DirectInvoiceView): DirectInvoiceSummary {
  return {
    id: view.id,
    number: view.number,
    kind: view.kind,
    faKind: view.faKind,
    status: view.status,
    salesOrderId: view.salesOrderId,
    salesOrderNumber: view.salesOrderNumber,
    buyerName: view.buyer.name,
    issuedAt: view.issuedAt,
    net: view.net,
    gross: view.gross,
    ksefStatus: view.ksefStatus,
    ksefNumber: view.ksefNumber,
  };
}

/** Proposals by invoice id; none seeded (an invoice without a WZ storno needs no change). */
export const correctionProposalFixtures = createFixtureCollection<CorrectionProposal>(() => [
  { invoiceId: 'inv-fv-1', changed: false, lines: [] },
]);

export const invoiceSettingsFixtures = createFixtureCollection<InvoiceSettingsView>(() => [
  {
    defaultPaymentMethod: 'PRZELEW',
    exemptionBasisKind: null,
    exemptionBasisText: null,
    bankAccount: 'PL61109010140000071219812874',
    seller: FIXTURE_SELLER,
    version: 0,
  },
]);

export const ksefSettingsFixtures = createFixtureCollection<KsefSettingsView>(() => [
  {
    enabled: false,
    environment: 'TEST',
    mode: 'fake',
    companyNip: FIXTURE_SELLER.nip,
    contextNip: FIXTURE_SELLER.nip,
    sendWithoutNip: false,
    certificateFingerprint: null,
    certificateValidTo: null,
    lastCheckAt: null,
    lastCheckOk: null,
    lastCheckMessage: null,
    version: 0,
  },
]);

export const ksefConnectionResultFixtures = createFixtureCollection<KsefConnectionResult>(() => [
  { ok: true, code: 'OK', message: null, checkedAt: '2026-12-07T08:00:00Z' },
]);


