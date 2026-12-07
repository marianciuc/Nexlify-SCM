import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook, waitFor } from '@testing-library/react';
import * as React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import useAuthStore from '@/service/auth/auth-store';

import { useCancelDirectInvoice, useCreateCorrection, useIssueDirectInvoice, useOrderInvoicing } from './direct-invoices';
import {
  correctionProposalFixtures,
  directInvoiceFixtures,
  invoiceSettingsFixtures,
  ksefConnectionResultFixtures,
  ksefSettingsFixtures,
  summaryOfView,
} from './direct-invoices-fixtures';
import { subMoney } from './invoice-money';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

beforeEach(() => {
  resetAllFixtures();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['COMPANY_ADMIN'] },
  });
});

const BILLING = resolve(process.cwd(), '../backend/billing/src/main/java/com/marianciuc/nexifly/billing');

/** Record name → component names, read from the Java source (`public record Name(Type a, List<X> b) {`). */
function recordsOf(file: string): Record<string, string[]> {
  const source = readFileSync(resolve(BILLING, file), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
  const records: Record<string, string[]> = {};
  for (const m of source.matchAll(/public record (\w+)\(([^)]*)\)/g)) {
    const parts: string[] = [];
    let depth = 0;
    let current = '';
    for (const ch of m[2]!) {
      if (ch === '<') depth += 1;
      if (ch === '>') depth -= 1;
      if (ch === ',' && depth === 0) {
        parts.push(current);
        current = '';
      } else current += ch;
    }
    parts.push(current);
    records[m[1]!] = parts.map(part => part.trim().split(/\s+/).at(-1)!).filter(Boolean);
  }
  return records;
}

/** Record components of the backend DTOs: `direct.DirectInvoiceDtos` and `ksef.KsefDtos`, parsed at test time. */
const BACKEND = { ...recordsOf('direct/DirectInvoiceDtos.java'), ...recordsOf('ksef/KsefDtos.java') } as Record<string, string[]>;

const keysOf = (value: object) => Object.keys(value).sort();
const expected = (name: string) => {
  const components = BACKEND[name];
  if (!components?.length) throw new Error(`record ${name} not found in the Java sources`);
  return [...components].sort();
};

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
  for (const ref of view.advances) expect(keysOf(ref)).toEqual(expected('AdvanceRefView'));
  expect(keysOf(summaryOfView(view))).toEqual(expected('DirectInvoiceSummary'));
}

describe('billing fixtures', () => {
  it('fixturesMirrorBackendDtoNames', async () => {
    for (const view of directInvoiceFixtures.all()) expectView(view);
    for (const proposal of correctionProposalFixtures.all()) {
      expect(keysOf(proposal)).toEqual(expected('CorrectionProposal'));
      for (const line of proposal.lines) expect(keysOf(line)).toEqual(expected('ProposalLine'));
    }
    // the seeds exercise the nested shapes at all (an empty list would prove nothing)
    expect(directInvoiceFixtures.all().some(v => v.advances.length > 0)).toBe(true);
    expect(correctionProposalFixtures.all().some(p => p.lines.length > 0)).toBe(true);
    expect(Object.keys(BACKEND)).toEqual(expect.arrayContaining(['DirectInvoiceView', 'AdvanceRefView', 'ProposalLine', 'KsefSettingsView', 'KsefConnectionResult', 'InvoiceSettingsView']));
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

  it('cancelling a correction restores the payable of the original it corrected', async () => {
    const before = directInvoiceFixtures.find(i => i.id === 'inv-fv-1')!;
    expect(before).toMatchObject({ payable: '1377.60', settled: '1377.60', open: '0.00', paymentStatus: 'PAID' });
    const correct = renderHook(() => useCreateCorrection(), { wrapper });
    const correction = await correct.result.current.mutateAsync({
      id: 'inv-fv-1',
      input: { reason: 'Zwrot towaru', lines: [{ invoiceLineId: 'inv-fv-1-l1', quantity: '90' }] },
    });
    const lowered = directInvoiceFixtures.find(i => i.id === 'inv-fv-1')!;
    expect(lowered.payable).not.toBe('1377.60');
    expect(lowered.settled).toBe(lowered.payable); // the excess payment released (LIFO on the server)

    const cancel = renderHook(() => useCancelDirectInvoice(), { wrapper });
    await cancel.result.current.mutateAsync(correction.id);

    const restored = directInvoiceFixtures.find(i => i.id === 'inv-fv-1')!;
    // payable back up; the released part stays released, so the rest is open again
    expect(restored).toMatchObject({ payable: '1377.60', settled: lowered.settled, paymentStatus: 'PARTIALLY_PAID' });
    expect(restored.open).toBe(subMoney('1377.60', lowered.settled!));
  });
});
