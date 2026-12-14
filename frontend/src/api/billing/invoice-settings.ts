/** Invoice settings of the company (`/api/v1/billing/invoice-settings`): default payment method, VAT-exemption basis. */
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { useTenantId } from '@/api/tenant';
import { reject } from '@/api/trade/counterparties';

import { invoiceSettingsFixtures } from './direct-invoices-fixtures';
import type { InvoiceSettingsInput, InvoiceSettingsView } from './direct-invoices-types';

const URL = '/api/v1/billing/invoice-settings';
const key = (tenant: string | undefined) => ['billing', 'direct', tenant, 'invoice-settings'] as const;

export function useInvoiceSettings(enabled = true) {
  const tenant = useTenantId();
  return useQuery({
    enabled,
    queryKey: key(tenant),
    queryFn: async (): Promise<InvoiceSettingsView> => {
      if (!fixturesEnabled()) return http<InvoiceSettingsView>(URL);
      return fixtureResponse(() => invoiceSettingsFixtures.all()[0]!);
    },
  });
}

/** Send back the `version` that was read: a stale one is 409 `CONCURRENT_UPDATE`. */
export function useSaveInvoiceSettings() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (input: InvoiceSettingsInput): Promise<InvoiceSettingsView> => {
      if (!fixturesEnabled()) return http<InvoiceSettingsView>(URL, { method: 'PUT', body: input });
      return fixtureResponse(() => {
        const current = invoiceSettingsFixtures.all()[0]!;
        if (input.version != null && input.version !== current.version) {
          throw reject(409, 'CONCURRENT_UPDATE', 'The settings were changed by another request');
        }
        if (Boolean(input.exemptionBasisKind) !== Boolean(input.exemptionBasisText?.trim())) {
          throw reject(422, 'INVOICE_SETTINGS_INVALID', 'The exemption kind and text come together');
        }
        const next: InvoiceSettingsView = {
          ...current,
          defaultPaymentMethod: input.defaultPaymentMethod ?? current.defaultPaymentMethod,
          exemptionBasisKind: input.exemptionBasisKind ?? null,
          exemptionBasisText: input.exemptionBasisText?.trim() || null,
          version: current.version + 1,
        };
        invoiceSettingsFixtures.set([next]);
        return next;
      });
    },
    onSuccess: data => queryClient.setQueryData(key(tenant), data),
  });
}
