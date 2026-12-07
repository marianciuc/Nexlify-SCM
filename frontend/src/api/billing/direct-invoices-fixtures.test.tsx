import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook, waitFor } from '@testing-library/react';
import * as React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import useAuthStore from '@/service/auth/auth-store';

import { useIssueDirectInvoice, useOrderInvoicing } from './direct-invoices';
import {
  correctionProposalFixtures,
  directInvoiceFixtures,
  invoiceSettingsFixtures,
  ksefConnectionResultFixtures,
  ksefSettingsFixtures,
  summaryOfView,
} from './direct-invoices-fixtures';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

beforeEach(() => {
  resetAllFixtures();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['COMPANY_ADMIN'] },
  });
});

/** Record components of the backend DTOs (`backend/billing` direct.DirectInvoiceDtos and ksef.KsefDtos). */
const BACKEND = {
  DirectInvoiceView: ['id', 'number', 'kind', 'faKind', 'status', 'salesOrderId', 'salesOrderNumber', 'counterpartyId', 'seller', 'buyer', 'issuedAt', 'saleDate', 'saleDateFrom', 'dueDate', 'paymentMethod', 'splitPayment', 'bankAccount', 'exemptionBasisKind', 'exemptionBasisText', 'net', 'vat', 'gross', 'advanceDeductedGross', 'ksefStatus', 'ksefNumber', 'ksefErrorCode', 'ksefErrorText', 'ksefAcceptedAt', 'correctsInvoiceId', 'correctsNumber', 'reason', 'lines', 'totals', 'corrections', 'advances', 'hasXml', 'hasUpo', 'actions'],
  DirectInvoiceSummary: ['id', 'number', 'kind', 'faKind', 'status', 'salesOrderId', 'salesOrderNumber', 'buyerName', 'issuedAt', 'net', 'gross', 'ksefStatus', 'ksefNumber'],
  LineView: ['id', 'lineNo', 'salesOrderLineId', 'sku', 'name', 'quantity', 'unit', 'unitPriceNet', 'vatCode', 'net', 'vat', 'gross', 'beforeQuantity', 'beforeUnitPriceNet', 'beforeVatCode', 'beforeNet'],
  RateTotalView: ['vatCode', 'net', 'vat', 'gross'],
  RefView: ['id', 'number', 'gross'],
  Actions: ['canCancel', 'canCorrect', 'canRetryKsef'],
  Party: ['name', 'nip', 'street', 'postalCode', 'city', 'country'],
  OrderInvoicing: ['salesOrderId', 'invoices', 'lines', 'advancesGross', 'advancesRemainingGross', 'coveredByAdvances'],
  OrderLineInvoiced: ['orderLineId', 'invoicedBase'],
  CorrectionProposal: ['invoiceId', 'changed', 'lines'],
  InvoiceSettingsView: ['defaultPaymentMethod', 'exemptionBasisKind', 'exemptionBasisText', 'bankAccount', 'seller', 'version'],
  KsefSettingsView: ['enabled', 'environment', 'mode', 'companyNip', 'contextNip', 'sendWithoutNip', 'certificateFingerprint', 'certificateValidTo', 'lastCheckAt', 'lastCheckOk', 'lastCheckMessage', 'version'],
  KsefConnectionResult: ['ok', 'code', 'message', 'checkedAt'],
};

const keysOf = (value: object) => Object.keys(value).sort();
const expected = (name: keyof typeof BACKEND) => [...BACKEND[name]].sort();

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

function expectView(view: ReturnType<typeof directInvoiceFixtures.all>[number]) {
  expect(keysOf(view), view.id).toEqual(expected('DirectInvoiceView'));
  expect(keysOf(view.seller)).toEqual(expected('Party'));
  expect(keysOf(view.buyer)).toEqual(expected('Party'));
  expect(keysOf(view.actions)).toEqual(expected('Actions'));
  for (const line of view.lines) expect(keysOf(line)).toEqual(expected('LineView'));
  for (const total of view.totals) expect(keysOf(total)).toEqual(expected('RateTotalView'));
  for (const ref of view.corrections) expect(keysOf(ref)).toEqual(expected('RefView'));
  expect(keysOf(summaryOfView(view))).toEqual(expected('DirectInvoiceSummary'));
}

describe('billing fixtures', () => {
  it('fixturesMirrorBackendDtoNames', async () => {
    for (const view of directInvoiceFixtures.all()) expectView(view);
    for (const proposal of correctionProposalFixtures.all()) expect(keysOf(proposal)).toEqual(expected('CorrectionProposal'));
    for (const settings of invoiceSettingsFixtures.all()) {
      expect(keysOf(settings)).toEqual(expected('InvoiceSettingsView'));
      expect(keysOf(settings.seller)).toEqual(expected('Party'));
    }
    for (const settings of ksefSettingsFixtures.all()) expect(keysOf(settings)).toEqual(expected('KsefSettingsView'));
    for (const result of ksefConnectionResultFixtures.all()) expect(keysOf(result)).toEqual(expected('KsefConnectionResult'));

    // what the hooks answer in fixture mode has the same shapes
    const invoicing = renderHook(() => useOrderInvoicing('so-2'), { wrapper });
    await waitFor(() => expect(invoicing.result.current.data).toBeDefined());
    const data = invoicing.result.current.data!;
    expect(keysOf(data)).toEqual(expected('OrderInvoicing'));
    for (const row of data.invoices) expect(keysOf(row)).toEqual(expected('DirectInvoiceSummary'));
    for (const row of data.lines) expect(keysOf(row)).toEqual(expected('OrderLineInvoiced'));
  });

  it('an invoice issued in fixture mode mirrors the DTO too and shows up in the order', async () => {
    const issue = renderHook(() => useIssueDirectInvoice(), { wrapper });
    const created = await issue.result.current.mutateAsync({ input: { salesOrderId: 'so-2', kind: 'DIRECT' }, idempotencyKey: 'k1' });
    expectView(created);
    // 150 issued, 100 already invoiced by the seeded invoice: the new one takes the other 50
    expect(created.lines.map(l => l.quantity)).toEqual(['50']);
    const again = renderHook(() => useOrderInvoicing('so-2'), { wrapper });
    await waitFor(() => expect(again.result.current.data?.invoices.map(i => i.id)).toContain(created.id));
    expect(again.result.current.data?.lines).toEqual([{ orderLineId: created.lines[0]!.salesOrderLineId, invoicedBase: 150 }]);
  });
});
